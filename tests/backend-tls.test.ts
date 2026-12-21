import { afterAll, beforeAll, expect, it } from "vitest";
import { execFileSync } from "node:child_process";
import { createHash, X509Certificate } from "node:crypto";
import { existsSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createServer, type Server } from "node:https";
import { createServer as tcpServer } from "node:net";
import { Backend, backendIdleLimit, sendRecoverableTurn } from "../src/main/backend";

let https: Server;
let client: Backend;
let root = "";
let requests = 0;
const recoveredCalls: string[] = [];
const gitOpenSSL = join(process.env.ProgramFiles || "C:\\Program Files", "Git", "usr", "bin", "openssl.exe");
const openssl = process.platform === "win32" && existsSync(gitOpenSSL) ? gitOpenSSL : "openssl";
beforeAll(async () => {
  root = mkdtempSync(join(tmpdir(), "adis-tls-"));
  execFileSync(openssl, ["req", "-new", "-newkey", "rsa:2048", "-nodes", "-x509",
    "-subj", "/CN=localhost", "-days", "1", "-keyout", "ephemeral.pem", "-out", "certificate.pem"],
    { cwd: root, windowsHide: true, stdio: "ignore" });
  const cert = readFileSync(join(root, "certificate.pem"));
  const pin = createHash("sha256").update(new X509Certificate(cert).raw).digest("hex");
  https = createServer({cert, key: readFileSync(join(root, "ephemeral.pem"))}, (req, res) => {
    requests++;
    if (req.url?.endsWith("/slow")) {
      res.writeHead(200, {"Content-Type":"application/x-ndjson"});
      res.write('{"phase":"started"}\n');
      setTimeout(() => res.end('{"phase":"complete"}\n'), 16_000);
    } else if (req.url?.startsWith("/api/v1/chats/fixture/")) {
      recoveredCalls.push(req.method + " " + req.url);
      if (req.method === "POST") {
        req.resume();
        req.on("end", () => {
          res.writeHead(200, {"Content-Type": "application/x-ndjson"});
          res.write('{"phase":"started"}\n', () => res.destroy());
        });
      } else {
        res.end(JSON.stringify({state:"completed", message:{content:"Vorhandenes Ergebnis"}}));
      }
    } else if (req.url?.endsWith("/files/check.zip")) res.end("checksum");
    else res.end(JSON.stringify({language: req.headers["accept-language"]}));
  });
  await new Promise<void>(resolve => https.listen(0, "127.0.0.1", resolve));
  const address = https.address();
  if (!address || typeof address === "string") throw new Error("Missing TLS test listener");
  client = new Backend({url: "https://127.0.0.1:" + address.port, pin, token: "fixture"}, "es-MX");
});
afterAll(() => {
  https?.closeAllConnections();
  https?.close();
  if (root) rmSync(root, {recursive:true, force:true});
});

it("ends the handshake timeout at pin verification and keeps listening through model silence", async () => {
  const events: string[] = [];
  await expect(client.request("POST", "/slow", {}, chunk => events.push(chunk.phase)))
    .resolves.toEqual({phase:"complete"});
  expect(events).toEqual(["started","complete"]);
  expect(backendIdleLimit("/slow", true, false)).toBeGreaterThanOrEqual(1_200_000);
  expect(backendIdleLimit("/models/info", false, false)).toBeGreaterThan(15_000);
  expect(backendIdleLimit("/health", false, false)).toBeLessThan(15_000);
}, 30_000);
it("rejects a different certificate before transmitting an HTTP request including downloads", async () => {
  const other = new Backend({...client.config, pin:"a".repeat(64)});
  const before = requests;
  await expect(other.request("GET", "/health")).rejects.toThrow("Zertifikat");
  await expect(other.downloadFile("check.zip", join(root,"untrusted"))).rejects.toThrow("Zertifikat");
  expect(existsSync(join(root,"untrusted"))).toBe(false);
  expect(requests).toBe(before);
});
it("handles an ordinary pinned download and the device language",async () => {
  expect(await client.request("GET","/health")).toEqual({language:"es-MX"});
  expect(await client.downloadFile("check.zip",join(root,"download"))).toBe(8);
  expect(readFileSync(join(root,"download"),"utf8")).toBe("checksum");
});
it("aborts a stalled handshake without waiting for any HTTP response", async () => {
  const stalled = tcpServer(socket => socket.resume());
  await new Promise<void>(resolve => stalled.listen(0,"127.0.0.1",resolve));
  try {
    const addr = stalled.address();
    if (!addr || typeof addr === "string") throw new Error("Missing listener");
    const backend = new Backend({...client.config,url:"https://127.0.0.1:"+addr.port});
    await expect(backend.request("POST","/slow",{},()=>{},AbortSignal.timeout(150))).rejects.toThrow();
  } finally { stalled.close(); }
}, 3000);

it("recovers a dropped response over TLS without sending the turn again", async () => {
  const requestId = "ce6d91ce-32fd-41df-888f-7c038ede36e5";
  const chunks: unknown[] = [];
  let recoveries = 0;
  await sendRecoverableTurn(client, "fixture", { requestId, content: "fixture" },
    chunk => chunks.push(chunk), () => recoveries++, AbortSignal.timeout(6000));
  expect(recoveries).toBe(1);
  expect(recoveredCalls).toEqual([
    "POST /api/v1/chats/fixture/message",
    "GET /api/v1/chats/fixture/responses/" + requestId,
  ]);
  expect(chunks.at(-1)).toEqual({done:true,message:{content:"Vorhandenes Ergebnis"}});
});
