import path from "node:path";
import { readdir, realpath, stat } from "node:fs/promises";
import { z } from "zod";
import type { McpConfig } from "../shared/protocol";

export type McpDraft = Omit<McpConfig, "id">;
export const McpEnvironmentSchema = z
  .record(
    z.string().regex(/^[A-Za-z_][A-Za-z0-9_]*$/),
    z
      .string()
      .max(16384)
      .refine((value) => !value.includes("\0")),
  )
  .refine(
    (env) => Object.keys(env).length <= 100,
    "Zu viele MCP-Umgebungsvariablen",
  );

const ImportEntry = z
  .object({
    name: z.string().min(1).max(100).optional(),
    transport: z.enum(["stdio", "http", "streamable-http"]).optional(),
    type: z.enum(["stdio", "http", "streamable-http"]).optional(),
    command: z.string().max(2000).optional(),
    args: z.array(z.string().max(2000)).max(100).default([]),
    cwd: z.string().min(1).max(2000).optional(),
    env: McpEnvironmentSchema.optional(),
    url: z.string().url().max(2000).optional(),
    allowedTools: z.array(z.string().min(1).max(100)).max(200).default([]),
  })
  .strict();

/** Parse only; starting a server remains an explicit main-process action. */
export function parseMcpImport(input: string): McpDraft[] {
  if (input.length > 131072)
    throw new Error("MCP-JSON ist zu groß (maximal 128 KiB)");
  let text = input.replace(/^\uFEFF/, "").trim();
  if (text.startsWith("```")) {
    const fenced = /^```(?:json)?\s*\r?\n([\s\S]*?)\r?\n```$/i.exec(text);
    if (!fenced) throw new Error("Bitte vollständiges MCP-JSON senden");
    text = fenced[1];
  }
  let value: unknown;
  try {
    value = JSON.parse(text);
  } catch {
    throw new Error(
      "MCP-JSON ist ungültig. Prüfe Kommas, Anführungszeichen und Klammern.",
    );
  }
  if (!value || typeof value !== "object" || Array.isArray(value))
    throw new Error("Erwartet wird ein JSON-Objekt mit mcpServers");
  const object = value as Record<string, unknown>;
  let entries: [string, unknown][];
  if (object.mcpServers !== undefined) {
    if (
      !object.mcpServers ||
      typeof object.mcpServers !== "object" ||
      Array.isArray(object.mcpServers)
    )
      throw new Error("mcpServers muss ein Objekt mit Servernamen sein");
    entries = Object.entries(object.mcpServers);
  } else if (object.servers !== undefined) {
    if (
      !object.servers ||
      typeof object.servers !== "object" ||
      Array.isArray(object.servers)
    )
      throw new Error("servers muss ein Objekt mit Servernamen sein");
    entries = Object.entries(object.servers);
  } else if (object.command || object.url) {
    entries = [
      [
        typeof object.name === "string"
          ? object.name
          : "Importierter MCP-Server",
        object,
      ],
    ];
  } else
    throw new Error(
      "Keine MCP-Konfiguration gefunden. Erwartet: { mcpServers: { Name: { command, args } } }",
    );
  if (!entries.length || entries.length > 25)
    throw new Error("Importiere zwischen einem und 25 MCP-Servern");
  return entries.map(([name, raw]) => {
    const parsed = ImportEntry.safeParse(raw);
    if (!parsed.success)
      throw new Error(
        `MCP-Konfiguration „${name}“ ist ungültig: ${parsed.error.issues.map((i) => i.path.join(".") + ": " + i.message).join("; ")}`,
      );
    const entry = parsed.data;
    const transport =
      (entry.transport || entry.type || (entry.url ? "http" : "stdio")) ===
      "stdio"
        ? "stdio"
        : "http";
    if (transport === "stdio" && !entry.command)
      throw new Error(`MCP-Programm für „${name}“ fehlt`);
    if (transport === "http" && !entry.url)
      throw new Error(`MCP-URL für „${name}“ fehlt`);
    if (!name || name.length > 100)
      throw new Error("MCP-Servername ist zu lang oder leer");
    return {
      name: entry.name || name,
      transport,
      ...(transport === "stdio"
        ? {
            command: entry.command,
            args: entry.args,
            ...(entry.cwd ? { cwd: entry.cwd } : {}),
            ...(entry.env ? { env: entry.env } : {}),
          }
        : { url: entry.url }),
      allowedTools: entry.allowedTools,
    };
  });
}

