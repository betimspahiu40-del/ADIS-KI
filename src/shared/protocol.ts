import { z } from "zod";
export const ToolSchema = z.object({
  tool: z.enum([
    "directory.list",
    "directory.create",
    "file.read",
    "file.search",
    "file.write",
    "file.move",
    "file.delete",
    "file.restore",
    "git.status",
    "git.diff",
    "git.init",
    "git.stage",
    "git.commit",
    "git.worktree",
    "shell.exec",
    "process.stop",
    "doctor",
    "terminal.open",
    "terminal.input",
    "terminal.resize",
    "terminal.close",
    "windows.list",
    "ui.inspect",
    "mouse.click",
    "mouse.move",
    "mouse.scroll",
    "mouse.drag",
    "keyboard.type",
    "keyboard.shortcut",
    "window.focus",
  ]),
  args: z.record(z.string(), z.unknown()).default({}),
});
export type ToolRequest = z.infer<typeof ToolSchema>;
export type Workspace = {
  id: string;
  name: string;
  path: string;
  favorite?: boolean;
  prompt?: string;
};
export type ToolResult = {
  ok: boolean;
  result?: any;
  error?: string;
  code?: string;
};
export type Event = { type: string; [key: string]: any };
export type ContextUsage = { usedTokens: number; capacityTokens: number; percent: number; estimated: boolean; phase: string; compactions: number; compactedAt?: string; beforeTokens?: number; savedTokens?: number; triggerPercent?: number };
export type Preferences = {
  schemaVersion: 1;
  theme: "dark" | "light" | "system";
  accent: string;
  sidebarWidth: number;
  inspectorWidth: number;
  terminalHeight: number;
  maxSteps?: number; // Legacy preference; desktop agent no longer has a step cap.
  executionMode: "ask" | "full";
  fullAccessWorkspaces: string[];
  reasoning: "light" | "medium" | "high" | "ultra";
  shell: "powershell" | "cmd" | "pwsh";
  fontSize: number;
  backendUrl: string;
  projects: Workspace[];
  activeWorkspace: string;
  projectChats: Record<string, string[]>;
  mcp: McpConfig[];
  plugins: Plugin[];
  computerEnabled: boolean;
  lastChat?: string;
};
export type McpConfig = {
  id: string;
  name: string;
  transport: "stdio" | "http";
  command?: string;
  args?: string[];
  env?: Record<string, string>;
  url?: string;
  allowedTools: string[];
};
export type Plugin = {
  id: string;
  name: string;
  version: string;
  apiVersion: 1;
  publisher: string;
  description: string;
  permissions: string[];
  kind: "computer-use" | "mcp";
  mcp?: Omit<McpConfig, "id">;
  enabled: boolean;
  sha256?: string;
};
export const mutating = new Set([
  "directory.create",
  "file.write",
  "file.move",
  "file.delete",
  "file.restore",
  "git.init",
  "git.stage",
  "git.commit",
  "git.worktree",
  "shell.exec",
  "process.stop",
]);
export function needsApproval(tool: string) {
  return (
    mutating.has(tool) ||
    tool.startsWith("mouse.") ||
    tool.startsWith("keyboard.") ||
    tool === "window.focus"
  );
}
export function safeRelative(path: string) {
  return (
    path.length < 2048 &&
    !path.includes("\0") &&
    !/^[\\/]|^[A-Za-z]:|:|(^|[\\/])\.\.([\\/]|$)/.test(path) &&
    !path
      .split(/[\\/]/)
      .some(
        (p) =>
          [".git", ".data", "node_modules", ".adis-backups", ".env"].includes(
            p,
          ) || /\.(token|pem|p12|key)$/i.test(p),
      )
  );
}
export function normalizePin(pin: string) {
  return pin.replace(/[:\s]/g, "").toUpperCase();
}
export function approvalLabel(req: ToolRequest) {
  return `${req.tool}\n${JSON.stringify(req.args, null, 2)}`;
}
export function allowExternal(url: string) {
  try {
    return ["http:", "https:"].includes(new URL(url).protocol);
  } catch {
    return false;
  }
}
