import { expect, test, _electron as electron } from "@playwright/test";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { createServer, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import fs from "node:fs/promises";
import path from "node:path";

test("Windows Desktop writes nested files, builds a signed APK and recovers the original result", async () => {
  const executablePath = process.env.ADIS_QA_DESKTOP_EXE;
  test.skip(process.platform !== "win32" || process.env.ADIS_QA_LOCAL_ANDROID !== "1" || !executablePath,
    "Set ADIS_QA_LOCAL_ANDROID=1 and ADIS_QA_DESKTOP_EXE to the packaged Windows app");
  test.setTimeout(120_000);
  const temporary = await fs.mkdtemp(path.resolve(".local/android-host-"));
  const workspace = path.join(temporary, "Freigegebenes Projekt");
  await fs.mkdir(workspace);
  const steps = [
    { action: "file.writeBatch", arguments: { files: [
      {path:"Native App/AndroidManifest.xml", content:'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="de.adis.hostqa"><application android:label="ADIS Host QA"><activity android:name=".MainActivity" android:exported="true"><intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter></activity></application></manifest>'},
      {path:"Native App/src/de/adis/hostqa/MainActivity.java", content:'package de.adis.hostqa; import android.app.Activity; import android.os.Bundle; import android.widget.Button; public final class MainActivity extends Activity { int value; @Override protected void onCreate(Bundle state) {super.onCreate(state); Button button = new Button(this); button.setText("Start"); setContentView(button); button.setOnClickListener(v -> button.setText(Integer.toString(++value)));}}'},
    ] }},
    { action: "android.localBuild", arguments: { projectPath: "Native App", name: "ADIS Host QA" }},
  ];
  const chat = randomUUID();
  const token = randomBytes(32).toString("base64url");
  let commandIds: string[] = [];
  let sent = 0;
  let started = 0;
  let reads = 0;
  let approved = 0;
  let requestId = "";
  let stream: ServerResponse | undefined;
  const results: any[] = [];
  const routes = new Set<string>();
  const server = createServer((req, res) => {
    const route = req.url!.slice("/api/v1".length);
    routes.add(route);
    const reply = (value: unknown) => res.end(JSON.stringify(value));
    if (req.headers.authorization !== "Bearer " + token) { res.statusCode = 401; reply({}); return; }
    if (route === "/health") { reply({name:"ADIS KI", ollama:true, responseRecovery:true, contextCapacity:16384}); return; }
    if (route === "/models" || route === "/models/info") { reply({models:[{name:"adis20-8b:ad1"}],capabilities:[]}); return; }
    if (route === "/chats") { reply(req.method === "POST" ? {id:chat} : []); return; }
    if (route === "/desktop/capabilities") { reply({protocol:1}); return; }
    if (route.endsWith("/poll")) {
      if (stream && sent === results.length && sent < steps.length) {
        const idx = sent++;
        reply({command:{id:commandIds[idx], arguments:steps[idx]}});
      } else reply({});
      return;
    }
    if (route === `/chats/${chat}/responses/${requestId}` && req.method === "GET") {
      reads++;
      reply({state:"completed",message:{id:randomUUID(),role:"assistant",content:"Verifizierte APK",status:"completed"}});
      return;
    }
    let payload = "";
    req.setEncoding("utf8");
    req.on("data", chunk => payload += chunk);
    req.on("end", () => {
      if (route === `/chats/${chat}/message`) {
        started++;
        requestId = JSON.parse(payload).requestId;
        commandIds = steps.map(() => randomUUID());
        res.writeHead(200, {"Content-Type":"application/x-ndjson"});
        res.write('{"activity":"Windows-Build"}\n');
        stream = res;
      } else if (route.endsWith("/result")) {
        const item = JSON.parse(payload);
        results.push(item);
        reply({stored:true});
        if (results.length === steps.length) stream?.destroy();
      } else reply({});
    });
  });
  await new Promise<void>(resolve => server.listen(0, "127.0.0.1", resolve));
  const address = server.address() as AddressInfo;
  const app = await electron.launch({
    executablePath, args:["--disable-gpu"],
    env:{ ...process.env, ADIS_DESKTOP_DATA:path.join(temporary,"Desktop-Daten") },
  });
  try {
    const page = await app.firstWindow();
    await page.waitForSelector(".titlebar");
    await app.evaluate(({dialog}, folder) => {
      dialog.showOpenDialog = async () => ({canceled:false,filePaths:[folder]});
    }, workspace);
    expect((await page.evaluate(() => window.adis.invoke("project.open"))).ok).toBe(true);
    expect((await page.evaluate(config => window.adis.invoke("backend.connect",config),
      {url:"http://127.0.0.1:" + address.port, pin:"", token})).ok).toBe(true);
    const events: any[] = [];
    await page.exposeFunction("recordFixtureEvent", (event: any) => { events.push(event); });
    await page.evaluate(() => {
      window.adis.onEvent(event => {
        void (window as any).recordFixtureEvent(event);
        if (event.type === "approval") void window.adis.invoke("approval.resolve",{id:event.id,allow:true});
      });
    });
    expect((await page.evaluate(id => window.adis.invoke("chat.send", {
      chat:id, model:"adis20-8b:ad1", content:"erstelle jetz mal eine moderne android app als apk", reasoning:"ultra",
    }), chat)).ok).toBe(true);
    await expect.poll(() => events.some(event => event.type === "chatEnd"), {timeout:85_000}).toBe(true);
    approved = events.filter(event => event.type === "approval").length;
    expect(approved).toBe(3);
    expect(started).toBe(1);
    expect(reads).toBe(1);
    expect(results.map(item => item.ok)).toEqual([true,true]);
    expect([...routes].some(route => /sandbox|container/.test(route))).toBe(false);
    const build = JSON.parse(results[1].output).result;
    expect(build.packageName).toBe("de.adis.hostqa");
    expect(build.executionTarget).toBe("windows-host");
    expect(build.signatureVerified).toBe(true);
    const apk = await fs.readFile(path.join(workspace, build.path));
    expect(createHash("sha256").update(apk).digest("hex")).toBe(build.sha256);
    expect(events.some(event => event.message?.content === "Verifizierte APK")).toBe(true);
    await fs.writeFile(".local/android-host-flow-result.json", JSON.stringify({
      packageName:build.packageName, approvalCount:approved, windowsHost:true,
      signatureVerified:true, apkSha256:build.sha256, approvedWrites:2, originalTurnCount:started, recoveredReads:reads,
    }, null, 2));
  } finally {
    stream?.destroy();
    await app.close();
    server.closeAllConnections();
    server.close();
    await fs.rm(temporary, {recursive:true, force:true});
  }
});