export function expandMcpCommand(
  command: string,
  environment: NodeJS.ProcessEnv = process.env,
) {
  const clean = command.trim().replace(/^"([^"]+)"$/, "$1");
  if (!clean || /[\r\n\0]/.test(clean))
    throw new Error("MCP-Programm fehlt oder enthält ungültige Zeichen");
  return clean.replace(
    /%([A-Za-z_][A-Za-z0-9_]*)%|\$\{env:([A-Za-z_][A-Za-z0-9_]*)\}/g,
    (_match, first, second) => {
      const name = first || second;
      const key = Object.keys(environment).find(
        (key) => key.toLowerCase() === name.toLowerCase(),
      );
      const value = key ? environment[key] : undefined;
      if (!value)
        throw new Error(`Umgebungsvariable ${name} für MCP-Programm fehlt`);
      return value;
    },
  );
}

export async function resolveMcpExecutable(
  command: string,
  environment: NodeJS.ProcessEnv = process.env,
) {
  const expanded = expandMcpCommand(command, environment);
  let candidates: string[];
  if (path.isAbsolute(expanded)) candidates = [expanded];
  else {
    if (/[\\/]/.test(expanded))
      throw new Error(
        "MCP-Programm braucht einen vollständigen Pfad oder einen Programmnamen aus PATH",
      );
    const value = environment.PATH || environment.Path || "";
    const suffixes = path.extname(expanded)
      ? [""]
      : process.platform === "win32"
        ? (environment.PATHEXT || ".EXE;.CMD;.BAT;.COM").split(";")
        : [""];
    candidates = value
      .split(path.delimiter)
      .filter((directory) => path.isAbsolute(directory))
      .flatMap((directory) =>
        suffixes.map((suffix) =>
          path.join(directory.replace(/^"|"$/g, ""), expanded + suffix),
        ),
      );
  }
  for (const candidate of candidates) {
    try {
      const info = await stat(candidate);
      if (info.isDirectory())
        throw new Error(
          "MCP benötigt eine Programmdatei, keinen Ordner. Für Roblox Studio wähle StudioMCP.exe.",
        );
      if (info.isFile()) {
        const resolved = await realpath(candidate);
        if (
          process.platform === "win32" &&
          !/\.(exe|cmd|bat|com)$/i.test(resolved)
        )
          throw new Error(
            "MCP benötigt eine ausführbare EXE-, CMD- oder BAT-Datei",
          );
        if (/RobloxStudioBeta\.exe$/i.test(resolved))
          throw new Error(
            "RobloxStudioBeta.exe ist die Oberfläche. Verwende StudioMCP.exe oder die automatische Roblox-Erkennung.",
          );
        return resolved;
      }
    } catch (error) {
      if (
        (error as NodeJS.ErrnoException).code === "ENOENT" ||
        (error as NodeJS.ErrnoException).code === "ENOTDIR"
      )
        continue;
      throw error;
    }
  }
  throw new Error(
    "MCP-Programm nicht gefunden. Wähle die tatsächliche ausführbare Datei oder nutze die lokale Erkennung.",
  );
}

export async function validateMcpConfig<T extends McpDraft>(
  config: T,
): Promise<T> {
  if (config.transport === "stdio") {
    const cwd = config.cwd;
    if (cwd && (!path.isAbsolute(cwd) || !(await stat(cwd).catch(() => null))?.isDirectory()))
      throw new Error("Das MCP-Arbeitsverzeichnis wurde nicht gefunden");
    return {
      ...config,
      command: await resolveMcpExecutable(config.command || ""),
      args: config.args || [],
      ...(cwd ? { cwd: await realpath(cwd) } : {}),
    };
  }
  const url = new URL(config.url || "");
  if (url.username || url.password)
    throw new Error("MCP-Zugangsdaten gehören nicht in URLs");
  if (
    url.protocol !== "https:" &&
    !(
      url.protocol === "http:" &&
      ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname)
    )
  )
    throw new Error("MCP erfordert HTTPS oder Loopback");
  return config;
}

/** Deliberately bounded known application locations; never searches a user's disk. */
export async function discoverLocalMcp(
  options: { localAppData?: string } = {},
): Promise<McpDraft[]> {
  const base = options.localAppData || process.env.LOCALAPPDATA;
  if (!base) return [];
  const versions = path.join(base, "Roblox", "Versions");
  const directories = await readdir(versions, { withFileTypes: true }).catch(
    () => [],
  );
  const candidates = await Promise.all(
    directories
      .filter((d) => d.isDirectory() && /^version-[a-zA-Z0-9-]+$/.test(d.name))
      .slice(0, 100)
      .map(async (directory) => {
        const command = path.join(versions, directory.name, "StudioMCP.exe");
        const info = await stat(command).catch(() => null);
        return info?.isFile() ? { command, modified: info.mtimeMs } : null;
      }),
  );
  const latest = candidates
    .filter(
      (candidate): candidate is { command: string; modified: number } =>
        !!candidate,
    )
    .sort((a, b) => b.modified - a.modified)[0];
  return latest
    ? [
        {
          name: "Roblox Studio",
          transport: "stdio",
          command: await realpath(latest.command),
          args: [],
          allowedTools: [],
        },
      ]
    : [];
}
