import { describe, expect, it } from "vitest";
import { chatCommand } from "../src/shared/chatCommands";
describe("one-request commands", () => {
  it("retains raw generation commands including case and multiline prompts", () => { const text = "/BILD Ein Haus\nbei Nacht"; expect(chatCommand(text).text).toBe(text); expect(chatCommand(text).notice).toContain("Stable Diffusion 1.5"); expect(chatCommand("/video Wind").notice).toContain("Zeroscope 576w"); });
  it("does not submit empty generation commands", () => { expect(chatCommand("/Bild").text).toBe(""); expect(chatCommand("/VIDEO ").text).toBe(""); });
  it("arms speed without sending an empty task", () => expect(chatCommand("/fast")).toMatchObject({ text: "", mode: "fast", notice: expect.stringContaining("angewendet") }));
  it("strips project speed prefix and preserves multiline task", () => expect(chatCommand("/fastdai build\nfiles")).toMatchObject({ text: "build\nfiles", mode: "fastdai" }));
  it("applies trailing project speed to the real task", () => expect(chatCommand("Erstelle eine moderne App /fastdai")).toMatchObject({ text: "Erstelle eine moderne App", mode: "fastdai", notice: expect.stringContaining("angewendet") }));
  it("preserves literal code and fenced commands", () => { expect(chatCommand("echo /fastdai").text).toBe("echo /fastdai"); expect(chatCommand("```text\n/fastdai").text).toBe("```text\n/fastdai"); });
  it("accepts case and whitespace consistently", () => expect(chatCommand("/FASTDAI\tProjekt")).toMatchObject({ text: "Projekt", mode: "fastdai" }));
  it("keeps ordinary source text and clears speed explicitly", () => { expect(chatCommand("code /fast", "fast").text).toBe("code /fast"); expect(chatCommand("/normal", "fastdai").mode).toBe("normal"); });
  it("planning and review cannot silently authorize writes", () => expect(chatCommand("/review project").text).toContain("Noch keine Dateien ändern"));
});
