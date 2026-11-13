import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
const root = path.resolve(".local/e2e-workspace");
test("native screenshot, UI Automation, SendInput and session stop", async () => {
  const app = await electron.launch({
    args: ["."],
    env: {
      ...process.env,
      ADIS_DESKTOP_DATA: path.resolve(".local/e2e-control"),
    },
    timeout: 40000,
  });
  try {
    const page = await app.firstWindow();
    await page.waitForSelector(".welcome");
    await app.evaluate(({ dialog }, folder) => {
      (dialog as any).showOpenDialog = async () => ({
        canceled: false,
        filePaths: [folder],
      });
    }, root);
    await page.evaluate(() => window.adis.invoke("project.open"));
    const enable = page.evaluate(() =>
      window.adis.invoke("plugin.toggle", {
        id: "adis.computer-use",
        enabled: true,
      }),
    );
    await page.getByRole("button", { name: "Einmal ausführen" }).click();
    expect((await enable).ok).toBe(true);
    await app.evaluate(async ({ BrowserWindow, app }) => {
      app.setAccessibilitySupportEnabled(true);
      const fixture = new BrowserWindow({
        title: "ADIS Control Fixture",
        frame: false,
        width: 700,
        height: 420,
        show: true,
        webPreferences: {
          nodeIntegration: false,
          contextIsolation: true,
          sandbox: true,
        },
      });
      await fixture.loadURL(
        "data:text/html," +
          encodeURIComponent(
            '<title>ADIS Control Fixture</title><h1>ADIS Control Fixture</h1><label>Testfeld<input id="test" autofocus></label><button id="click" onclick="this.textContent=&quot;CLICK VERIFIED&quot;" style="display:block;margin:40px;width:160px;height:60px">Click test</button>',
          ),
      );
    });
    const sources = await page.evaluate(() =>
      window.adis.invoke("computer.sources"),
    );
    const source = sources.value.find(
      (s: any) => s.name === "ADIS Control Fixture",
    );
    expect(source).toBeTruthy();
    const start = page.evaluate(
      (source) => window.adis.invoke("computer.start", { source }),
      source.id,
    );
    await page.getByRole("button", { name: "Einmal ausführen" }).click();
    expect((await start).ok).toBe(true);
    const capture = await page.evaluate(() =>
      window.adis.invoke("computer.capture"),
    );
    expect(capture.value.jpeg.length).toBeGreaterThan(1000);
    const nodes = await page.evaluate(() =>
      window.adis.invoke("tool.run", { tool: "ui.inspect", args: {} }),
    );
    expect(nodes.value.ok).toBe(true);
    expect(nodes.value.result.nodes.length).toBeGreaterThan(0);
    const typing = page.evaluate(() =>
      window.adis.invoke("tool.run", {
        tool: "keyboard.type",
        args: { text: "ADIS Native Eingabe" },
      }),
    );
    await page.getByRole("button", { name: "Einmal ausführen" }).click();
    expect((await typing).value.ok).toBe(true);
    const readValue = () =>
      app.evaluate(async ({ BrowserWindow }) => {
        const fixture = BrowserWindow.getAllWindows().find(
          (w) => w.getTitle() === "ADIS Control Fixture",
        );
        return fixture!.webContents.executeJavaScript(
          'document.querySelector("input").value',
        );
      });
    await expect.poll(readValue).toBe("ADIS Native Eingabe");
    const point = await app.evaluate(async ({ BrowserWindow }) => {
      const f = BrowserWindow.getAllWindows().find(
        (w) => w.getTitle() === "ADIS Control Fixture",
      );
      return f!.webContents.executeJavaScript(
        '(()=>{const r=document.querySelector("button").getBoundingClientRect();return {x:r.x+r.width/2,y:r.y+r.height/2,width:innerWidth,height:innerHeight}})()',
      );
    });
    await page.evaluate(() => window.adis.invoke("computer.capture"));
    const clicking = page.evaluate(
      (args) => window.adis.invoke("tool.run", { tool: "mouse.click", args }),
      {
        x: (point.x * capture.value.width) / point.width,
        y: (point.y * capture.value.height) / point.height,
      },
    );
    await page.getByRole("button", { name: "Einmal ausführen" }).click();
    expect((await clicking).value.ok).toBe(true);
    expect(
      await app.evaluate(async ({ BrowserWindow }) =>
        BrowserWindow.getAllWindows()
          .find((w) => w.getTitle() === "ADIS Control Fixture")!
          .webContents.executeJavaScript(
            'document.querySelector("button").textContent',
          ),
      ),
    ).toBe("CLICK VERIFIED");

    await page.evaluate(() => window.adis.invoke("computer.stop"));
    const stopped = await page.evaluate(() =>
      window.adis.invoke("tool.run", {
        tool: "keyboard.type",
        args: { text: "blocked" },
      }),
    );
    expect(stopped.ok).toBe(false);
    await fs.writeFile(
      "reports/computer-native.json",
      JSON.stringify(
        {
          screenshotBytes: capture.value.jpeg.length,
          uiNodes: nodes.value.result.nodes.length,
          sendInputVerified: true,
          mouseClickVerified: true,
          stopVerified: true,
        },
        null,
        2,
      ),
    );
  } finally {
    await app.close();
  }
});
test("real Windows shell, permissions, editor, Git and safe renderer", async () => {
  await fs.mkdir(root, { recursive: true });
  await fs.writeFile(
    path.join(root, "hello.ts"),
    'export const hello = "ADIS";\n',
  );
  await fs.rm(path.join(root, "manual-created.ts"), { force: true });
  const app = await electron.launch({
    args: ["."],
    env: { ...process.env, ADIS_DESKTOP_DATA: path.resolve(".local/e2e-data") },
    timeout: 40000,
  });
  try {
    const page = await app.firstWindow();
    await page.waitForSelector(".welcome");
    expect(await page.evaluate(() => typeof (window as any).require)).toBe(
      "undefined",
    );
    expect(await page.evaluate(() => window.adis.runtime)).toEqual({
      contextIsolated: true,
      sandboxed: true,
    });
    await app.evaluate(({ dialog }, folder) => {
      (dialog as any).showOpenDialog = async () => ({
        canceled: false,
        filePaths: [folder],
      });
    }, root);
    await page
      .getByRole("button", { name: "Projekt öffnen", exact: true })
      .first()
      .click();
    await page.getByText("hello.ts", { exact: true }).waitFor();
    await page.getByText("hello.ts", { exact: true }).click();
    await expect(page.getByLabel("Code-Editor")).toContainText("export const");
    await page
      .getByLabel("Code-Editor")
      .fill('export const hello = "Desktop";\n');
    await page.getByTitle("Datei speichern").click();
    await expect
      .poll(() => fs.readFile(path.join(root, "hello.ts"), "utf8"))
      .toContain("Desktop");
    await page.getByTitle("Neue Datei", { exact: true }).click();
    await page.getByLabel("Eingabe", { exact: true }).fill("manual-created.ts");
    await page.getByRole("button", { name: "Übernehmen", exact: true }).click();
    await page.getByLabel("Code-Editor").fill("export const manual = true;\n");
    await page.getByTitle("Datei speichern", { exact: true }).click();
    await expect
      .poll(() => fs.readFile(path.join(root, "manual-created.ts"), "utf8"))
      .toContain("manual = true");
    const escape = await page.evaluate(async () =>
      window.adis.invoke("tool.run", {
        tool: "file.read",
        args: { path: "../settings.json" },
      }),
    );
    expect(escape.value.ok).toBe(false);
    const init = page.evaluate(async () =>
      window.adis.invoke("tool.run", { tool: "git.init", args: {} }),
    );
    await page.getByRole("dialog", { name: "Aktion freigeben" }).waitFor();
    await page.getByRole("button", { name: "Einmal ausführen" }).click();
    expect((await init).value.result.exitCode).toBe(0);
    const execution = page.evaluate(async () =>
      window.adis.invoke("tool.run", {
        tool: "shell.exec",
        args: {
          shell: "cmd",
          script: "echo ADIS_NATIVE_CMD",
          timeoutSeconds: 10,
        },
      }),
    );
    await page.getByRole("button", { name: "Einmal ausführen" }).click();
    const result = await execution;
    expect(result.value.result.exitCode).toBe(0);
    expect(result.value.result.output).toContain("ADIS_NATIVE_CMD");
    await fs.rm(path.join(root, "ui-terminal-result.txt"), { force: true });
    const uiEvents: any[] = [];
    await page.exposeFunction("recordTerminalEvent", (e: any) =>
      uiEvents.push(e),
    );
    await page.evaluate(() =>
      window.adis.onEvent((e: any) => {
        if (e.type === "runner" && e.event?.startsWith("terminal."))
          void (window as any).recordTerminalEvent(e);
      }),
    );
    await page.getByTitle("Terminal", { exact: true }).click();
    await page.locator(".xterm").waitFor();
    const uiTerminal = await page
      .locator(".terminal-tabs>div.active")
      .getAttribute("data-terminal-id");
    expect(uiTerminal).toBeTruthy();
    await page.evaluate(
      async (id) =>
        window.adis.invoke("terminal.input", {
          id,
          data: '[IO.File]::WriteAllText("ui-terminal-result.txt","ADIS_UI_TERMINAL_OK")\r',
        }),
      uiTerminal,
    );
    await page.waitForTimeout(1500);
    await fs.writeFile(
      "reports/terminal-ui.json",
      JSON.stringify(
        {
          uiTerminal,
          events: uiEvents,
          dom: await page.locator(".terminal-bodies").innerHTML(),
        },
        null,
        2,
      ),
    );
    await expect
      .poll(() =>
        uiEvents
          .filter((e) => e.terminal === uiTerminal)
          .map((e) => e.text || "")
          .join(""),
      )
      .toContain("ADIS_UI_TERMINAL_OK");
    await expect
      .poll(
        () =>
          fs
            .readFile(path.join(root, "ui-terminal-result.txt"), "utf8")
            .catch(() => null),
        { timeout: 15000 },
      )
      .toBe("ADIS_UI_TERMINAL_OK");
    await page.getByTitle("Terminal", { exact: true }).click();
    await page.getByTitle("Terminal", { exact: true }).click();
    await expect(page.locator(".xterm")).toBeVisible();
    const terminal = await page.evaluate(async () =>
      window.adis.invoke("terminal.open", { shell: "powershell" }),
    );
    expect(terminal.value.result.conpty).toBe(true);
    await page.evaluate(
      async (id) =>
        window.adis.invoke("terminal.input", {
          id,
          data: "Write-Output ADIS_CONPTY_REAL\r",
        }),
      terminal.value.result.id,
    );
    await page.evaluate(
      async (id) =>
        window.adis.invoke("terminal.resize", { id, rows: 30, cols: 110 }),
      terminal.value.result.id,
    );
    await page.screenshot({ path: "reports/desktop-dark.png" });
    await page
      .getByRole("button", { name: "Einstellungen", exact: true })
      .click();
    await page.locator(".segmented button").nth(1).click();
    await expect(page.locator("html")).toHaveAttribute("data-theme", "light");
    await page.screenshot({ path: "reports/desktop-light.png" });
    await page.evaluate(async () =>
      window.adis.invoke("preferences.save", { theme: "dark" }),
    );
    await page.evaluate(
      async (id) => window.adis.invoke("terminal.close", { id }),
      terminal.value.result.id,
    );
  } finally {
    await app.close();
  }
});
