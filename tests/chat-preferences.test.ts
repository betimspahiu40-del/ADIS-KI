import { describe, expect, it } from "vitest";
import { changedChatPreferences, chatPreferencePatch, chatPreferences } from "../src/shared/chatPreferences";

describe("shared answer settings", () => {
  const saved = { num_ctx: 8192, systemPrompt: "Kurz antworten" };
  it("only sends edited keys to preserve a change from the phone", () => {
    expect(changedChatPreferences(saved, { ...saved, num_ctx: 16384 })).toEqual({ num_ctx: 16384 });
    expect(changedChatPreferences(saved, { ...saved, systemPrompt: "" })).toEqual({ systemPrompt: "" });
    expect(changedChatPreferences(saved, saved)).toEqual({});
  });
  it("validates the server range and retains custom sizes", () => {
    for (const n of [512, 7301, 8192, 16384]) expect(chatPreferencePatch.parse({num_ctx:n})).toEqual({num_ctx:n});
    for (const n of [511, 4096.5, 16385, "8192", null, Infinity]) expect(chatPreferencePatch.safeParse({num_ctx:n}).success).toBe(false);
  });
  it("does not grant access to other settings through this IPC handler", () => {
    expect(chatPreferences.parse({ ...saved, model: "test", improveModels: true })).toEqual(saved);
    for (const body of [{}, { ...saved, improveModels: true }, { systemPrompt: "a".repeat(8001) }]) {
      expect(chatPreferencePatch.safeParse(body).success).toBe(false);
    }
  });
});
