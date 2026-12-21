import https from "node:https";
import http from "node:http";
import tls from "node:tls";
import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import path from "node:path";
import { createWriteStream } from "node:fs";
import { mkdir, rename, rm } from "node:fs/promises";
import { pipeline } from "node:stream/promises";
import { Transform } from "node:stream";
import { randomUUID } from "node:crypto";
import { setTimeout as delay } from "node:timers/promises";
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
export function samePinnedLocalServer(previous: BackendConfig, next: BackendConfig) {
  try {
    const isLocal = (s: string) => {
      const address = new URL(s);
      return address.protocol === "https:" && !address.username && !address.password &&
        ["127.0.0.1", "localhost", "[::1]"].includes(address.hostname);
    };
    return isLocal(previous.url) && isLocal(next.url) &&
      /^(?:[0-9A-F]{40}|[0-9A-F]{64})$/.test(normalizePin(previous.pin)) &&
      normalizePin(previous.pin) === normalizePin(next.pin);
  } catch { return false; }
}

// Do not arm a socket "timeout" listener during the handshake. Node reuses that
// event for request inactivity, including streaming turns and file downloads.
function pinnedAgent(url: URL, pin: string, signal?: AbortSignal) {
  if (url.protocol !== "https:") return undefined;
  const agent = new https.Agent({ keepAlive: false });
  const expected = normalizePin(pin);
  agent.createConnection = ((options: tls.ConnectionOptions, callback: (error: Error | null, socket?: tls.TLSSocket) => void) => {
    // Only hand the socket (and hence any Authorization header) to HTTP after pin verification.
    const socket = tls.connect({ ...options, rejectUnauthorized: false });
    let returned = false;
    const handshake = setTimeout(() => finish(new Error("TLS-Verbindungsaufbau hat zu lange gedauert")), 30000);
    handshake.unref();
    const abort = () => finish(new Error("Verbindungsaufbau abgebrochen"));
    const closed = () => finish(new Error("TLS-Verbindung vor der Bestätigung getrennt"));
    function finish(error: Error | null) {
      if (returned) return;
      returned = true;
      clearTimeout(handshake);
      signal?.removeEventListener("abort", abort);
      socket.off("close", closed);
      socket.off("secureConnect", verify);
      socket.off("error", finish);
      if (error) socket.destroy();
      callback(error, error ? undefined : socket);
    }
    function verify() {
      const raw = socket.getPeerCertificate()?.raw;
      const actual = raw && createHash(expected.length === 40 ? "sha1" : "sha256")
        .update(raw).digest("hex").toUpperCase();
      finish(actual === expected ? null :
        new Error("Backend-Zertifikat stimmt nicht mit der lokalen Kopplung überein"));
    }
    socket.once("error", finish);
    socket.once("close", closed);
    socket.once("secureConnect", verify);
    signal?.addEventListener("abort", abort, { once: true });
    if (signal?.aborted) abort();
    // The agent must wait for callback. A synchronous return skips verification.
    return undefined;
  }) as unknown as typeof agent.createConnection;
  return agent;
}

export function backendIdleLimit(endpoint: string, streaming: boolean, audio: boolean) {
  if (streaming) return 1_200_000;
  if (audio) return 90_000;
  if (endpoint === "/health") return 8000;
  if (endpoint === "/models/info" || endpoint === "/files/upload" ||
      endpoint.startsWith("/generation/") || endpoint.endsWith("/result")) return 180_000;
  if (endpoint.endsWith("/poll") || endpoint.includes("/responses/")) return 45_000;
  return 30_000;
}

export class BackendTransportError extends Error {
  constructor(message: string, cause?: unknown) {
    super(message, { cause });
    this.name = "BackendTransportError";
  }
}

function transportError(error: Error): Error {
  const code = (error as NodeJS.ErrnoException).code;
  return code && ["ECONNRESET", "ECONNREFUSED", "ETIMEDOUT", "EPIPE", "ENETDOWN", "ENETUNREACH", "EHOSTUNREACH"].includes(code)
    ? new BackendTransportError("Backend-Verbindung unterbrochen", error)
    : error;
}

