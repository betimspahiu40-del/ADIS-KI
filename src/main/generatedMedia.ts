import { createHash } from "node:crypto";
import { createReadStream } from "node:fs";
import { lstat, mkdir, open, rm } from "node:fs/promises";
import path from "node:path";
import { Readable } from "node:stream";
import { Backend } from "./backend";
import { byteRange, mediaType } from "../shared/generatedMedia";

export function actualMediaHeader(name: string, bytes: Buffer): boolean {
  switch (mediaType(name)) {
    case "image/png": return bytes.subarray(0,8).equals(Buffer.from([137,80,78,71,13,10,26,10]));
    case "image/jpeg": return bytes[0] === 255 && bytes[1] === 216 && bytes[2] === 255;
    case "image/webp": return bytes.toString("ascii",0,4) === "RIFF" && bytes.toString("ascii",8,12) === "WEBP";
    case "image/gif": return ["GIF87a","GIF89a"].includes(bytes.toString("ascii",0,6));
    case "video/mp4": return bytes.toString("ascii",4,8) === "ftyp";
    case "video/webm": return bytes.subarray(0,4).equals(Buffer.from([26,69,223,163]));
    default: return false;
  }
}

/** Credentials remain in the main process. Renderer URLs contain only safe file names. */
export class GeneratedMediaCache {
  private pending = new Map<string, Promise<string>>();
  constructor(private directory: string, private backend: () => Backend) {}
  async file(name: string, signal?: AbortSignal): Promise<string> {
    if (!mediaType(name)) throw new Error("Kein unterstütztes Bild oder Video");
    const backend = this.backend();
    const key = createHash("sha256").update(backend.config.url + "\0" + backend.config.pin + "\0" + backend.config.token + "\0" + name).digest("hex");
    const previous = this.pending.get(key); if (previous) return previous;
    const work = (async () => {
      await mkdir(this.directory, { recursive: true });
      const folder = await lstat(this.directory); if (!folder.isDirectory() || folder.isSymbolicLink()) throw new Error("Ungültiger Mediencache");
      const file = path.join(this.directory, key + "." + name.split(".").at(-1)!.toLowerCase());
      const existing = await lstat(file).catch(() => null);
      if (existing && (!existing.isFile() || existing.isSymbolicLink())) throw new Error("Ungültige Cache-Datei");
      if (!existing) await backend.downloadFile(name, file, signal);
      const handle = await open(file, "r");
      try { const prefix = Buffer.alloc(16); const { bytesRead } = await handle.read(prefix,0,16,0); if (!actualMediaHeader(name,prefix.subarray(0,bytesRead))) throw new Error("Backend-Datei enthält kein passendes Bild-/Videoformat"); }
      catch (error) { await handle.close(); await rm(file,{force:true}); throw error; }
      await handle.close(); return file;
    })();
    this.pending.set(key,work);
    try { return await work; } finally { this.pending.delete(key); }
  }
  async response(name: string, range: string | null, signal?: AbortSignal, head = false): Promise<Response> {
    const type = mediaType(name); if (!type) return new Response("Unsupported media",{status:400});
    const file = await this.file(name,signal), info = await lstat(file), selected = byteRange(range,info.size);
    const headers: Record<string,string> = { "Content-Type":type, "Accept-Ranges":"bytes", "Cache-Control":"private, no-store", "X-Content-Type-Options":"nosniff" };
    if (selected === false) return new Response(null,{status:416,headers:{...headers,"Content-Range":`bytes */${info.size}`}});
    const start = selected?.start || 0, end = selected?.end ?? info.size - 1;
    headers["Content-Length"] = String(end-start+1);
    if (selected) headers["Content-Range"] = `bytes ${start}-${end}/${info.size}`;
    return new Response(head ? null : Readable.toWeb(createReadStream(file,{start,end})) as ReadableStream<Uint8Array>,{status:selected?206:200,headers});
  }
}
