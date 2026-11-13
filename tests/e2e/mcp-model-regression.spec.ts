import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";

test("real model reads Roblox Workspace through the shared backend and desktop MCP", async () => {
  test.setTimeout(240000);
  const root = path.resolve(".local/mcp-model-readonly-project");
  await fs.mkdir(root, { recursive: true });
  const production = JSON.parse(await fs.readFile(path.join(process.env.APPDATA!, "ADIS KI Desktop/settings.json"), "utf8"));
  const installed = production.mcp.find((c: any) => /roblox/i.test(c.name));
  expect(installed?.command).toMatch(/StudioMCP\.exe$/i);
  const allowed = ["list_roblox_studios", "get_studio_state", "search_game_tree"];
  const app = await electron.launch({ args: ["."], env: { ...process.env, ADIS_DESKTOP_DATA: path.resolve(".local/mcp-model-readonly-data") } });
  let chatId = "";
  try {
    const page = await app.firstWindow();
    await page.waitForSelector(".titlebar");
    const boot = await page.evaluate(() => window.adis.invoke("bootstrap"));
    expect(boot.value.health.ollama).toBe(true);
    await app.evaluate(({ dialog }, folder) => { (dialog as any).showOpenDialog = async () => ({ canceled: false, filePaths: [folder] }); }, root);
    await page.evaluate(() => window.adis.invoke("project.open"));
    await page.evaluate(() => window.adis.invoke("access.set", { mode: "ask" }));
    const imported = await page.evaluate((json) => window.adis.invoke("mcp.import", { json }), JSON.stringify({ mcpServers: { "Roblox Studio": { command: installed.command, args: installed.args || [], allowedTools: allowed } } }));
    expect(imported.ok, JSON.stringify(imported)).toBe(true);
    const events: any[] = [];
    await page.exposeFunction("recordMcpEvent", (event: any) => events.push(event));
    await page.evaluate(() => window.adis.onEvent((event: any) => { void (window as any).recordMcpEvent(event); }));
    const chat = await page.evaluate(() => window.adis.invoke("chat.create", { title: "MCP · geprüfter Leseablauf" }));
    chatId = chat.value.id;
    const sent = await page.evaluate((id) => window.adis.invoke("chat.send", { chat: id, model: "qwen3.5:4b", reasoning: "ultra", content: "Prüfe über MCP, welche Objekte im Workspace von Roblox Studio liegen. Studio ist bereits geöffnet. Nichts verändern, keine Skripte ausführen. Berichte kurz, welche Objekte du tatsächlich gelesen hast." }), chatId);
    expect(sent.ok).toBe(true);
    const handled = new Set<string>();
    let approvals = 0;
    const deadline = Date.now() + 210000;
    while (Date.now() < deadline && !events.some((e) => e.type === "chatEnd" && e.chat === chatId)) {
      for (const approval of events.filter((e) => e.type === "approval" && !handled.has(e.id))) {
        handled.add(approval.id);
        const d = approval.details || {};
        const safeConnect = d.command === installed.command && /MCP-Server/.test(approval.title);
        const safeRead = allowed.includes(d.tool) && d.arguments && typeof d.arguments === "object";
        await page.evaluate(({ id, allow }) => window.adis.invoke("approval.resolve", { id, allow }), { id: approval.id, allow: Boolean(safeConnect || safeRead) });
        expect(safeConnect || safeRead, "Unexpected action refused: " + approval.title).toBe(true);
        approvals++;
      }
      await page.waitForTimeout(100);
    }
    expect(events.some((e) => e.type === "chatEnd" && e.chat === chatId)).toBe(true);
    const reply = await page.evaluate((id) => window.adis.invoke("chat.get", { id }), chatId);
    const answer = reply.value.messages.at(-1);
    expect(answer.status).toBe("completed");
    expect(answer.content).toContain("Baseplate");
    expect(answer.content).toContain("SpawnLocation");
    expect(events.filter((e) => e.type === "chat" && e.error)).toHaveLength(0);
    await fs.writeFile("reports/mcp-model-live-ui.json", JSON.stringify({ realElectron: true, sharedBackend: true, realOllama: true, realRobloxStudio: true, model: "qwen3.5:4b", readOnlyApprovals: approvals, approvalWhitelistEnforced: true, mutationsAllowed: false, status: answer.status, answer: answer.content, testedAt: new Date().toISOString() }, null, 2));
    await page.screenshot({ path: "reports/mcp-model-live-ui.png" });
  } finally {
    const page = await app.firstWindow();
    await page.evaluate(() => window.adis.invoke("agent.stop")).catch(() => undefined);
    if (chatId && !page.isClosed()) {
      const deletion = page.evaluate((id) => window.adis.invoke("chat.delete", { id }), chatId);
      const modal = page.locator(".approval.modal");
      await expect(modal).toContainText("Chat endgültig löschen");
      await expect(modal).toContainText(chatId);
      await modal.getByRole("button", { name: "Einmal ausführen" }).click();
      await deletion;
    }
    await app.close();
  }
});
