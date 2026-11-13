import { describe, expect, it } from "vitest";
import { chatCommand } from "../src/shared/chatCommands";
describe("one-request commands", () => {
  it("arms speed without sending an empty task", () => expect(chatCommand("/fast")).toMatchObject({ text: "", mode: "fast", notice: expect.stringContaining("angewendet") }));
  it("strips project speed prefix and preserves multiline task", () => expect(chatCommand("/fastdai build\nfiles")).toMatchObject({ text: "build\nfiles", mode: "fastdai" }));
  it("keeps ordinary source text and clears speed explicitly", () => { expect(chatCommand("code /fast", "fast").text).toBe("code /fast"); expect(chatCommand("/normal", "fastdai").mode).toBe("normal"); });
  it("planning and review cannot silently authorize writes", () => expect(chatCommand("/review project").text).toContain("Noch keine Dateien ändern"));
});
