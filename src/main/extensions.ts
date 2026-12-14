import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";
import { z } from "zod";
import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { McpConfig, Plugin } from "../shared/protocol";
import { McpEnvironmentSchema, validateMcpConfig } from "./mcp-discovery";
import {
  ToolListChangedNotificationSchema,
  ResourceListChangedNotificationSchema,
  PromptListChangedNotificationSchema,
} from "@modelcontextprotocol/sdk/types.js";
export const McpSchema = z
  .object({
    name: z.string().min(1).max(100),
    transport: z.enum(["stdio", "http"]),
    command: z.string().max(2000).optional(),
    args: z.array(z.string().max(2000)).max(50).optional(),
    cwd: z.string().min(1).max(2000).optional(),
    env: McpEnvironmentSchema.optional(),
    url: z.string().url().optional(),
    allowedTools: z.array(z.string().max(100)).max(200),
  })
  .strict();
export const PluginSchema = z
  .object({
    id: z.string().regex(/^[a-z][a-z0-9.-]{2,80}$/),
    name: z.string().min(1).max(100),
    version: z.string().regex(/^\d+\.\d+\.\d+$/),
    apiVersion: z.literal(1),
    publisher: z.string().max(100),
    description: z.string().max(1000),
    permissions: z.array(z.string()).max(20),
    kind: z.enum(["computer-use", "mcp"]),
    mcp: McpSchema.optional(),
    enabled: z.boolean().default(false),
  })
  .strict()
  .refine((p) => p.kind !== "mcp" || !!p.mcp, "MCP-Konfiguration fehlt");
