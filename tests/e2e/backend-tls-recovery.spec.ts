import { expect, test, _electron as electron, type ElectronApplication } from "@playwright/test";
import { type ChildProcess, execFileSync, spawn } from "node:child_process";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import fs from "node:fs/promises";
import path from "node:path";
import { once } from "node:events";
import { Backend } from "../../src/main/backend";

// Real pinned Java backend + two separate clients. No developer token or external endpoint.
test("renews and revokes a mobile credential, then rediscovers the same Windows server after a port and token change", async () => {
  const jar = process.env.ADIS_QA_BACKEND_JAR;
  test.skip(!jar, "Provide the isolated test backend with ADIS_QA_BACKEND_JAR");
  test.setTimeout(135000);
  await fs.mkdir(".local", { recursive: true });
  const dir = await fs.mkdtemp(path.resolve(".local/tls-restart-"));
  const data = path.join(dir, ".data");
  const user = path.join(dir, "client");
  await fs.mkdir(data);
  const config = path.join(data, "runtime.json");
  const store = path.join(data, "keystore.p12");
  const password = randomBytes(30).toString("base64url");
  const options = { windowsHide:true, cwd:data, env:{...process.env, ADIS_TEST_PASSWORD:password} };
  execFileSync("keytool", ["-genkeypair","-noprompt","-alias","qa","-dname","CN=localhost","-keyalg","RSA",
    "-keystore",store,"-storetype","PKCS12","-storepass:env","ADIS_TEST_PASSWORD","-validity","1"], options);
  const certificate = execFileSync("keytool", ["-exportcert","-keystore",store,"-storepass:env","ADIS_TEST_PASSWORD","-alias","qa"], options);
  const pin = createHash("sha256").update(certificate).digest("hex");
  let child: ChildProcess | undefined;
  let app: ElectronApplication | undefined;
  const stop = async () => {
    if (!child || child.exitCode!==null || child.signalCode!==null) return;
    const exited = once(child,"exit");
    child.kill();
    await exited;
  };
  const launch = async () => {
    const token = randomBytes(32).toString("base64url");
    await fs.writeFile(path.join(data,"access.token"),token);
    const settings = {bind:"127.0.0.1",port:0,tlsKeyStore:store,tlsPassword:password,certificateThumbprint:pin,
      ollamaUrl:"http://127.0.0.1:1",sandboxEnabled:false};
    await fs.writeFile(config, JSON.stringify(settings));
    const processHandle = spawn("java",["-Xmx300m","-jar",jar!], {windowsHide:true, env:{...process.env,ADIS_DATA:data,ADIS_CONFIG:config}});
    child=processHandle;
    let port=0;
    processHandle.stdout.on("data", (chunk: Buffer) => {
      const match = chunk.toString().match(/127\.0\.0\.1:(\d+)/);
      if (match) port = Number(match[1]);
    });
    await expect.poll(()=>port,{timeout:25000}).toBeGreaterThan(0);
    await fs.writeFile(config,JSON.stringify({...settings,port}));
    return new Backend({url:"https://localhost:"+port,pin,token},"en-GB");
  };
  try {
    const current = await launch();
    const adminHealth = await current.request("GET","/health");
    expect(adminHealth.pairedDevice).toBe(false);
    await expect(current.request("POST","/pairing/renew",{})).rejects.toThrow();
    const grant = await current.request("POST","/pairing/mobile",{});
    expect(grant.fingerprint).toBe(pin);
    const codeClient = new Backend({...current.config,token:grant.code});
    const pairing = {code:grant.code, installationId:randomUUID(),deviceName:"Android QA"};
    const paired = await codeClient.request("POST","/pair",pairing);
    await expect(codeClient.request("POST","/pair",{...pairing,installationId:randomUUID()})).rejects.toThrow();
    const phone = new Backend({...current.config,token:paired.token},"de-DE");
    expect((await phone.request("GET","/health")).pairedDevice).toBe(true);
    const lease = await phone.request("POST","/pairing/renew",{});
    expect(Date.parse(lease.expires)).toBeGreaterThan(Date.now());
    await expect(phone.request("POST","/pairing/mobile",{})).rejects.toThrow();
    await current.request("DELETE","/pairing/devices/"+paired.deviceId);
    await expect(phone.request("POST","/pairing/renew",{})).rejects.toThrow();
    await expect(phone.request("GET","/health")).rejects.toThrow();

    const executablePath = process.env.ADIS_QA_DESKTOP_EXE;
    app = await electron.launch({
      executablePath, args: executablePath ? ["--disable-gpu"] : ["."],
      env: { ...process.env, ADIS_DESKTOP_DATA:user }
    });
    const page = await app.firstWindow();
    await page.waitForSelector(".titlebar");
    await app.evaluate(({dialog}, project) => {
      dialog.showOpenDialog = async () => ({canceled:false,filePaths:[project]});
    },dir);
    const imported = await page.evaluate(()=>window.adis.invoke("backend.import"));
    expect(imported.ok).toBe(true);
    const before = await fs.readFile(path.join(user,"backend.secret"));
    expect(before.includes(current.config.token)).toBe(false);
    await stop();
    const next = await launch();
    await expect.poll(async()=>page.evaluate(async()=>(await window.adis.invoke("backend.health")).ok),{timeout:25000}).toBe(true);
    const after = await fs.readFile(path.join(user,"backend.secret"));
    expect(after.equals(before)).toBe(false);
    expect(after.includes(next.config.token)).toBe(false);
    const active = await page.evaluate(()=>window.adis.invoke("bootstrap"));
    expect(active.ok).toBe(true);
    expect(active.value.prefs.backendUrl).toBe(next.config.url);
    expect(active.value.health.name).toBe("ADIS KI");
    expect(JSON.stringify(active).includes(next.config.token)).toBe(false);
  } finally {
    await app?.close();
    await stop();
    await fs.rm(dir,{recursive:true,force:true});
  }
});

