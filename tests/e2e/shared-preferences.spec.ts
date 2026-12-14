import { expect, test, _electron as electron, type ElectronApplication } from "@playwright/test";
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import fs from "node:fs/promises";
import path from "node:path";

test("shared context and prompt survive restart and an edit from another client", async () => {
  const jar = process.env.ADIS_QA_BACKEND_JAR;
  test.skip(!jar, "Provide the isolated test backend with ADIS_QA_BACKEND_JAR");
  await fs.mkdir(".local", { recursive: true });
  const root = await fs.mkdtemp(path.resolve(".local/shared-settings-"));
  const token = randomBytes(32).toString("base64url");
  const config = path.join(root, "qa.json");
  await fs.writeFile(path.join(root, "access.token"), token);
  await fs.writeFile(config, JSON.stringify({ bind: "127.0.0.1", port: 0, sandboxEnabled: false }));
  const server = spawn("java", ["-jar", jar!], {
    windowsHide: true, env: { ...process.env, ADIS_DATA: root, ADIS_CONFIG: config },
  });
  let url = "";
  let app: ElectronApplication | undefined;
  server.stdout.on("data", (chunk: Buffer) => {
    const port = chunk.toString().match(/127\.0\.0\.1:(\d+)/)?.[1];
    if (port) url = "http://127.0.0.1:" + port;
  });
  const settings = async (patch?: Record<string, unknown>) => {
    const response = await fetch(url + "/api/v1/settings", {
      method: patch ? "PUT" : "GET",
      headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
      body: patch && JSON.stringify(patch),
    });
    expect(response.ok).toBe(true);
    return response.json() as Promise<Record<string, unknown>>;
  };
  const open = async (pair: boolean) => {
    const executablePath = process.env.ADIS_QA_DESKTOP_EXE;
    app = await electron.launch({
      executablePath, args: executablePath ? ["--disable-gpu"] : ["."],
      env: { ...process.env, ADIS_DESKTOP_DATA: path.join(root, "client") },
    });
    const page = await app.firstWindow();
    await page.waitForSelector(".titlebar");
    if (pair) {
      const connected = await page.evaluate((params) => window.adis.invoke("backend.connect", params), { url, token, pin: "" });
      expect(connected.ok).toBe(true);
    }
    await page.getByRole("button", { name: "Einstellungen", exact: true }).click();
    return page;
  };
  try {
    await expect.poll(() => url, { timeout: 15000 }).toMatch(/^http:\/\/127\.0\.0\.1:\d+$/);
    await settings({ num_ctx: 8192, systemPrompt: "Ursprünglicher Prompt", temperature: 0.45 });
    const page = await open(true);
    const field = page.getByLabel("Kontextfenster", { exact: true });
    const prompt = page.getByLabel("Allgemeiner Systemprompt", { exact: true });
    const save = page.getByRole("button", { name: "Antwortverhalten speichern" });
    await expect(field).toHaveValue("8192");
    await expect(prompt).toHaveValue("Ursprünglicher Prompt");
    await settings({ systemPrompt: "Änderung vom Handy" });
    await field.selectOption("16384");
    await save.click();
    await expect(prompt).toHaveValue("Änderung vom Handy");
    await prompt.fill("Antworte kurz auf Deutsch.");
    await save.click();
    await expect(page.getByText("Gespeichert. Gilt ab der nächsten Anfrage.")).toBeVisible();
    expect(await settings()).toMatchObject({ num_ctx: 16384, systemPrompt: "Antworte kurz auf Deutsch.", temperature: 0.45 });
    const invalid = await page.evaluate(() => window.adis.invoke("chat.preferences.save", { improveModels: true }));
    expect(invalid.ok).toBe(false);
    await app!.close();
    app = undefined;
    const reopened = await open(false);
    const secretBefore = await fs.readFile(path.join(root,"client","backend.secret"));
    const rejected = await reopened.evaluate(async () => [
      await window.adis.invoke("backend.connect", { url:"http://127.0.0.1:1", token:"a".repeat(40), pin:"" }),
      await window.adis.invoke("backend.import"),
    ]);
    for (const result of rejected) {
      expect(result.ok).toBe(false);
      expect(result.error).toContain("geschützt");
    }
    expect(await fs.readFile(path.join(root,"client","backend.secret"))).toEqual(secretBefore);
    await expect(reopened.locator(".connection-status")).toContainText("ADIS KI");
    await expect(reopened.locator("input[type=password]")).toHaveCount(0);
    await expect(reopened.getByLabel("Kontextfenster", { exact: true })).toHaveValue("16384");
    await expect(reopened.getByLabel("Allgemeiner Systemprompt", { exact: true })).toHaveValue("Antworte kurz auf Deutsch.");
    await reopened.locator(".chat-preferences").screenshot({ path: path.join(root, "verified-preferences.png") });
    await fs.writeFile(path.join(root, "verified.json"), JSON.stringify({
      context: 16384, preferencePersisted: true, partialUpdate: true, temperatureUnchanged: true, restart: true,
    }));
    console.log("QA", root);
  } finally {
    await app?.close();
    server.kill();
  }
});
