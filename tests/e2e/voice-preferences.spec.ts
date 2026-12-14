import { expect, test, _electron as electron } from "@playwright/test";
import path from "node:path";

test("saved Piper voice is available after reopening the desktop settings", async () => {
  const app = await electron.launch({
    args: [".", "--mute-audio"],
    env: { ...process.env, ADIS_DESKTOP_DATA: path.resolve(".local/voice-preferences-qa") },
  });
  try {
    const page = await app.firstWindow();
    await page.getByText("Einstellungen", { exact: true }).first().click();
    const toggle = page.getByRole("button", { name: "Stimme ändern", exact: true });
    const previous = await page.evaluate(() => window.adis.invoke("voice.preferences").then(r => r.value.preferences));
    try {
      await toggle.click();
      const selector = page.locator(".voice-preferences").getByRole("combobox").first();
      await expect(selector.locator("option")).toHaveCount(6, { timeout: 15000 });
      await selector.selectOption("female");
      await page.getByRole("button", { name: "Hörprobe", exact: true }).click();
      await expect(page.locator(".voice-preferences [role=status]")).toHaveCount(0, { timeout: 20000 });
      await selector.selectOption("custom");
      const pitch = page.getByRole("slider", { name: "Tonhöhe", exact: true });
      await pitch.press("End");
      await expect(pitch).toHaveValue("4");
      await page.locator(".voice-preferences").getByRole("button",{ name:"Speichern",exact:true }).click();
      await expect(page.getByText("Stimme gespeichert", { exact: true })).toBeVisible();
      await toggle.click();
      await toggle.click();
      await expect(selector).toHaveValue("custom");
      await expect(pitch).toHaveValue("4");
      await page.screenshot({ path:"reports/voice-preferences-0.6.3.png" });
    } finally {
      const restored = await page.evaluate(preferences => window.adis.invoke("voice.savePreferences", { preferences }), previous);
      expect(restored.ok).toBe(true);
    }
  } finally {
    await app.close();
  }
});