export class Backend {
  constructor(public readonly config: BackendConfig, private readonly language = Intl.DateTimeFormat().resolvedOptions().locale) {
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
  /** Streams an authenticated file to private storage; speech keeps its strict WAV path. */
  async downloadFile(name: string, destination: string, signal?: AbortSignal, maxBytes = 920 * 1024 * 1024): Promise<number> {
    if (!/^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$/.test(name) || name.includes("..") || name.endsWith(".") || /^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\.|$)/i.test(name)) throw new Error("Ungültiger Dateiname");
    if (!Number.isSafeInteger(maxBytes) || maxBytes < 1 || maxBytes > 920 * 1024 * 1024) throw new Error("Ungültige Dateigrenze");
    this.validate();
    await mkdir(path.dirname(destination), { recursive: true });
    const temporary = path.join(path.dirname(destination), `.adis-media-${randomUUID()}.part`);
    const url = new URL(`/api/v1/files/${encodeURIComponent(name)}`, this.config.url);
    const agent = pinnedAgent(url, this.config.pin, signal);
    try {
      const size = await new Promise<number>((resolve, reject) => {
        const request = (url.protocol === "https:" ? https : http).request(url, { method: "GET", headers: { Authorization: `Bearer ${this.config.token}` }, agent, signal }, (response) => {
          if (response.statusCode !== 200) { response.resume(); reject(new Error(`Datei konnte nicht geladen werden: HTTP ${response.statusCode}`)); return; }
          const declared = Number(response.headers["content-length"]);
          if (Number.isFinite(declared) && declared > maxBytes) { response.destroy(); reject(new Error("Datei überschreitet 920 MiB")); return; }
          let received = 0;
          const bounded = new Transform({ transform(chunk: Buffer, _encoding, done) { received += chunk.length; if (received > maxBytes) done(new Error("Datei überschreitet 920 MiB")); else done(null, chunk); } });
          void pipeline(response, bounded, createWriteStream(temporary, { flags: "wx" })).then(() => resolve(received), reject);
        });
        request.setTimeout(900000, () => request.destroy(new Error("Dateidownload-Zeitlimit")));
        request.once("error", reject); request.end();
      });
      await rename(temporary, destination); return size;
    } finally { agent?.destroy(); await rm(temporary, { force: true }).catch(() => {}); }
  }
  async request(
    method: string,
    endpoint: string,
    body?: unknown,
    onChunk?: (chunk: any) => void,
    signal?: AbortSignal,
    binary = false,
  ): Promise<any> {
    if (!/^\/[A-Za-z0-9/._-]+$/.test(endpoint))
      throw new Error("Ungültiger API-Pfad");
    if (!signal && endpoint === "/health") signal = AbortSignal.timeout(8000);
    const url = new URL("/api/v1" + endpoint, this.config.url);
    const data =
      body === undefined ? undefined : Buffer.from(JSON.stringify(body));
    const headers: Record<string, string> = {
      "Accept-Language": this.language,
      Authorization: `Bearer ${this.config.token}`,
    };
    if (data) {
      headers["Content-Type"] = "application/json";
      headers["Content-Length"] = String(data.length);
    }
    const agent = pinnedAgent(url, this.config.pin, signal);
    return await new Promise((resolve, reject) => {
      const req = (url.protocol === "https:" ? https : http).request(
        url,
        { method, headers, agent, signal },
        (res) => {
          if (binary && res.statusCode === 200) {
            const chunks: Buffer[] = []; let size = 0;
            if (!(res.headers["content-type"] || "").startsWith("audio/wav")) { req.destroy(new Error("Backend liefert keine WAV-Datei")); return; }
            res.on("data", (chunk: Buffer) => { size += chunk.length; if (size > 10 * 1024 * 1024) req.destroy(new Error("Sprachabschnitt zu groß")); else chunks.push(chunk); });
            res.on("end", () => { const wave = Buffer.concat(chunks); if (wave.toString("ascii", 0, 4) !== "RIFF" || wave.toString("ascii", 8, 12) !== "WAVE") reject(new Error("Ungültiges WAV-Audio")); else resolve(wave); });
            res.on("error", (e) => reject(transportError(e))); return;
          }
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
            }
          });
          res.on("error", (e) => reject(transportError(e)));
        },
      );
      req.setTimeout(backendIdleLimit(endpoint, !!onChunk, binary), () =>
        req.destroy(new BackendTransportError(`Backend antwortet nicht (${endpoint.replace(/[a-f0-9-]{36}/g, "…")})`)),
      );
      req.once("error", (e) => reject(transportError(e)));
      if (data) req.write(data);
      req.end();
    }).finally(() => agent?.destroy());
  }
}

/**
 * The server can finish the original turn after a dropped stream.
 * A recovery request can only read that turn, so local tools run at most once.
 */
export async function sendRecoverableTurn(
  backend: Backend,
  chat: string,
  request: { requestId: string; [key: string]: unknown },
  onChunk: (chunk: any) => void,
  onRecovering: () => void,
  signal: AbortSignal,
) {
  const messagePath = `/chats/${chat}/message`;
  let originalError: unknown;
  let finalSeen = false;
  try {
    const last = await backend.request("POST", messagePath, request, (chunk) => {
      if (chunk.done || chunk.error) finalSeen = true;
      onChunk(chunk);
    }, signal);
    if (finalSeen) return;
    if (last?.resumeResponse !== true) throw new BackendTransportError("Antwortstrom vor dem Ergebnis beendet");
  } catch (error) {
    if (signal.aborted || !(error instanceof BackendTransportError)) throw error;
    if (finalSeen) return;
    originalError = error;
  }
  onRecovering();
  const until = Date.now() + 1_200_000;
  let failures = 0;
  while (Date.now() < until) {
    signal.throwIfAborted();
    let response: any;
    try {
      response = await backend.request("GET", `/chats/${chat}/responses/${request.requestId}`, undefined, undefined, signal);
      failures = 0;
    } catch (error) {
      if (signal.aborted || !(error instanceof BackendTransportError) || ++failures > 5)
        throw originalError ?? error;
      await delay(Math.min(8000, 1000 * 2 ** (failures - 1)), undefined, { signal });
      continue;
    }
    if (response.state === "completed" && response.message) {
      onChunk({ done: true, message: response.message });
      return;
    }
    if (response.state !== "running")
      throw new Error(response.error || "Das Backend konnte den Auftrag nicht bestätigen");
    await delay(2500, undefined, { signal });
  }
  throw new Error("Der Auftrag wartet am Backend. Sein Ergebnis erscheint im Chat, sobald er fertig ist.");
}
