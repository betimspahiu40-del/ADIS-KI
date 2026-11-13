import { afterAll, expect, it } from "vitest";
import { mkdtemp, mkdir, writeFile, rm, utimes } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import {
  discoverLocalMcp,
  expandMcpCommand,
  parseMcpImport,
  resolveMcpExecutable,
  validateMcpConfig,
} from "../src/main/mcp-discovery";

const root = await mkdtemp(path.join(os.tmpdir(), "adis-mcp-test-"));
afterAll(async () => {
  if (
    path.dirname(root) !== path.resolve(os.tmpdir()) ||
    !path.basename(root).startsWith("adis-mcp-test-")
  )
    throw new Error("Unexpected fixture cleanup scope");
  await rm(root, { recursive: true, force: true });
});

it("imports standard JSON with missing args and does not start programs", () => {
  expect(
    parseMcpImport(
      JSON.stringify({ mcpServers: { Roblox: { command: process.execPath } } }),
    ),
  ).toEqual([
    {
      name: "Roblox",
      transport: "stdio",
      command: process.execPath,
      args: [],
      allowedTools: [],
    },
  ]);
});
it("accepts fenced JSON and environment without exposing or executing it", () => {
  const parsed = parseMcpImport(
    '```json\n{"mcpServers":{"Local":{"command":"node","args":["server.mjs"],"env":{"TEST_VALUE":"fixture-only"}}}}\n```',
  );
  expect(parsed[0].env?.TEST_VALUE).toBe("fixture-only");
  expect(parsed[0].allowedTools).toEqual([]);
});
it("imports VS Code HTTP servers and single config", () => {
  expect(
    parseMcpImport(
      '{"servers":{"Docs":{"type":"http","url":"https://example.test/mcp"}}}',
    )[0].transport,
  ).toBe("http");
  expect(parseMcpImport('{"name":"One","command":"node"}')[0].name).toBe("One");
});
it("reports invalid, incomplete or unrelated JSON instead of a parser stack", () => {
  expect(() => parseMcpImport('{"mcpServers":')).toThrow(
    "MCP-JSON ist ungültig",
  );
  expect(() => parseMcpImport('{"mcpServers":{"Broken":{}}}')).toThrow(
    "Programm",
  );
  expect(() => parseMcpImport('{"example":true}')).toThrow(
    "Keine MCP-Konfiguration",
  );
  expect(() => parseMcpImport('{"mcpServers":[]}')).toThrow("Objekt");
});
it("rejects oversized imports and NUL environment values", () => {
  expect(() => parseMcpImport(" ".repeat(131073))).toThrow("zu groß");
  expect(() =>
    parseMcpImport(
      JSON.stringify({
        mcpServers: { A: { command: "node", env: { VALUE: "bad\0value" } } },
      }),
    ),
  ).toThrow("ungültig");
});
it("resolves an existing executable including a quoted path", async () => {
  const resolved = await resolveMcpExecutable('"' + process.execPath + '"');
  expect(path.basename(resolved).toLowerCase()).toBe(
    path.basename(process.execPath).toLowerCase(),
  );
});
it("rejects a selected directory, missing executable and a relative path", async () => {
  await expect(resolveMcpExecutable(root)).rejects.toThrow("keinen Ordner");
  await expect(
    resolveMcpExecutable(path.join(root, "missing.exe")),
  ).rejects.toThrow("nicht gefunden");
  await expect(resolveMcpExecutable("folder/server.exe")).rejects.toThrow(
    "vollständigen Pfad",
  );
});
it("expands Windows environment syntax without shell evaluation", () => {
  expect(
    expandMcpCommand("%LOCALAPPDATA%\\Roblox\\StudioMCP.exe", {
      LocalAppData: "C:\\Fixture",
    }),
  ).toBe("C:\\Fixture\\Roblox\\StudioMCP.exe");
  expect(
    expandMcpCommand("${env:TOOLS}/server.exe", { TOOLS: "C:/Tools" }),
  ).toBe("C:/Tools/server.exe");
  expect(() => expandMcpCommand("%MISSING%\\server.exe", {})).toThrow("fehlt");
  expect(() => expandMcpCommand("node\nsecond")).toThrow("ungültige");
});
it("enforces HTTPS or loopback and refuses credentials inside URLs", async () => {
  const base = { name: "HTTP", transport: "http" as const, allowedTools: [] };
  await expect(
    validateMcpConfig({ ...base, url: "http://example.test/mcp" }),
  ).rejects.toThrow("HTTPS");
  await expect(
    validateMcpConfig({
      ...base,
      url: "https://user:password@example.test/mcp",
    }),
  ).rejects.toThrow("nicht in URLs");
  expect(
    (await validateMcpConfig({ ...base, url: "http://[::1]:8000/mcp" })).url,
  ).toContain("[::1]");
});
it("discovers newest installed StudioMCP in a bounded known location", async () => {
  const old = path.join(
    root,
    "Roblox",
    "Versions",
    "version-old",
    "StudioMCP.exe",
  );
  const fresh = path.join(
    root,
    "Roblox",
    "Versions",
    "version-new",
    "StudioMCP.exe",
  );
  await mkdir(path.dirname(old), { recursive: true });
  await mkdir(path.dirname(fresh), { recursive: true });
  await writeFile(old, "discovery fixture only");
  await writeFile(fresh, "discovery fixture only");
  await utimes(old, 100, 100);
  await utimes(fresh, 200, 200);
  const discovered = await discoverLocalMcp({ localAppData: root });
  expect(discovered).toHaveLength(1);
  expect(discovered[0].command).toBe(fresh);
  expect(discovered[0].args).toEqual([]);
  expect(discovered[0].allowedTools).toEqual([]);
});
it("returns no fabricated server when Roblox is not installed", async () => {
  expect(
    await discoverLocalMcp({ localAppData: path.join(root, "absent") }),
  ).toEqual([]);
});
