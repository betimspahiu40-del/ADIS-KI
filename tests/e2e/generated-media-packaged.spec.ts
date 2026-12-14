import { test, expect, _electron as electron, type ElectronApplication, type Page } from "@playwright/test";
import fs from "node:fs/promises";
import { existsSync } from "node:fs";
import path from "node:path";
import { createHash, randomUUID } from "node:crypto";
import http from "node:http";

/** Read-only existing-chat QA. Never starts another generation or changes personal desktop preferences. */
const imageChat = process.env.ADIS_MEDIA_QA_CHAT_ID || "";
const videoChat = process.env.ADIS_MEDIA_QA_VIDEO_CHAT_ID || "";
const installedExecutable = path.join(process.env.LOCALAPPDATA || "", "Programs/ADIS-KI-Desktop/ADIS KI Desktop.exe");
const executable = process.env.ADIS_MEDIA_QA_EXE || (existsSync(installedExecutable) ? installedExecutable : path.resolve("releases/win-unpacked/ADIS KI Desktop.exe"));
const sourceImage = process.env.ADIS_MEDIA_QA_SOURCE_IMAGE || "";
const sourceVideo = process.env.ADIS_MEDIA_QA_SOURCE_VIDEO || "";
const evidence = path.resolve(".local/packaged-media-qa", randomUUID());

