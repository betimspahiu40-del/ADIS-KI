import { it, expect } from "vitest";
import { speechChunks } from "../src/shared/speechText";
import { Backend } from "../src/main/backend";
import { createServer } from "node:http";
it("speaks an entire long reply without dropping its end", () => {
  const text = Array.from({length:700}, (_,i) => `Wort${i}`).join(" ");
  const parts = speechChunks(text);
  expect(parts.length).toBeGreaterThan(1); expect(parts.every(p => p.length <= 1800)).toBe(true);
  expect(parts.join(" ")).toBe(text); expect(parts.at(-1)).toContain("Wort699");
});
it("keeps Unicode characters intact across speech chunks", () => {
  const text = "a".repeat(1799) + "😀" + "b".repeat(1800);
  const parts = speechChunks(text);
  expect(parts.join("")).toBe(text); expect(parts.every(p => !/[\uD800-\uDBFF]$/.test(p))).toBe(true);
});
it("loads authenticated WAV audio and rejects a wrong response format", async () => {
  let authorized = false, bad = false;
  const wave = Buffer.from("RIFF0000WAVEtest-audio");
  const server = createServer((req,res) => { authorized = req.headers.authorization === "Bearer fixture-token"; res.setHeader("Content-Type",bad?"text/html":"audio/wav");res.end(bad?"not audio":wave); });
  await new Promise<void>(resolve => server.listen(0,"127.0.0.1",resolve));
  try {
    const backend = new Backend({url:`http://127.0.0.1:${(server.address() as any).port}`,token:"fixture-token",pin:""});
    const result = await backend.request("POST","/voice/synthesize",{text:"Hallo"},undefined,undefined,true);
    expect(authorized).toBe(true); expect(result.equals(wave)).toBe(true);
    bad = true; await expect(backend.request("POST","/voice/synthesize",{text:"Hallo"},undefined,undefined,true)).rejects.toThrow("keine WAV");
  } finally { await new Promise<void>(resolve => server.close(() => resolve())); }
});
