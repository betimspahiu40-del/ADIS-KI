import { describe, it, expect } from "vitest";
import {
  safeRelative,
  needsApproval,
  ToolSchema,
  normalizePin,
  allowExternal,
} from "../src/shared/protocol";
import { PluginSchema } from "../src/main/extensions";
describe("Desktop permissions", () => {
  it.each([
    "../secret",
    "C:\\Windows\\system.ini",
    "/etc/passwd",
    "x:secret",
    ".data/access.token",
    ".git/config",
    "folder/../.env",
    "secret.pem",
  ])("rejects protected or escaping path %s", (p) =>
    expect(safeRelative(p)).toBe(false),
  );
  it("allows scoped source files", () =>
    expect(safeRelative("src/app.tsx")).toBe(true));
  it.each([
    "file.write",
    "file.delete",
    "shell.exec",
    "git.commit",
    "keyboard.type",
    "mouse.click",
  ])("requires approval for %s", (t) => expect(needsApproval(t)).toBe(true));
  it("never accepts an unregistered runner tool", () =>
    expect(() =>
      ToolSchema.parse({ tool: "system.remote", args: {} }),
    ).toThrow());
  it("normalizes certificate pins", () =>
    expect(normalizePin("AA:bb 10")).toBe("AABB10"));
  it.each(["file:///C:/Windows", "javascript:alert(1)", "adis://app/settings"])(
    "blocks external protocol %s",
    (u) => expect(allowExternal(u)).toBe(false),
  );
  it("allows web sources", () =>
    expect(allowExternal("https://learn.microsoft.com/")).toBe(true));
});
describe("declarative plugin boundary", () => {
  const plugin = {
    id: "adis.example",
    name: "Example",
    version: "1.0.0",
    apiVersion: 1,
    publisher: "ADIS",
    description: "Local tools",
    permissions: ["mcp"],
    kind: "mcp",
    mcp: {
      name: "Example",
      transport: "stdio",
      command: "node.exe",
      args: ["server.mjs"],
      allowedTools: [],
    },
  };
  it("imports disabled", () =>
    expect(PluginSchema.parse(plugin).enabled).toBe(false));
  it("rejects executable injection fields", () =>
    expect(() =>
      PluginSchema.parse({ ...plugin, execute: "powershell evil" }),
    ).toThrow());
  it("rejects incompatible api", () =>
    expect(() => PluginSchema.parse({ ...plugin, apiVersion: 2 })).toThrow());
});
