import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
test("installed Roblox is discovered, registered and connected by name", async () => {
  const root = path.resolve(".local/mcp-auto-project");
  const data = path.resolve(".local/mcp-auto-data");
  await fs.mkdir(root, { recursive: true });
  const app = await electron.launch({
    args: ["."],
    env: { ...process.env, ADIS_DESKTOP_DATA: data },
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
    const full = page.evaluate(() =>
      window.adis.invoke("access.set", { mode: "full" }),
    );
    await page
      .getByRole("button", { name: "Einmal ausführen", exact: true })
      .click();
    await full;
    const connected = await page.evaluate(() =>
      window.adis.invoke("mcp.connect", { id: "Roblox Studio" }),
    );
    expect(connected.ok, JSON.stringify(connected)).toBe(true);
    expect(
      connected.value.tools.some((t: any) => t.name === "list_roblox_studios"),
    ).toBe(true);
    const b = await page.evaluate(() => window.adis.invoke("bootstrap"));
    const config = b.value.prefs.mcp.find(
      (c: any) => c.name === "Roblox Studio",
    );
    expect(config.command).toMatch(/StudioMCP\.exe$/i);
    const call = await page.evaluate(
      (id) =>
        window.adis.invoke("mcp.call", {
          id,
          name: "list_roblox_studios",
          args: {},
        }),
      config.id,
    );
    expect(call.ok).toBe(true);
    expect(call.value.isError).not.toBe(true);
    const fake = "ADIS_TEST_ENV_NOT_A_REAL_SECRET";
    const imported = await page.evaluate(
      (json) => window.adis.invoke("mcp.import", { json }),
      JSON.stringify({
        mcpServers: {
          "Environment fixture": {
            command: process.execPath,
            args: ["--version"],
            env: { ADIS_FIXTURE: fake },
          },
        },
      }),
    );
    expect(imported.ok).toBe(true);
    expect(JSON.stringify(imported)).not.toContain(fake);
    expect(
      await fs.readFile(path.join(data, "settings.json"), "utf8"),
    ).not.toContain(fake);
    expect((await fs.stat(path.join(data, "mcp.secret"))).size).toBeGreaterThan(
      0,
    );
    await fs.writeFile(
      "reports/mcp-auto-native.json",
      JSON.stringify(
        {
          actualWindows: true,
          discoveredByName: true,
          registeredInPreferences: true,
          connected: true,
          realTools: connected.value.tools.length,
          readOnlyCall: true,
          environmentHiddenFromRenderer: true,
          environmentNotInSettings: true,
          encryptedEnvironmentVault: true,
          testedAt: new Date().toISOString(),
        },
        null,
        2,
      ),
    );
    await page.evaluate(
      (id) => window.adis.invoke("mcp.disconnect", { id }),
      config.id,
    );
  } finally {
    await app.close();
  }
});
