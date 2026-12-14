import { it, expect, vi } from "vitest";
import { Extensions } from "../src/main/extensions";
import { createServer } from "node:http";
import { randomUUID } from "node:crypto";
import path from "node:path";
import { StreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/streamableHttp.js";
it("negotiates real stdio, tool permissions, resources and prompts", async () => {
  const ext = new Extensions();
  const c = {
    id: "test",
    name: "Fixture",
    transport: "stdio" as const,
    command: process.execPath,
    args: [path.resolve("tests/mcp-server.mjs"), "--stdio"],
    allowedTools: ["echo"],
  };
  try {
    const description = await ext.connect(c);
    expect(description.tools[0].name).toBe("echo");
    const listing = vi.spyOn(ext.clients.get(c.id)!, "listTools");
    expect(await ext.describe(c.id)).toBe(description);
    expect(await ext.describe(c.id)).toBe(description);
    expect(listing).not.toHaveBeenCalled();
    expect(ext.matches(c)).toBe(true);
    expect(ext.matches({ ...c, args: ["different-server"] })).toBe(false);
    await ext.describe(c.id, true);
    expect(listing).toHaveBeenCalledTimes(1);
    expect(description.resources[0].uri).toBe("adis-test://readme");
    const stopped = new AbortController();
    stopped.abort();
    await expect(
      ext.call(c, "echo", { text: "must not run" }, stopped.signal),
    ).rejects.toThrow();
    const result: any = await ext.call(c, "echo", { text: "MCP_STDIO_OK" });
    expect(result.content[0].text).toBe("MCP_STDIO_OK");
    await expect(
      ext.call({ ...c, allowedTools: [] }, "echo", {}),
    ).rejects.toThrow("nicht freigegeben");
    expect(
      ((await ext.resource(c.id, "adis-test://readme")).contents[0] as any)
        .text,
    ).toBe("MCP resource verified");
    expect((await ext.prompt(c.id, "review", {})).messages[0].role).toBe(
      "user",
    );
  } finally {
    await ext.close();
  }
});
it("connects using real Streamable HTTP transport", async () => {
  const { fixture } = await import("./mcp-server.mjs");
  const transport = new StreamableHTTPServerTransport({
    sessionIdGenerator: () => randomUUID(),
  });
  const sdk = fixture();
  await sdk.connect(transport);
  const server = createServer((req, res) => {
    if (req.headers.origin && req.headers.origin !== "http://127.0.0.1") {
      res.writeHead(403).end();
      return;
    }
    void transport.handleRequest(req, res);
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = (server.address() as any).port;
  const ext = new Extensions();
  const c = {
    id: "http",
    name: "HTTP Fixture",
    transport: "http" as const,
    url: `http://127.0.0.1:${port}/mcp`,
    allowedTools: ["echo"],
  };
  try {
    expect((await ext.connect(c)).tools).toHaveLength(1);
    const result: any = await ext.call(c, "echo", { text: "MCP_HTTP_OK" });
    expect(result.content[0].text).toBe("MCP_HTTP_OK");
  } finally {
    await ext.close();
    await transport.close();
    await sdk.close();
    await new Promise<void>((resolve) => server.close(() => resolve()));
  }
});
