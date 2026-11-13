import https from "node:https";
import http from "node:http";
import tls from "node:tls";
import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import path from "node:path";
import { normalizePin } from "../shared/protocol";
export type BackendConfig = { url: string; token: string; pin: string };
export async function discoverBackend(project: string): Promise<BackendConfig> {
  const root = path.join(project, ".data");
  const runtime = JSON.parse(
    (await readFile(path.join(root, "runtime.json"), "utf8")).replace(
      /^\uFEFF/,
      "",
    ),
  );
  const token = (
    await readFile(path.join(root, "access.token"), "utf8")
  ).trim();
  if (token.length < 32) throw new Error("Backend-Token ist ungültig");
  return {
    url: `https://localhost:${Number(runtime.port) || 8443}`,
    token,
    pin: normalizePin(runtime.certificateThumbprint),
  };
}
export class Backend {
  constructor(public config: BackendConfig) {
    this.validate();
  }
  validate() {
    const u = new URL(this.config.url);
    if (u.username || u.password || u.search || u.hash || u.pathname !== "/")
      throw new Error("Backend-Basisadresse erforderlich");
    if (
      u.protocol !== "https:" &&
      !(
        u.protocol === "http:" &&
        ["127.0.0.1", "localhost", "[::1]"].includes(u.hostname)
      )
    )
      throw new Error("HTTPS erforderlich");
    if (
      u.protocol === "https:" &&
      !/^(?:[A-F0-9]{40}|[A-F0-9]{64})$/.test(normalizePin(this.config.pin))
    )
      throw new Error("Zertifikat-Fingerabdruck fehlt");
  }
  async request(
    method: string,
    endpoint: string,
    body?: unknown,
    onChunk?: (chunk: any) => void,
    signal?: AbortSignal,
  ): Promise<any> {
    if (!/^\/[A-Za-z0-9/._-]+$/.test(endpoint))
      throw new Error("Ungültiger API-Pfad");
    const url = new URL("/api/v1" + endpoint, this.config.url);
    const data =
      body === undefined ? undefined : Buffer.from(JSON.stringify(body));
    const headers: Record<string, string> = {
      Authorization: `Bearer ${this.config.token}`,
    };
    if (data) {
      headers["Content-Type"] = "application/json";
      headers["Content-Length"] = String(data.length);
    }
    let agent: https.Agent | undefined;
    if (url.protocol === "https:") {
      agent = new https.Agent({ keepAlive: false });
      agent.createConnection = ((options: any, callback: any) => {
        const socket = tls.connect({ ...options, rejectUnauthorized: false });
        let returned = false;
        const finish = (error: Error | null) => {
          if (returned) return;
          returned = true;
          callback(error, error ? undefined : socket);
        };
        socket.once("secureConnect", () => {
          const raw = socket.getPeerCertificate().raw;
          const expected = normalizePin(this.config.pin);
          if (
            !raw ||
            createHash(expected.length === 40 ? "sha1" : "sha256")
              .update(raw)
              .digest("hex")
              .toUpperCase() !== expected
          ) {
            const e = new Error(
              "Backend-Zertifikat stimmt nicht mit der lokalen Kopplung überein",
            );
            finish(e);
            socket.destroy(e);
          } else finish(null);
        });
        socket.once("error", finish);
        socket.setTimeout(15000, () =>
          socket.destroy(new Error("TLS-Zeitlimit")),
        );
        return undefined as any;
      }) as any;
    }
    return await new Promise((resolve, reject) => {
      const req = (url.protocol === "https:" ? https : http).request(
        url,
        { method, headers, agent, signal },
        (res) => {
          let pending = "";
          let total = 0;
          let final: any;
          res.setEncoding("utf8");
          res.on("data", (chunk: string) => {
            total += Buffer.byteLength(chunk);
            pending += chunk;
            if ((!onChunk && total > 20_000_000) || pending.length > 3_000_000) {
              req.destroy(new Error("Backend-Ausgabelimit erreicht"));
              return;
            }
            if (onChunk && res.statusCode === 200) {
              let end;
              while ((end = pending.indexOf("\n")) >= 0) {
                const line = pending.slice(0, end);
                pending = pending.slice(end + 1);
                if (line.trim()) {
                  try {
                    final = JSON.parse(line);
                    onChunk(final);
                  } catch (e) {
                    req.destroy(e as Error);
                  }
                }
              }
            }
          });
          res.on("end", () => {
            try {
              if (res.statusCode! && res.statusCode! >= 400)
                throw new Error(
                  JSON.parse(pending).error || `Backend HTTP ${res.statusCode}`,
                );
              if (onChunk) {
                if (pending.trim()) {
                  final = JSON.parse(pending);
                  onChunk(final);
                }
                resolve(final);
              } else resolve(JSON.parse(pending || "{}"));
            } catch (e) {
              reject(e);
            } finally {
              agent?.destroy();
            }
          });
          res.on("error", reject);
        },
      );
      req.setTimeout(onChunk ? 1_200_000 : 15000, () =>
        req.destroy(new Error("Backend-Zeitlimit")),
      );
      req.on("error", reject);
      if (data) req.write(data);
      req.end();
    });
  }
}
