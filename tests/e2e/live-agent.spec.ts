import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
test("real shared Ollama creates a local file and runs it after local approvals", async () => {
  test.setTimeout(600000);
  const root = path.resolve(".local/live-agent");
  await fs.mkdir(root, { recursive: true });
  await fs.rm(path.join(root, "agent-check.js"), { force: true });
  const app = await electron.launch({
    args: ["."],
    env: {
      ...process.env,
      ADIS_DESKTOP_DATA: path.resolve(".local/live-agent-data"),
    },
    timeout: 40000,
  });
  try {
    const page = await app.firstWindow();
    await page.waitForSelector(".welcome");
    const boot = await page.evaluate(() => window.adis.invoke("bootstrap"));
    expect(boot.value.health.ollama).toBe(true);
    await app.evaluate(({ dialog }, folder) => {
      (dialog as any).showOpenDialog = async () => ({
        canceled: false,
        filePaths: [folder],
      });
    }, root);
    await page.evaluate(() => window.adis.invoke("project.open"));
    const events: any[] = [];
    await page.exposeFunction("recordTestEvent", (e: any) => events.push(e));
    await page.evaluate(() =>
      window.adis.onEvent((e: any) => {
        if (e.type === "tool" || e.type === "chatEnd")
          void (window as any).recordTestEvent(e);
      }),
    );
    const chat = await page.evaluate(() =>
      window.adis.invoke("chat.create", {
        title: "Desktop · echter Agententest",
      }),
    );
    const sent = await page.evaluate(
      async ({ chat }) =>
        window.adis.invoke("chat.send", {
          chat,
          model: "qwen3.5:4b",
          content:
            "Erstelle in diesem freigegebenen Workspace mit desktop_tool die neue Datei agent-check.js mit genau diesem Inhalt: console.log(6 * 7); Danach fuehre sie mit desktop_tool shell.exec aus: shell=cmd, script=node agent-check.js. Nutze file.write mit expectedHash=null. Verwende echte Werkzeuge. Keine Rueckfragen. Antworte abschliessend mit dem wirklichen Ergebnis.",
        }),
      { chat: chat.value.id },
    );
    expect(sent.ok).toBe(true);
    const end = Date.now() + 560000;
    let approved = 0;
    while (Date.now() < end && !events.some((e) => e.type === "chatEnd")) {
      const button = page.getByRole("button", { name: "Einmal ausführen" });
      if (await button.count()) {
        await button.click();
        approved++;
      }
      await page.waitForTimeout(300);
    }
    expect(events.some((e) => e.type === "chatEnd")).toBe(true);
    const content = await fs.readFile(
      path.join(root, "agent-check.js"),
      "utf8",
    );
    expect(content).toContain("6 * 7");
    const shell = events.find(
      (e) =>
        e.tool === "shell.exec" && e.result?.result?.output?.includes("42"),
    );
    expect(shell?.result?.result.exitCode).toBe(0);
    expect(approved).toBeGreaterThanOrEqual(2);
    const reply = await page.evaluate(
      (id) => window.adis.invoke("chat.get", { id }),
      chat.value.id,
    );
    await fs.writeFile(
      "reports/live-agent.json",
      JSON.stringify(
        {
          realOllama: true,
          model: "qwen3.5:4b",
          localFile: content,
          approvals: approved,
          tools: events.filter((e) => e.type === "tool"),
          reply: reply.value.messages.at(-1),
        },
        null,
        2,
      ),
    );
    await page.screenshot({ path: "reports/live-agent.png" });
  } finally {
    await app.close();
  }
});