export async function readPlugin(file: string): Promise<Plugin> {
  const bytes = await readFile(file);
  if (bytes.length > 32000) throw new Error("Manifest zu groß");
  const parsed = PluginSchema.parse(
    JSON.parse(bytes.toString("utf8").replace(/^\uFEFF/, "")),
  );
  return {
    ...parsed,
    enabled: false,
    sha256: createHash("sha256").update(bytes).digest("hex"),
  };
}
export class Extensions {
  clients = new Map<string, Client>();
  private descriptions = new Map<string, McpDescription>();
  private errors = new Map<string, string>();
  private connectionKeys = new Map<string, string>();
  matches(config: McpConfig) {
    return this.clients.has(config.id) && this.connectionKeys.get(config.id) === this.connectionKey(config);
  }
  private connectionKey(config: McpConfig) {
    return JSON.stringify({ transport: config.transport, command: config.command, args: config.args, cwd:config.cwd, url: config.url, env: config.env });
  }
  async connect(config: McpConfig, signal?: AbortSignal) {
    signal?.throwIfAborted();
    config = await validateMcpConfig(config);
    await this.disconnect(config.id);
    const client = new Client(
      { name: "ADIS-KI-Desktop", version: "0.1.0" },
      { capabilities: {} },
    );
    let stderr = "";
    const redact = (message: string) => {
      let text = message;
      for (const value of Object.values(config.env || {}))
        if (value.length >= 4) text = text.split(value).join("[geschützt]");
      return text
        .replace(/(bearer\s+)[A-Za-z0-9._~+/=-]+/gi, "$1[geschützt]")
        .slice(-2000);
    };
    client.onclose = () => {
      if (this.clients.get(config.id) === client) {
        this.clients.delete(config.id);
        this.descriptions.delete(config.id);
        this.connectionKeys.delete(config.id);
      }
    };
    client.onerror = (error) =>
      this.errors.set(config.id, redact(error.message));
    for (const schema of [
      ToolListChangedNotificationSchema,
      ResourceListChangedNotificationSchema,
      PromptListChangedNotificationSchema,
    ])
      client.setNotificationHandler(schema, async () => {
        this.descriptions.delete(config.id);
      });
    try {
      if (config.transport === "http") {
        const u = new URL(config.url || "");
        if (
          u.protocol !== "https:" &&
          !(
            u.protocol === "http:" &&
            ["localhost", "127.0.0.1", "[::1]"].includes(u.hostname)
          )
        )
          throw new Error("MCP erfordert HTTPS oder Loopback");
        if (u.username || u.password)
          throw new Error("Zugangsdaten gehören nicht in URLs");
        await client.connect(new StreamableHTTPClientTransport(u), {
          timeout: 20000,
          signal,
        });
      } else {
        if (!config.command || /\r|\n/.test(config.command))
          throw new Error("MCP-Programm fehlt");
        const transport = new StdioClientTransport({
          command: config.command,
          args: config.args || [],
          cwd: config.cwd,
          env: config.env,
          stderr: "pipe",
        });
        transport.stderr?.on("data", (data) => {
          stderr = (stderr + String(data)).slice(-4096);
        });
        await client.connect(transport, { timeout: 20000, signal });
      }
      this.clients.set(config.id, client);
      this.connectionKeys.set(config.id, this.connectionKey(config));
      this.errors.delete(config.id);
      return this.describe(config.id);
    } catch (error) {
      await client.close().catch(() => undefined);
      this.clients.delete(config.id);
      this.descriptions.delete(config.id);
      const message = redact(
        (error as Error).message + (stderr.trim() ? " · " + stderr.trim() : ""),
      );
      this.errors.set(config.id, message);
      throw new Error("MCP-Verbindung fehlgeschlagen: " + message);
    }
  }
  async describe(id: string, refresh = false) {
    const c = this.clients.get(id);
    if (!c) throw new Error("MCP ist getrennt");
    const cached = this.descriptions.get(id);
    if (cached && !refresh) return cached;
    const caps = c.getServerCapabilities();
    const description: McpDescription = {
      capabilities: caps,
      server: c.getServerVersion(),
      tools: caps?.tools
        ? await collectPages(async (cursor) => {
            const p = await c.listTools(cursor ? { cursor } : undefined, {
              timeout: 20000,
            });
            return { items: p.tools, nextCursor: p.nextCursor };
          })
        : [],
      resources: caps?.resources
        ? await collectPages(async (cursor) => {
            const p = await c.listResources(cursor ? { cursor } : undefined, {
              timeout: 20000,
            });
            return { items: p.resources, nextCursor: p.nextCursor };
          })
        : [],
      prompts: caps?.prompts
        ? await collectPages(async (cursor) => {
            const p = await c.listPrompts(cursor ? { cursor } : undefined, {
              timeout: 20000,
            });
            return { items: p.prompts, nextCursor: p.nextCursor };
          })
        : [],
      protocol: "SDK 1.32.2 negotiated",
    };
    this.descriptions.set(id, description);
    return description;
  }
  connected(configs: McpConfig[]) {
    return configs
      .filter((config) => this.clients.has(config.id))
      .map((config) => ({
        id: config.id,
        server: config.id,
        name: config.name,
        tools: (this.descriptions.get(config.id)?.tools || []).filter((tool) =>
          config.allowedTools.includes(tool.name),
        ),
      }));
  }
  status(configs: McpConfig[]) {
    return configs.map((config) => ({
      id: config.id,
      name: config.name,
      transport: config.transport,
      connected: this.clients.has(config.id),
      error: this.errors.get(config.id),
      tools: this.descriptions.get(config.id)?.tools || [],
    }));
  }
  async call(
    config: McpConfig,
    name: string,
    args: Record<string, unknown>,
    signal?: AbortSignal,
  ) {
    signal?.throwIfAborted();
    if (!config.allowedTools.includes(name))
      throw new Error("MCP-Tool ist nicht freigegeben");
    const c = this.clients.get(config.id);
    if (!c) throw new Error("MCP ist getrennt");
    return c.callTool({ name, arguments: args }, undefined, {
      signal,
      timeout: 180000,
      resetTimeoutOnProgress: true,
      maxTotalTimeout: 1200000,
    });
  }
  async resource(id: string, uri: string) {
    const c = this.clients.get(id);
    if (!c) throw new Error("MCP ist getrennt");
    return c.readResource({ uri });
  }
  async prompt(id: string, name: string, args: Record<string, string>) {
    const c = this.clients.get(id);
    if (!c) throw new Error("MCP ist getrennt");
    return c.getPrompt({ name, arguments: args });
  }
  async disconnect(id: string) {
    this.descriptions.delete(id);
    this.connectionKeys.delete(id);
    const c = this.clients.get(id);
    if (c) {
      this.clients.delete(id);
      await c.close();
    }
  }
  async close() {
    await Promise.allSettled(
      [...this.clients.keys()].map((id) => this.disconnect(id)),
    );
  }
}
type McpDescription = {
  capabilities: ReturnType<Client["getServerCapabilities"]>;
  server: ReturnType<Client["getServerVersion"]>;
  tools: Awaited<ReturnType<Client["listTools"]>>["tools"];
  resources: Awaited<ReturnType<Client["listResources"]>>["resources"];
  prompts: Awaited<ReturnType<Client["listPrompts"]>>["prompts"];
  protocol: string;
};
async function collectPages<T>(
  read: (cursor?: string) => Promise<{ items: T[]; nextCursor?: string }>,
) {
  const items: T[] = [];
  const seen = new Set<string>();
  let cursor: string | undefined;
  for (let page = 0; page < 20; page++) {
    const result = await read(cursor);
    items.push(...result.items);
    if (items.length > 2000)
      throw new Error("MCP-Katalog zu groß; Server muss gezielt aufteilen");
    if (!result.nextCursor) return items;
    if (seen.has(result.nextCursor))
      throw new Error("MCP-Server wiederholt denselben Katalog-Cursor");
    cursor = result.nextCursor;
    seen.add(cursor);
  }
  throw new Error("MCP-Katalog hat mehr als 20 Seiten");
}
