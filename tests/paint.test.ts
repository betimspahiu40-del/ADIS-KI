import { expect, test } from "vitest";
import { freshPaintSource, strokeChanged } from "../src/main/paint";

const source = (n: number) => ({ id: "window:"+n+":0", name: "Unbenannt - Paint" });
test("Paint waits for the new window instead of reusing an existing drawing", async () => {
  const previous = new Set([123]);
  const check = async (id: string) => id !== source(234).id;
  expect(await freshPaintSource([source(123),source(234)],previous,check)).toBeUndefined();
  expect(await freshPaintSource([source(123),source(345)],previous,check)).toBe(source(345).id);
  await expect(freshPaintSource([source(345),source(456)],previous,check)).rejects.toThrow("Mehrere");
});
test("Paint rejects a stationary image and a local pointer change but accepts a new line", () => {
  const before = Buffer.alloc(160*160*4,255);
  const after = Buffer.from(before);
  const changed = () => strokeChanged(before,after,160,160,[10,10],[150,150]);
  expect(changed()).toBe(false);
  after.fill(0,80*161*4,80*161*4+20);
  expect(changed()).toBe(false);
  for(let n=10;n<150;n++) after[(n*161+4)*4] = 0;
  expect(changed()).toBe(true);
});
