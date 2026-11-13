import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
import { randomUUID } from "node:crypto";

test("access consent, reasoning, image attachments and honest settings", async () => {
  const root = path.resolve(".local/e2e-ux-workspace");
  await fs.mkdir(root, { recursive: true });
  const image = path.join(root, "tiny-image.png");
  await fs.writeFile(
    image,
    Buffer.from(
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
      "base64",
    ),
  );
  const app = await electron.launch({
    args: ["."],
    env: {
      ...process.env,
      ADIS_DESKTOP_DATA: path.resolve(".local/e2e-ux-data"),
    },
    timeout: 40000,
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
    await page
      .getByRole("button", { name: "Projekt öffnen", exact: true })
      .first()
      .click();
    await page.evaluate(() =>
      window.adis.invoke("access.set", { mode: "ask" }),
    );
    await page.getByLabel("Status aktualisieren").click();
    const access = page.getByRole("button", {
      name: "Ausführung nach Freigabe",
      exact: false,
    });
    await access.click();
    await page
      .getByRole("menuitemradio", { name: "Vollzugriff", exact: false })
      .click();
    await expect(
      page.getByRole("dialog", { name: "Aktion freigeben" }),
    ).toBeVisible();
    await page
      .getByRole("button", { name: "Einmal ausführen", exact: true })
      .click();
    await expect(
      page.getByRole("button", { name: "Vollzugriff · Projekt", exact: false }),
    ).toBeVisible();
    const name = "access-proof-" + randomUUID() + ".txt";
    const write = await page.evaluate(
      async (name) =>
        window.adis.invoke("tool.run", {
          tool: "file.write",
          args: {
            path: name,
            content: "approved full access",
            expectedHash: null,
          },
        }),
      name,
    );
    expect(write.value.ok).toBe(true);
    expect(await fs.readFile(path.join(root, name), "utf8")).toBe(
      "approved full access",
    );
    await expect(
      page.getByRole("dialog", { name: "Aktion freigeben" }),
    ).toHaveCount(0);
    const other = path.resolve(".local/e2e-ux-other-" + randomUUID());
    await fs.mkdir(other, { recursive: true });
    await app.evaluate(({ dialog }, folder) => {
      (dialog as any).showOpenDialog = async () => ({
        canceled: false,
        filePaths: [folder],
      });
    }, other);
    await page
      .getByRole("button", { name: "Projekt öffnen", exact: true })
      .first()
      .click();
    await expect(access).toBeVisible();
    const otherState = await page.evaluate(() =>
      window.adis.invoke("bootstrap"),
    );
    expect(otherState.value.prefs.executionMode).toBe("ask");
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
    await expect(
      page.getByRole("button", { name: "Vollzugriff · Projekt", exact: false }),
    ).toBeVisible();
    await page
      .getByRole("button", { name: "Vollzugriff · Projekt", exact: false })
      .click();
    await page
      .getByRole("menuitemradio", { name: "Nach Freigabe", exact: false })
      .click();
    await expect(access).toBeVisible();
    const deniedName = "denied-" + randomUUID() + ".txt";
    const denied = page.evaluate(
      async (name) =>
        window.adis.invoke("tool.run", {
          tool: "file.write",
          args: {
            path: name,
            content: "must not be written",
            expectedHash: null,
          },
        }),
      deniedName,
    );
    await page.getByRole("button", { name: "Ablehnen", exact: true }).click();
    expect((await denied).value.ok).toBe(false);
    expect(
      await fs.stat(path.join(root, deniedName)).catch(() => null),
    ).toBeNull();
    await page.getByLabel("Reasoning-Stufe").selectOption("ultra");
    const bootstrap = await page.evaluate(() =>
      window.adis.invoke("bootstrap"),
    );
    expect(bootstrap.value.prefs.reasoning).toBe("ultra");
    await page.getByLabel("Reasoning-Stufe").selectOption("medium");
    await app.evaluate(({ dialog }, file) => {
      (dialog as any).showOpenDialog = async () => ({
        canceled: false,
        filePaths: [file],
      });
    }, image);
    await page.getByTitle("Bilder anhängen", { exact: true }).click();
    await expect(page.locator(".composer-attachments img")).toHaveAttribute(
      "alt",
      "tiny-image.png",
    );
    await page.getByLabel("tiny-image.png entfernen").click();
    await expect(page.locator(".composer-attachments")).toHaveCount(0);
    await page
      .getByRole("button", { name: "Einstellungen", exact: true })
      .click();
    await expect(
      page.getByText("Ohne festes Schrittlimit.", { exact: false }),
    ).toBeVisible();
    await expect(
      page.getByText("Maximale Agentenschritte", { exact: true }),
    ).toHaveCount(0);
    await expect(
      page.getByRole("switch", {
        name: "Modell für alle verbessern",
        exact: true,
      }),
    ).toBeVisible();
    await expect(
      page.getByText(
        "die Modellgewichte werden dadurch nicht automatisch verändert",
        { exact: false },
      ),
    ).toBeVisible();
    await page.screenshot({ path: "reports/new-settings.png" });
  } finally {
    await app.close();
  }
});
