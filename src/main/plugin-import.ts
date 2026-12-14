import path from "node:path";
import { lstat, mkdir, readFile, readdir, writeFile } from "node:fs/promises";
import { createHash } from "node:crypto";
import { fromBuffer, type ZipFile, type Entry } from "yauzl";
import { PluginSchema } from "./extensions";
import { parseMcpImport } from "./mcp-discovery";
import type { Plugin } from "../shared/protocol";

const MAX_PACKAGE = 48 * 1024 * 1024;
const MAX_FILES = 1500;
const MAX_MANIFEST = 128 * 1024;
const safeSegment = /^(?!\.{1,2}$)(?!(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\.|$))[^<>:"\\|?*\x00-\x1f/]{1,120}(?<![. ])$/i;
const checkPath = (entry: string) => {
  if (entry.length > 440 || !entry.split("/").every(segment => safeSegment.test(segment)))
    throw new Error("Unsicherer Eintrag im Plugin-Paket");
};
type Candidate = { plugin: Plugin; base: string; manifest: string };
export type PluginPackage = { files: Map<string, Buffer>; candidates: Candidate[]; issues: string[]; bundled: boolean };

async function readChecked(file: string, limit = MAX_PACKAGE) {
  const info = await lstat(file);
  if (!info.isFile() || info.isSymbolicLink() || info.size > limit) throw new Error("Plugin-Datei ist ungültig oder zu groß");
  const bytes = await readFile(file);
  if (bytes.length > limit) throw new Error("Plugin-Datei ist zu groß");
  return bytes;
}

function collectZip(bytes: Buffer, add: (name: string, bytes: Buffer) => void) {
  return new Promise<void>((resolve, reject) => {
    fromBuffer(bytes, { lazyEntries: true, validateEntrySizes: true }, (error, zip?: ZipFile) => {
      if (error || !zip) { reject(error || new Error("ZIP kann nicht gelesen werden")); return; }
      const fail = (err: unknown) => { zip.close(); reject(err); };
      zip.on("error", fail);
      zip.on("end", resolve);
      if (zip.entryCount > MAX_FILES) { fail(new Error("Zu viele ZIP-Einträge")); return; }
      let declared = 0;
      zip.on("entry", (entry: Entry) => {
        void (async () => {
          const name = entry.fileName;
          checkPath(name.replace(/\/$/, ""));
          if ((entry.externalFileAttributes >>> 16 & 0xf000) === 0xa000) throw new Error("ZIP enthält einen symbolischen Link");
          if (!name.endsWith("/")) {
            declared += entry.uncompressedSize;
            if (declared > MAX_PACKAGE) throw new Error("Entpacktes Plugin-Paket ist zu groß");
            const stream = await new Promise<NodeJS.ReadableStream>((okay, bad) => zip.openReadStream(entry, (err, data) => err || !data ? bad(err || new Error("ZIP-Datei fehlt")) : okay(data)));
            const chunks: Buffer[] = [];
            let size = 0;
            for await (const chunk of stream) {
              const part = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk);
              size += part.length;
              if (size > entry.uncompressedSize) throw new Error("Ungültige ZIP-Größenangabe");
              chunks.push(part);
            }
            add(name, Buffer.concat(chunks));
          }
          zip.readEntry();
        })().catch(fail);
      });
      zip.readEntry();
    });
  });
}

function parsedJson(bytes: Buffer) {
  if (bytes.length > MAX_MANIFEST) throw new Error("Manifest ist zu groß");
  const value = JSON.parse(bytes.toString("utf8").replace(/^\uFEFF/, ""));
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new Error("Manifest muss ein JSON-Objekt sein");
  return value;
}

