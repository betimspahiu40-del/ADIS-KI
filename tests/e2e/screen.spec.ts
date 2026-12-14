import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
test("whole-monitor capture, native input and blue sharing overlay", async () => {
  const root = path.resolve(".local/screen-fixture-project");
  await fs.mkdir(root, { recursive: true });
  const app = await electron.launch({
    args: ["."],
    env: {
      ...process.env,
      ADIS_DESKTOP_DATA: path.resolve(".local/screen-fixture-data"),
    },
  });
  try {
    const page = await app.firstWindow();
    await page.waitForSelector(".titlebar");
    await app.evaluate(({ dialog }, folder) => {
      (dialog as any).showOpenDialog = async () => ({
        canceled: false,
        filePaths: [folder],
      });
    }, root);
    await page.evaluate(() => window.adis.invoke("project.open"));
    await page.evaluate(() =>
      window.adis.invoke("access.set", { mode: "ask" }),
    );
    const enable = page.evaluate(() =>
      window.adis.invoke("plugin.toggle", {
        id: "adis.computer-use",
        enabled: true,
      }),
    );
    await page
      .getByRole("button", { name: "Einmal ausführen", exact: true })
      .click();
    expect((await enable).ok).toBe(true);
    const full = page.evaluate(() =>
      window.adis.invoke("access.set", { mode: "full" }),
    );
    await page
      .getByRole("button", { name: "Einmal ausführen", exact: true })
      .click();
    expect((await full).value.executionMode).toBe("full");
    const position = await app.evaluate(
      async ({ BrowserWindow, screen, app }) => {
        app.setAccessibilitySupportEnabled(true);
        const d = screen.getPrimaryDisplay();
        const f = new BrowserWindow({
          title: "ADIS Monitor Fixture",
          frame: false,
          width: 640,
          height: 360,
          x: d.workArea.x + 100,
          y: d.workArea.y + 100,
          alwaysOnTop: true,
          show: true,
          webPreferences: {
            sandbox: true,
            contextIsolation: true,
            nodeIntegration: false,
          },
        });
        await f.loadURL(
          "data:text/html," +
            encodeURIComponent(
              '<title>ADIS Monitor Fixture</title><h1>Monitor Fixture</h1><label>Input<input id="input" autofocus></label><button id="b" style="display:block;margin:35px;width:180px;height:60px" onclick="this.textContent=&quot;MONITOR CLICK OK&quot;">Monitor click</button>',
            ),
        );
        const r = await f.webContents.executeJavaScript(
          '(()=>{const r=document.querySelector("button").getBoundingClientRect();return {x:r.x+r.width/2,y:r.y+r.height/2}})()',
        );
        const bounds = f.getBounds();
        const field = await f.webContents.executeJavaScript(
          '(()=>{const r=document.querySelector("input").getBoundingClientRect();return {x:r.x+r.width/2,y:r.y+r.height/2}})()',
        );
        const input = screen.dipToScreenPoint({
          x: bounds.x + field.x,
          y: bounds.y + field.y,
        });
        const point = screen.dipToScreenPoint({
          x: bounds.x + r.x,
          y: bounds.y + r.y,
        });
        return {
          display: String(d.id),
          monitor: screen.dipToScreenRect(null, d.bounds),
          input,
          hwnd: f.getNativeWindowHandle().readUInt32LE(),
          point,
        };
      },
    );
    const sources = await page.evaluate(() =>
      window.adis.invoke("computer.sources"),
    );
    const source = sources.value.find(
      (s: any) =>
        s.id.startsWith("screen:") && s.displayId === position.display,
    );
    expect(source).toBeTruthy();
    const start = page.evaluate(
      (source) => window.adis.invoke("computer.start", { source }),
      source.id,
    );
    await page
      .getByRole("button", { name: "Einmal ausführen", exact: true })
      .click();
    expect((await start).ok).toBe(true);
    await page.waitForTimeout(4500);
    const overlay = await app.evaluate(async ({ BrowserWindow }) => {
      const w = BrowserWindow.getAllWindows().find(
        (w) => w.getTitle() === "ADIS Bildschirmfreigabe",
      );
      return w
        ? {
            visible: w.isVisible(),
            focusable: w.isFocusable(),
            ...(await w.webContents.executeJavaScript(
              '({edge:Number(getComputedStyle(document.querySelector(".edge")).opacity),dot:Number(getComputedStyle(document.querySelector(".dot")).opacity)})',
            )),
          }
        : null;
    });
    expect(overlay?.visible).toBe(true);
    expect(overlay?.focusable).toBe(false);
    expect(overlay?.edge).toBeGreaterThan(0.3);
    expect(overlay?.dot).toBeLessThan(0.1);
    await app.evaluate(({ BrowserWindow }) =>
      BrowserWindow.getAllWindows()
        .find((w) => w.getTitle() === "ADIS Monitor Fixture")!
        .focus(),
    );
    const capture = await page.evaluate(() =>
      window.adis.invoke("computer.capture"),
    );
    expect(capture.ok).toBe(true);
    // The consent dialog has just had focus. Target the field on the actual
    // captured monitor before typing, rather than relying on HTML autofocus.
    const field = await page.evaluate(
      (point) => window.adis.invoke("tool.run", { tool: "mouse.click", args: point }),
      {
        x: Math.round((position.input.x-position.monitor.x)/position.monitor.width*capture.value.width),
        y: Math.round((position.input.y-position.monitor.y)/position.monitor.height*capture.value.height),
      },
    );
    expect(field.value.ok, JSON.stringify(field)).toBe(true);
    const focus = await page.evaluate(() => window.adis.invoke("tool.run", { tool: "ui.inspect", args: {} }));
    expect(focus.value.result.nodes.some((n: any) => n.name === "ADIS Monitor Fixture")).toBe(true);
    await page.evaluate(() => window.adis.invoke("computer.capture"));
    const text = await page.evaluate(() =>
      window.adis.invoke("tool.run", {
        tool: "keyboard.type",
        args: { text: "MONITOR TYPING OK" },
      }),
    );
    expect(text.value.ok).toBe(true);
    const value = () =>
      app.evaluate(async ({ BrowserWindow }) =>
        BrowserWindow.getAllWindows()
          .find((w) => w.getTitle() === "ADIS Monitor Fixture")!
          .webContents.executeJavaScript(
            'document.querySelector("input").value',
          ),
      );
    await expect.poll(value).toBe("MONITOR TYPING OK");
    const nodes = await page.evaluate(() =>
      window.adis.invoke("tool.run", { tool: "ui.inspect", args: {} }),
    );
    expect(nodes.value.ok).toBe(true);
    expect(nodes.value.result.nodes.some((n: any) => n.bounds?.width > 0)).toBe(
      true,
    );
    await page.evaluate(() => window.adis.invoke("computer.capture"));
    const click = await page.evaluate(
      (point) =>
        window.adis.invoke("tool.run", { tool: "mouse.click", args: point }),
      {
        x: Math.round(
          ((position.point.x - position.monitor.x) / position.monitor.width) *
            capture.value.width,
        ),
        y: Math.round(
          ((position.point.y - position.monitor.y) / position.monitor.height) *
            capture.value.height,
        ),
      },
    );
    expect(click.value.ok, JSON.stringify(click)).toBe(true);
    const button = await app.evaluate(async ({ BrowserWindow }) =>
      BrowserWindow.getAllWindows()
        .find((w) => w.getTitle() === "ADIS Monitor Fixture")!
        .webContents.executeJavaScript(
          'document.querySelector("button").textContent',
        ),
    );
    expect(button).toBe("MONITOR CLICK OK");
    await page.evaluate(() => window.adis.invoke("computer.stop"));
    expect(
      await app.evaluate(({ BrowserWindow }) =>
        BrowserWindow.getAllWindows().some(
          (w) => w.getTitle() === "ADIS Bildschirmfreigabe",
        ),
      ),
    ).toBe(false);
    const stopped = await page.evaluate(() =>
      window.adis.invoke("tool.run", {
        tool: "keyboard.type",
        args: { text: "NOT SENT" },
      }),
    );
    expect(stopped.ok).toBe(false);
    await fs.writeFile(
      "reports/monitor-native.json",
      JSON.stringify(
        {
          actualWindows: true,
          monitorCapture: true,
          nativeTyping: true,
          nativeClick: true,
          uiBounds: true,
          overlayAfter4Seconds: overlay,
          stopRemovedOverlay: true,
          stopRejectedInput: true,
          testedAt: new Date().toISOString(),
        },
        null,
        2,
      ),
    );
  } finally {
    await app.close();
  }
});
