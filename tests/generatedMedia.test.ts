import { afterEach, describe, expect, it } from "vitest";
import http from "node:http";
import { mkdtemp, readFile, readdir, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { Backend } from "../src/main/backend";
import { GeneratedMediaCache, actualMediaHeader } from "../src/main/generatedMedia";
import { byteRange, composerMediaProfile, generationCommand, mediaType, mediaUrl } from "../src/shared/generatedMedia";

const cleanup: (() => Promise<void>)[] = [];
afterEach(async () => { for (const work of cleanup.splice(0).reverse()) await work(); });
async function fixture(handler: http.RequestListener) {
  const folder = await mkdtemp(path.join(tmpdir(), "adis-media-test-"));
  cleanup.push(() => rm(folder, { recursive: true, force: true }));
  const server = http.createServer(handler);
  await new Promise<void>(resolve => server.listen(0, "127.0.0.1", resolve));
  cleanup.push(async () => { server.closeAllConnections(); await new Promise<void>(resolve => server.close(() => resolve())); });
  const port = (server.address() as import("node:net").AddressInfo).port;
  return { folder, backend: new Backend({ url: `http://127.0.0.1:${port}`, token: "test-token-only", pin: "" }) };
}
describe("generation commands and untrusted media paths", () => {
  it("does not let a completed media profile override the selected text model", () => {
    expect(composerMediaProfile("", "Stable Diffusion 1.5", false)).toBe("");
    expect(composerMediaProfile("", "Stable Diffusion 1.5", true)).toBe("Stable Diffusion 1.5");
    expect(composerMediaProfile("/video Wind", "Stable Diffusion 1.5", false)).toBe("Zeroscope 576w");
    expect(composerMediaProfile("neue Textfrage", "Zeroscope 576w", false)).toBe("");
  });
  it("recognizes case-insensitive German images and multiline videos", () => {
    expect(generationCommand(" /BILD ein Haus ")).toEqual({ kind: "image", profile: "Stable Diffusion 1.5", prompt: "ein Haus" });
    expect(generationCommand("/video Wasser\nmit Ton")?.prompt).toBe("Wasser\nmit Ton");
    expect(generationCommand("echo /Bild Test")).toBeNull();
    expect(generationCommand("/videofoo Test")).toBeNull();
    expect(generationCommand("/Bild")?.prompt).toBe("");
  });
  it("only exposes same-origin safe media names", () => {
    expect(mediaUrl("actual-video.mp4")).toBe("adis://app/_generated/actual-video.mp4");
    for (const name of ["../x.png", "a..png", "a/b.png", "a%2f.png", "CON.png", "NUL.mp4", "x.svg", "x.png.", "https://x/y.png"]) expect(mediaType(name)).toBeNull();
    expect(mediaType("image.PNG")).toBe("image/png");
  });
  it("handles explicit, suffix and open-ended byte ranges", () => {
    expect(byteRange(null,100)).toBeNull();
    expect(byteRange("bytes=10-19",100)).toEqual({start:10,end:19});
    expect(byteRange("bytes=90-",100)).toEqual({start:90,end:99});
    expect(byteRange("bytes=-10",100)).toEqual({start:90,end:99});
    expect(byteRange("bytes=0-200",100)).toEqual({start:0,end:99});
    for (const range of ["bytes=100-", "bytes=3-1", "bytes=-0", "bytes=1-2,4-5", "bytes=-", "bytes=999999999999999999999-"]) expect(byteRange(range,100)).toBe(false);
  });
  it("rejects disguised non-media bytes", () => {
    expect(actualMediaHeader("result.png",Buffer.from("not an image"))).toBe(false);
    expect(actualMediaHeader("result.mp4",Buffer.from([0,0,0,24,102,116,121,112,105,115,111,109]))).toBe(true);
  });
});
describe("authenticated bounded media downloads", () => {
  it("streams actual media bytes with authentication without the speech WAV path", async () => {
    let observed = "";
    const {folder,backend}=await fixture((request,response)=> { observed=request.headers.authorization || ""; expect(request.url).toBe("/api/v1/files/clip.mp4"); response.writeHead(200,{"Content-Type":"video/mp4"}); response.write(Buffer.from("first")); response.end(Buffer.from("second")); });
    const output=path.join(folder,"result.mp4");
    expect(await backend.downloadFile("clip.mp4",output)).toBe(11);
    expect(await readFile(output,"utf8")).toBe("firstsecond");
    expect(observed).toBe("Bearer test-token-only");
    expect(await readdir(folder)).toEqual(["result.mp4"]);
  });
  it("bounds chunked files and retains a previous destination after failure", async () => {
    const {folder,backend}=await fixture((_request,response)=> { response.writeHead(200); response.write("1234"); response.end("5678"); });
    const output=path.join(folder,"previous.png");await writeFile(output,"previous");
    await expect(backend.downloadFile("x.png",output,undefined,4)).rejects.toThrow("überschreitet");
    expect(await readFile(output,"utf8")).toBe("previous");
    expect(await readdir(folder)).toEqual(["previous.png"]);
  });
  it("rejects redirects and does not create a destination", async () => {
    const {folder,backend}=await fixture((_request,response)=> { response.writeHead(302,{Location:"https://example.invalid/secret"});response.end(); });
    await expect(backend.downloadFile("x.png",path.join(folder,"x.png"))).rejects.toThrow("HTTP 302");
    expect(await readdir(folder)).toEqual([]);
  });
  it("cancels an in-flight authenticated transfer and removes its partial file", async () => {
    let begin!: () => void;const started=new Promise<void>(resolve=>{begin=resolve;});
    const {folder,backend}=await fixture((_request,response)=>{response.writeHead(200);response.write("partial");begin();});
    const abort=new AbortController(),output=path.join(folder,"cancelled.mp4");
    const transfer=backend.downloadFile("clip.mp4",output,abort.signal);
    const assertion=expect(transfer).rejects.toThrow();await started;abort.abort();await assertion;
    expect(await readdir(folder)).toEqual([]);
  });
  it("supports real cached range reads and rejects wrong media signatures", async () => {
    const image=Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=","base64");let requests=0;
    const {folder,backend}=await fixture((request,response)=>{requests++;response.end(request.url?.endsWith("bad.png")?Buffer.from("fakeimage"):image);});
    const cache=new GeneratedMediaCache(path.join(folder,"cache"),()=>backend);
    const response=await cache.response("image.png","bytes=0-7");
    expect(response.status).toBe(206);expect(response.headers.get("content-type")).toBe("image/png");
    expect(Buffer.from(await response.arrayBuffer())).toEqual(image.subarray(0,8));
    expect((await cache.response("image.png","bytes=999-")).status).toBe(416);
    expect(requests).toBe(1);
    await expect(cache.file("bad.png")).rejects.toThrow("Bild-/Videoformat");
    expect((await readdir(path.join(folder,"cache"))).length).toBe(1);
  });
});
