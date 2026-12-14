import { afterEach, describe, expect, it } from "vitest";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { installPluginPackage, scanPluginPackage } from "../src/main/plugin-import";

const temp: string[] = [];
async function fixture() {
  const root = await mkdtemp(path.join(os.tmpdir(), "adis-plugin-unit-"));
  temp.push(root);
  return root;
}
afterEach(async () => {
  await Promise.all(temp.splice(0).map(root => rm(root, {recursive:true, force:true})));
});

describe("plugin packages", () => {
  it("previews the separate servers in an MCP JSON without enabling them", async () => {
    const root = await fixture();
    const manifest = path.join(root, "tools.json");
    await writeFile(manifest, JSON.stringify({mcpServers:{Docs:{url:"https://example.invalid/mcp"}, Local:{command:"node",args:["server.js"]}}}));
    const preview = await scanPluginPackage(manifest, "file");
    expect(preview.issues).toEqual([]);
    expect(preview.candidates.map(({plugin}) => [plugin.name,plugin.enabled])).toEqual([["Docs",false],["Local",false]]);
  });

  it("finds Codex-style MCP manifests and preserves a bundled entry point in private storage", async () => {
    const root = await fixture();
    const source = path.join(root,"source");
    await mkdir(path.join(source,".codex-plugin"),{recursive:true});
    await writeFile(path.join(source,".codex-plugin","plugin.json"), JSON.stringify({name:"Testwerkzeug",version:"1.2.3",mcpServers:"./.mcp.json"}));
    await writeFile(path.join(source,".mcp.json"), JSON.stringify({mcpServers:{tools:{command:"node",args:["./server.mjs"],cwd:"."}}}));
    await writeFile(path.join(source,"server.mjs"), "// Fixture");
    const preview=await scanPluginPackage(source,"folder");
    expect(preview.candidates).toHaveLength(1);
    const id=preview.candidates[0].plugin.id;
    const destination=path.join(root,"installed");
    const [installed]=await installPluginPackage(preview,destination,[id]);
    expect(installed.mcp?.cwd).toBe(destination);
    expect(installed.mcp?.args).toEqual([path.join(destination,"server.mjs")]);
    expect(await readFile(installed.mcp?.args?.[0] ?? "","utf8")).toBe("// Fixture");
  });

  it("reports a missing or out-of-package referenced manifest", async () => {
    const root=await fixture();
    await mkdir(path.join(root,".codex-plugin"));
    await writeFile(path.join(root,".codex-plugin","plugin.json"), JSON.stringify({name:"Unsafe",mcpServers:"../outside.json"}));
    const preview=await scanPluginPackage(root,"folder");
    expect(preview.candidates).toEqual([]);
    expect(preview.issues.join(" ")).toMatch(/Unsicherer Eintrag/);
  });
});