export async function scanPluginPackage(source: string, mode: "file" | "folder"): Promise<PluginPackage> {
  const files = new Map<string, Buffer>();
  const names = new Set<string>();
  let total = 0;
  const add = (filename: string, bytes: Buffer) => {
    checkPath(filename);
    const key = filename.normalize("NFC").toLowerCase();
    total += bytes.length;
    if (names.has(key) || files.size >= MAX_FILES || total > MAX_PACKAGE) throw new Error("Doppelte Dateien oder zu großes Plugin-Paket");
    names.add(key);
    files.set(filename, bytes);
  };
  const folder = async (relative: string) => {
    if (relative.split("/").length > 10) throw new Error("Plugin-Ordner ist zu tief verschachtelt");
    for (const entry of await readdir(path.join(source, relative), { withFileTypes: true })) {
      if (entry.name === ".git") continue;
      const name = relative ? relative + "/" + entry.name : entry.name;
      checkPath(name);
      if (entry.isSymbolicLink()) throw new Error("Plugin-Ordner enthält einen symbolischen Link");
      if (entry.isDirectory()) await folder(name);
      else if (entry.isFile()) add(name, await readChecked(path.join(source, name), MAX_PACKAGE - total));
    }
  };
  const extension = path.extname(source).toLowerCase();
  if (mode === "folder") {
    const root = await lstat(source);
    if (!root.isDirectory() || root.isSymbolicLink()) throw new Error("Ungültiger Plugin-Ordner");
    await folder("");
  } else if (extension === ".zip") await collectZip(await readChecked(source), add);
  else if (extension === ".json") add(path.basename(source), await readChecked(source, MAX_MANIFEST));
  else throw new Error("Bitte JSON, ZIP oder einen Plugin-Ordner auswählen");

  const issues: string[] = [];
  const candidates: Candidate[] = [];
  const consumed = new Set<string>();
  const manifests = [...files].filter(([name]) => /\.json$/i.test(name)).sort(([a],[b]) =>
    Number(b.endsWith(".codex-plugin/plugin.json")) - Number(a.endsWith(".codex-plugin/plugin.json")));
  for (const [filename, bytes] of manifests) {
    if (consumed.has(filename)) continue;
    try {
      const raw = parsedJson(bytes);
      const codex = filename.endsWith(".codex-plugin/plugin.json");
      const directory = (codex ? path.posix.dirname(path.posix.dirname(filename)) : path.posix.dirname(filename));
      const base = directory === "." ? "" : directory;
      const digest = createHash("sha256").update(bytes).digest("hex");
      const adis = PluginSchema.safeParse(raw);
      if (adis.success) {
        if (adis.data.kind !== "mcp") throw new Error("Integrierte Funktionen können nicht über ein Manifest installiert werden");
        candidates.push({ plugin: {...adis.data, enabled:false, sha256:digest}, base, manifest:filename });
        continue;
      }
      if (!codex && !raw.mcpServers && !raw.servers && !raw.command && !raw.url) {
        if (mode === "file" && extension === ".json") throw new Error("ADIS- oder MCP-Manifest erwartet");
        continue;
      }
      let payload = raw;
      if (codex) {
        if (typeof raw.mcpServers === "string") {
          const relative = raw.mcpServers.replace(/^\.\//,"");
          checkPath(relative);
          const reference = path.posix.join(base, relative);
          const content = files.get(reference);
          if (!content) throw new Error("MCP-Manifest des Plugins fehlt im Paket");
          consumed.add(reference);
          payload = parsedJson(content);
        } else if (raw.mcpServers && typeof raw.mcpServers === "object") payload = {mcpServers:raw.mcpServers};
        else throw new Error("Dieses Paket enthält keine von ADIS unterstützte MCP-Integration");
      }
      const servers = parseMcpImport(JSON.stringify(payload));
      for (const server of servers) {
        const id = createHash("sha256").update(digest + "\n" + JSON.stringify(server)).digest("hex").slice(0,24);
        const name = codex && typeof raw.name === "string" && servers.length === 1 ? raw.name.slice(0,100) : server.name;
        candidates.push({manifest:filename, base, plugin:{
          id:"mcp." + id, name, kind:"mcp", apiVersion:1, enabled:false, mcp:server, sha256:digest,
          version: typeof raw.version === "string" && /^\d+\.\d+\.\d+$/.test(raw.version) ? raw.version : "0.0.0",
          publisher: typeof raw.author?.name === "string" ? raw.author.name.slice(0,100) : "Lokaler Import",
          description: typeof raw.description === "string" ? raw.description.slice(0,1000) : "MCP · " + server.name,
          permissions:[server.transport === "stdio" ? "Lokales Programm" : "MCP-Verbindung"],
        }});
      }
    } catch (e) {
      if (/(?:plugin|mcp).*\.json$/.test(filename) || extension === ".json")
        issues.push(filename + " · " + (e as Error).message);
    }
  }
  const unique = new Map<string,Candidate>();
  for (const candidate of candidates) {
    if (unique.has(candidate.plugin.id)) issues.push(candidate.manifest + " · Doppelte Plugin-ID");
    else unique.set(candidate.plugin.id,candidate);
  }
  if (unique.size > 25) throw new Error("Ein Import darf höchstens 25 Plugins enthalten");
  if (!unique.size && !issues.length) issues.push("Keine unterstützten Plugin-Manifeste gefunden");
  return { files, candidates:[...unique.values()], issues, bundled: mode === "folder" || extension === ".zip" };
}

export async function installPluginPackage(scan: PluginPackage, root: string, selected: string[]) {
  const candidates = scan.candidates.filter(candidate => selected.includes(candidate.plugin.id));
  if (!candidates.length || candidates.length !== new Set(selected).size) throw new Error("Ungültige Plugin-Auswahl");
  if (scan.bundled) {
    await mkdir(root);
    for (const [name, bytes] of scan.files) {
      const destination = path.join(root, name);
      await mkdir(path.dirname(destination), { recursive:true });
      await writeFile(destination, bytes, { flag:"wx" });
    }
  }
  return candidates.map(({ plugin, base }) => {
    if (!scan.bundled || !plugin.mcp || plugin.mcp.transport !== "stdio") return plugin;
    const directory = path.join(root, base);
    const resolve = (value: string) => {
      const normalized = value.replace(/\\/g,"/");
      const marker = "$" + "{PLUGIN_ROOT}";
      if (normalized === marker || normalized === ".") return directory;
      if (!normalized.startsWith(marker + "/") && !normalized.startsWith("./")) return value;
      const relative = normalized.startsWith("./") ? normalized.slice(2) : normalized.slice(marker.length + 1);
      checkPath(relative);
      return path.join(directory, relative);
    };
    return {...plugin, mcp:{...plugin.mcp, command:resolve(plugin.mcp.command || ""), args:plugin.mcp.args?.map(resolve), cwd:plugin.mcp.cwd ? resolve(plugin.mcp.cwd) : directory}};
  });
}
