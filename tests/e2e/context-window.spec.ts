import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";

test("real context usage opens, compacts at 90 percent and survives chat reload", async () => {
  test.setTimeout(240000);
  const root = path.resolve(".local/context-ui-project");
  await fs.mkdir(root, { recursive: true });
  const app = await electron.launch({ args: ["."], env: { ...process.env, ADIS_DESKTOP_DATA: path.resolve(".local/context-ui-data") } });
  let id = "";
  try {
    const page = await app.firstWindow();
    await page.waitForSelector(".titlebar");
    await app.evaluate(({ dialog }, folder) => { (dialog as any).showOpenDialog = async () => ({ canceled: false, filePaths: [folder] }); }, root);
    await page.getByRole("button", { name: "Projekt öffnen", exact: true }).first().click();
    await page.evaluate(() => window.adis.invoke("access.set", { mode: "ask" }));
    const events: any[] = [];
    await page.exposeFunction("recordContextTest", (e: any) => events.push(e));
    await page.evaluate(() => window.adis.onEvent((e: any) => { void (window as any).recordContextTest(e); }));
    await page.getByRole("button", { name: "Neue Aufgabe", exact: false }).first().click();
    await page.getByLabel("Modell", { exact: true }).selectOption("qwen3.5:4b");
    const padding = "Historische Testdaten: Datensatz Alpha 1472, Beta 8391, Gamma 5603. Diese Beispieldaten haben keinen Arbeitsauftrag. ".repeat(260).slice(0, 27500);
    const content = "Kontexttest. Keine Werkzeuge und keine Dateien erzeugen. Antworte ausschließlich KONTEXT_OK.\n" + padding + "\nEnde der Testdaten. Antworte jetzt ausschließlich KONTEXT_OK, ohne Werkzeuge.";
    let snapshot: any;
    for (let round = 0; round < 3; round++) {
      const from = events.length;
      await page.locator(".composer textarea").fill(content);
      await page.getByTitle("Aufgabe senden", { exact: true }).click();
      await expect.poll(() => events.slice(from).some(e => e.type === "chatEnd"), { timeout: 120000 }).toBe(true);
      const ended = events.slice(from).find(e => e.type === "chatEnd");
      if (!id) id = ended.chat;
      expect(ended.chat).toBe(id);
      expect(events.slice(from).filter(e => e.type === "approval")).toHaveLength(0);
      const loaded = await page.evaluate(id => window.adis.invoke("chat.get", { id }), id);
      snapshot = loaded.value;
      expect(snapshot.messages.at(-1).status).toBe("completed");
      expect(snapshot.messages.at(-1).content).toContain("KONTEXT_OK");
      if (snapshot.contextUsage?.compactions > 0) break;
    }
    expect(snapshot.contextUsage.compactions).toBeGreaterThan(0);
    expect(snapshot.messages.some((m: any) => m.role === "user" && m.content.length > 27000)).toBe(true);
    const usages = events.filter(e => e.contextUsage).map(e => e.contextUsage);
    expect(usages.some(u => u.phase === "compacting" && u.percent >= 90)).toBe(true);
    expect(usages.some(u => u.phase === "compacted" && u.percent < 90)).toBe(true);
    const meter = page.getByTestId("context-meter");
    await expect(meter).toBeVisible();
    await expect(meter).toHaveText(/^\d+%$/);
    await meter.click();
    const popover = page.getByRole("dialog", { name: "Kontextnutzung", exact: true });
    await expect(popover).toContainText("Bei 90%");
    await expect(page.locator(".context-history")).toContainText(`${snapshot.contextUsage.compactions}× komprimiert`);
    await expect(popover).toContainText("Tokens");
    await page.waitForTimeout(250);
    await page.screenshot({ path: "reports/context-desktop-live.png" });
    await fs.writeFile("reports/context-desktop-live.json", JSON.stringify({ realElectron: true, realOllama: true, realSharedBackend: true, compressedAtNinety: true, fullChatPreserved: true, contextUsage: snapshot.contextUsage, samples: usages, testedAt: new Date().toISOString() }, null, 2));
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Neue Aufgabe", exact: false }).first().click();
    await expect(meter).toHaveText("—");
  } finally {
    const page = await app.firstWindow();
    await page.evaluate(() => window.adis.invoke("agent.stop")).catch(() => undefined);
    if (id && !page.isClosed()) {
      const deletion = page.evaluate(id => window.adis.invoke("chat.delete", { id }), id);
      const modal = page.locator(".approval.modal");
      await expect(modal).toContainText(id);
      await modal.getByRole("button", { name: "Einmal ausführen" }).click();
      await deletion;
    }
    await app.close();
  }
});
