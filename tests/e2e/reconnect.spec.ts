import { expect, test, _electron as electron } from "@playwright/test";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import fs from "node:fs/promises";
import path from "node:path";
import { randomBytes } from "node:crypto";

test("reconnects after an outage without changing server, credentials or replaying writes", async () => {
  const root = await fs.mkdtemp(path.resolve(".local/reconnect-"));
  const token = randomBytes(32).toString("base64url");
  let down = false, writes = 0, healthy = 0, accepts = "";
  const http = createServer((req,res) => {
    if (down) return req.socket.destroy();
    if (req.method !== "GET") writes++;
    if (req.headers.authorization !== "Bearer " + token) { res.writeHead(401); res.end("{}"); return; }
    accepts = req.headers["accept-language"] || "";
    const route = req.url?.slice("/api/v1".length);
    if (route === "/health") healthy++;
    res.setHeader("Content-Type","application/json");
    res.end(JSON.stringify(route === "/health" ? { name:"ADIS KI", version:"test", ollama:true, contextCapacity:16384 }
      : route === "/models" ? { models:[{ name:"adis20-8b:ad1" }] } : route === "/chats" ? [] : {}));
  });
  await new Promise<void>(resolve => http.listen(0,"127.0.0.1",resolve));
  const port = (http.address() as AddressInfo).port;
  const config = { url:"http://127.0.0.1:" + port, token, pin:"" };
  let app = await electron.launch({ args:["."], env:{...process.env, ADIS_DESKTOP_DATA:root} });
  try {
    const page = await app.firstWindow();
    await page.waitForSelector(".titlebar");
    const bind = (params: typeof config) => page.evaluate(p => window.adis.invoke("backend.connect",p), params);
    expect((await bind({...config,token:"j".repeat(43)})).ok).toBe(false);
    await expect(fs.stat(path.join(root,"backend.secret"))).rejects.toThrow();
    expect((await bind(config)).ok).toBe(true);
    await page.reload();
    await expect(page.locator(".profile i.online")).toHaveCount(1);
    expect(accepts).toMatch(/^[a-z]{2,3}([_-].+)?$/i);
    const before = await fs.readFile(path.join(root,"backend.secret"));
    const count = healthy;
    down = true;
    await expect(page.locator(".profile i.online")).toHaveCount(0,{timeout:12000});
    down = false;
    await expect(page.locator(".profile i.online")).toHaveCount(1,{timeout:12000});
    expect(await fs.readFile(path.join(root,"backend.secret"))).toEqual(before);
    expect(healthy).toBeGreaterThan(count);
    expect(writes).toBe(0);
    await app.close();
    app = await electron.launch({ args:["."], env:{...process.env, ADIS_DESKTOP_DATA:root} });
    const reopened = await app.firstWindow();
    await expect(reopened.locator(".profile i.online")).toHaveCount(1, {timeout: 12000});
    expect(await fs.readFile(path.join(root,"backend.secret"))).toEqual(before);
    expect(writes).toBe(0);
  } finally { await app.close(); http.close(); }
});
