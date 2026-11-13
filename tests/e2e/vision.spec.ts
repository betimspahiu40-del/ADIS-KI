import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
test("real image attachment reaches the shared vision model", async () => {
  test.setTimeout(360000);
  const root = path.resolve(".local/vision-project");
  await fs.mkdir(root, { recursive: true });
  const image = path.resolve("tests/fixtures/vision-blue.png");
  const app = await electron.launch({
    args: ["."],
    env: {
      ...process.env,
      ADIS_DESKTOP_DATA: path.resolve(".local/vision-data"),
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
    await app.evaluate(({ dialog }, image) => {
      (dialog as any).showOpenDialog = async () => ({
        canceled: false,
        filePaths: [image],
      });
    }, image);
    const selected = await page.evaluate(() =>
      window.adis.invoke("attachments.pick"),
    );
    expect(selected.value).toHaveLength(1);
    const events: any[] = [];
    await page.exposeFunction("recordVisionEvent", (e: any) => events.push(e));
    await page.evaluate(() =>
      window.adis.onEvent((e) => void (window as any).recordVisionEvent(e)),
    );
    const chat = await page.evaluate(() =>
      window.adis.invoke("chat.create", { title: "Vision-Abnahme" }),
    );
    const started = await page.evaluate(
      (a) => window.adis.invoke("chat.send", a),
      {
        chat: chat.value.id,
        content:
          "Beschreibe nur das beigefügte Bild: Welche Zahl und welche dominante Farbe erkennst du? Keine Werkzeuge aufrufen. Antworte kurz auf Deutsch.",
        model: "qwen3.5:4b",
        reasoning: "medium",
        attachments: [selected.value[0].id],
      },
    );
    expect(started.ok, JSON.stringify(started)).toBe(true);
    await expect
      .poll(() => events.some((e) => e.type === "chatEnd"), {
        timeout: 330000,
        intervals: [1000],
      })
      .toBe(true);
    expect(events.filter((e) => e.error)).toHaveLength(0);
    const result = await page.evaluate(
      (id) => window.adis.invoke("chat.get", { id }),
      chat.value.id,
    );
    expect(
      result.value.messages.find((m: any) => m.role === "user").attachments[0]
        .preview,
    ).toMatch(/^data:image\/jpeg;base64,/);
    const reply = result.value.messages.at(-1).content;
    expect(reply).toMatch(/42/);
    expect(reply).toMatch(/blau|blue/i);
    await fs.writeFile(
      "reports/vision-native.json",
      JSON.stringify(
        {
          actualOllama: true,
          model: "qwen3.5:4b",
          imagePicker: true,
          attachmentUploaded: true,
          expectedNumberRecognized: true,
          expectedColorRecognized: true,
          reply,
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
