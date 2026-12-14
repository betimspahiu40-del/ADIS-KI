import { z } from "zod";

// Keep the project-specific prompt and all unrelated backend settings separate.
export const chatPreferences = z.object({
  num_ctx: z.number().int().min(512).max(16384),
  systemPrompt: z.string().max(8000),
});
export type ChatPreferences = z.infer<typeof chatPreferences>;
export const chatPreferencePatch = chatPreferences.partial().strict().refine(
  (patch) => patch.num_ctx !== undefined || patch.systemPrompt !== undefined,
  "Keine Änderung zum Speichern",
);

export function changedChatPreferences(saved: ChatPreferences, draft: ChatPreferences) {
  return {
    ...(saved.num_ctx !== draft.num_ctx && { num_ctx: draft.num_ctx }),
    ...(saved.systemPrompt !== draft.systemPrompt && { systemPrompt: draft.systemPrompt }),
  };
}