async function launch() {
  const data = path.join(evidence, randomUUID());
  await fs.mkdir(data, { recursive: true });
  const app = await electron.launch({ executablePath: executable, args: process.env.ADIS_MEDIA_QA_DISABLE_GPU === "true" ? ["--disable-gpu"] : [], env: { ...process.env, ADIS_DESKTOP_DATA: data }, timeout: 60000 });
  const page = await app.firstWindow();
  await page.waitForSelector(".titlebar");
  return { app, page, data };
}
async function openExisting(page: Page, id: string, type: string) {
  expect(id).toMatch(/^[0-9a-f-]{36}$/i);
  const loaded = await page.evaluate(id => window.adis.invoke("chat.get", { id }), id);
  expect(loaded.ok, loaded.error).toBe(true);
  const artifacts = (loaded.value.messages || []).flatMap((message: any) => message.status === "completed" ? (message.artifacts || []) : []);
  const artifact = artifacts.find((item: any) => item.mediaType === type || (type === "image/png" ? /\.png$/i : /\.mp4$/i).test(item.name));
  expect(artifact, "existing chat must contain a completed real file artifact").toBeTruthy();
  const search = page.getByLabel("Chats suchen", { exact: true });
  await search.fill(loaded.value.title);
  await page.locator(".history .chat-row").filter({ hasText: loaded.value.title }).first().click();
  return artifact as { name: string; size: number };
}
async function secureMediaRange(app: ElectronApplication, name: string) {
  const response = await app.evaluate(async ({ net }, name) => {
    const response = await net.fetch(`adis://app/_generated/${encodeURIComponent(name)}`, { headers: { Range: "bytes=0-15" } });
    const bytes = new Uint8Array(await response.arrayBuffer());
    return { status: response.status, type: response.headers.get("content-type"), range: response.headers.get("content-range"), acceptRanges: response.headers.get("accept-ranges"), bytes: [...bytes.subarray(0, 16)], total: bytes.length };
  }, name);
  expect(response.status).toBe(206);
  expect(response.acceptRanges).toBe("bytes");
  expect(response.range).toMatch(/^bytes 0-15\/\d+$/);
  expect(response.total).toBe(16);
  return response;
}
async function saveAndVerify(app: ElectronApplication, page: Page, name: string, source: string) {
  const saved = path.join(evidence, name);
  await app.evaluate(({ dialog }, saved) => { (dialog as any).showSaveDialog = async () => ({ canceled: false, filePath: saved }); }, saved);
  await page.locator(".generated-media").filter({ hasText: name }).getByRole("button", { name: "Speichern", exact: true }).click();
  // Windows exposes a copy destination before copyFile has released its lock.
  // Wait for the complete byte hash, rather than treating existence as completion.
  const expectedHash=source?createHash("sha256").update(await fs.readFile(source)).digest("hex"):"";
  let hash="";
  await expect.poll(async()=>{try{const bytes=await fs.readFile(saved);hash=bytes.length?createHash("sha256").update(bytes).digest("hex"):"";return expectedHash?hash===expectedHash:!!hash;}catch{return false;}},{timeout:30000}).toBe(true);
  return { file: saved, sha256: hash, sameAsSource: !!source };
}
test("packaged Electron displays an authenticated generated PNG and saves its actual bytes", async () => {
  test.skip(!imageChat, "Set ADIS_MEDIA_QA_CHAT_ID to an existing verified image chat; no generation is performed by this test.");
  test.setTimeout(150000);
  const { app, page, data } = await launch();
  try {
    const info = await page.evaluate(() => window.adis.invoke("bootstrap"));
    expect(info.value.version).toBe("0.6.1");
    const security = await page.evaluate(() => ({ isolated: window.adis.runtime.contextIsolated, sandboxed: window.adis.runtime.sandboxed, nodeRequire: typeof (window as any).require, csp: document.querySelector('meta[http-equiv="Content-Security-Policy"]')?.getAttribute("content") }));
    expect(security.isolated).toBe(true);expect(security.sandboxed).toBe(true);expect(security.nodeRequire).toBe("undefined");expect(security.csp).toContain("connect-src 'none'");
    const artifact = await openExisting(page, imageChat, "image/png");
    const image = page.getByAltText(artifact.name, { exact: true });
    await image.scrollIntoViewIfNeeded();
    await expect(image).toBeVisible();
    await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.complete && element.naturalWidth > 0)).toBe(true);
    const displayed = await image.evaluate((element: HTMLImageElement) => ({ width: element.naturalWidth, height: element.naturalHeight, src: element.currentSrc }));
    expect(displayed.width).toBe(3840);expect(displayed.height).toBe(2160);expect(displayed.src).toBe(`adis://app/_generated/${encodeURIComponent(artifact.name)}`);expect(displayed.src).not.toMatch(/token|Bearer|https?:/i);
    const transport = await secureMediaRange(app, artifact.name);expect(transport.type).toBe("image/png");expect(transport.bytes.slice(0,8)).toEqual([137,80,78,71,13,10,26,10]);
    await expect(page.locator(".generated-media").filter({ hasText: artifact.name })).toContainText("keine neu trainierten Gewichte");
    const save = await saveAndVerify(app, page, artifact.name, sourceImage);
    const models = page.getByLabel("Modell", { exact:true });
    const previousModel = await models.inputValue();
    await page.locator(".composer textarea").fill("/Bild Nur ein UI-Test, nicht absenden");
    await expect(models).toHaveValue("Stable Diffusion 1.5");await expect(models).toBeDisabled();
    await page.locator(".composer textarea").fill("");
    await expect(models).toHaveValue(previousModel);await expect(models).toBeEnabled();
    const rejected = await app.evaluate(async ({ net }) => (await net.fetch("adis://app/_generated/%2e%2e%5cprivate.png")).status);
    expect(rejected).toBe(400);
    await page.screenshot({ path: path.join(evidence,"generated-image.png") });
    await fs.writeFile(path.join(evidence,"image-result.json"), JSON.stringify({ packagedElectron:true, executable, realAuthenticatedMedia:true, testStartedNoGeneration:true, chat:imageChat, artifact, displayed, transport, security, save, isolatedData:data, testedAt:new Date().toISOString() },null,2));
  } finally { await app.close(); }
});
test("packaged Electron decodes and plays a supplied MP4 through authenticated range transport", async () => {
  test.skip(!videoChat, "Set ADIS_MEDIA_QA_VIDEO_CHAT_ID when the real clip or explicitly labelled transport fixture is ready.");
  test.setTimeout(150000);
  const { app, page, data } = await launch();
  try {
    const artifact = await openExisting(page, videoChat, "video/mp4");
    const video = page.locator(".generated-media").filter({ hasText: artifact.name }).locator("video");
    await video.scrollIntoViewIfNeeded();
    await expect(video).toBeVisible();
    await expect.poll(() => video.evaluate((element: HTMLVideoElement) => element.readyState >= 2 && !element.error), { timeout:60000 }).toBe(true);
    const metadata = await video.evaluate(async (element: HTMLVideoElement) => { element.muted=true;await element.play();return { width:element.videoWidth,height:element.videoHeight,duration:element.duration,src:element.currentSrc }; });
    expect(metadata.width).toBeGreaterThanOrEqual(128);expect(metadata.height).toBeGreaterThanOrEqual(128);expect(metadata.duration).toBeGreaterThan(0);expect(metadata.src).toBe(`adis://app/_generated/${encodeURIComponent(artifact.name)}`);
    await expect.poll(() => video.evaluate((element: HTMLVideoElement) => element.currentTime)).toBeGreaterThan(0.2);
    await video.evaluate((element: HTMLVideoElement) => element.pause());
    const transport = await secureMediaRange(app, artifact.name);expect(transport.type).toBe("video/mp4");expect(String.fromCharCode(...transport.bytes.slice(4,8))).toBe("ftyp");
    const save = await saveAndVerify(app, page, artifact.name, sourceVideo);
    await page.screenshot({ path:path.join(evidence,"generated-video.png") });
    await fs.writeFile(path.join(evidence,"video-result.json"), JSON.stringify({ packagedElectron:true, executable, realAuthenticatedMedia:true, transportTestOnly:process.env.ADIS_MEDIA_QA_VIDEO_FIXTURE === "true", playbackMuted:true, audibleVoiceNotTested:true, testStartedNoGeneration:true,chat:videoChat,artifact,metadata,transport,save,isolatedData:data,testedAt:new Date().toISOString() },null,2));
  } finally { await app.close(); }
});
test("fixture-only packaged MP4 transport decodes H264 without another AI generation", async () => {
  const source = process.env.ADIS_MEDIA_QA_TRANSPORT_FIXTURE_PATH || "";
  test.skip(!source, "Optional local testsrc2 MP4; this does not prove AI video generation.");
  test.setTimeout(150000);
  const bytes = await fs.readFile(source), id = randomUUID(), name = "ui-transport-fixture.mp4", token = "isolated-ui-transport-test-token-123456789";
  const title = `MP4 UI transport fixture ${id}`;
  let authenticatedDownload = false;
  const server = http.createServer((request, response) => {
    if (request.headers.authorization !== `Bearer ${token}`) { response.writeHead(401); response.end(); return; }
    response.setHeader("Content-Type", "application/json");
    const endpoint = request.url || "";
    if (endpoint === "/api/v1/health") response.end(JSON.stringify({ name:"ADIS KI",version:"fixture",ollama:true }));
    else if (endpoint === "/api/v1/models") response.end(JSON.stringify({models:[{name:"fixture-model-no-inference"}]}));
    else if (endpoint === "/api/v1/chats") response.end(JSON.stringify([{id,title}]));
    else if (endpoint === `/api/v1/chats/${id}`) response.end(JSON.stringify({id,title,messages:[{role:"assistant",content:"UI transport fixture only: testsrc2 pattern and tone, no AI generation.",status:"completed",artifacts:[{name,size:bytes.length,mediaType:"video/mp4",category:"videos"}]}]}));
    else if (endpoint === `/api/v1/files/${name}`) { authenticatedDownload=true;response.setHeader("Content-Type","video/mp4");response.setHeader("Content-Length",bytes.length);response.end(bytes); }
    else { response.writeHead(404);response.end(JSON.stringify({error:"fixture endpoint not provided"})); }
  });
  await new Promise<void>(resolve => server.listen(0,"127.0.0.1",resolve));
  let app: ElectronApplication | undefined;
  try {
    const launched = await launch();app=launched.app;const { page,data }=launched;
    const connected = await page.evaluate(config => window.adis.invoke("backend.connect", config), {url:`http://127.0.0.1:${(server.address() as import("node:net").AddressInfo).port}`,token,pin:""});
    expect(connected.ok,connected.error).toBe(true);
    await page.getByLabel("Status aktualisieren",{exact:true}).click();
    await openExisting(page,id,"video/mp4");
    const video = page.locator(".generated-media video");await video.scrollIntoViewIfNeeded();
    await expect.poll(() => video.evaluate((element:HTMLVideoElement) => element.readyState>=2&&!element.error)).toBe(true);
    const metadata = await video.evaluate(async(element:HTMLVideoElement)=>{element.muted=true;await element.play();return{width:element.videoWidth,height:element.videoHeight,duration:element.duration,src:element.currentSrc};});
    expect(metadata.width).toBe(576);expect(metadata.height).toBe(320);expect(metadata.duration).toBeGreaterThanOrEqual(4);
    await expect.poll(()=>video.evaluate((element:HTMLVideoElement)=>element.currentTime)).toBeGreaterThan(0.2);await video.evaluate((element:HTMLVideoElement)=>element.pause());
    const transport=await secureMediaRange(app,name);expect(transport.type).toBe("video/mp4");expect(authenticatedDownload).toBe(true);
    const save=await saveAndVerify(app,page,name,source);
    await page.screenshot({path:path.join(evidence,"fixture-video-transport.png")});
    await fs.writeFile(path.join(evidence,"fixture-video-result.json"),JSON.stringify({packagedElectron:true,executable,transportTestOnly:true,realModelInference:false,productionBackendUsedForThisVideo:false,authenticatedDownload,playbackMuted:true,audibleVoiceNotTested:true,metadata,transport,save,isolatedData:data,testedAt:new Date().toISOString()},null,2));
  } finally { if(app)await app.close();server.closeAllConnections();await new Promise<void>(resolve=>server.close(()=>resolve())); }
});
