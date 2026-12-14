import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { EventEmitter } from "node:events";
import { PassThrough } from "node:stream";
const mocked = vi.hoisted(() => ({ spawn: vi.fn(), execFile: vi.fn() }));
vi.mock("node:child_process", () => mocked);
import { SpeechCapture } from "../src/main/speech";
function worker() {
  const child = Object.assign(new EventEmitter(), { stdout: new PassThrough(), stderr: new PassThrough(), stdin: new PassThrough(), exitCode: null as number | null, kill: vi.fn() });
  child.kill.mockImplementation(() => { child.exitCode = 0; child.emit("exit", 0); return true; });
  return child;
}
beforeEach(() => { vi.useFakeTimers(); mocked.spawn.mockReset(); });
afterEach(() => { vi.useRealTimers(); });
it("closing before ready cancels startup and removes transcript listeners", async () => {
  const child=worker();mocked.spawn.mockReturnValue(child);const events:unknown[]=[];
  const capture=new SpeechCapture("worker.ps1", e=>events.push(e));
  const started=capture.start();const rejection=expect(started).rejects.toThrow("beendet");
  capture.stop();child.stdout.write('{"kind":"ready"}\n{"kind":"text","text":"stale"}\n');
  await rejection;await vi.advanceTimersByTimeAsync(13000);
  expect(events).toEqual([]);expect(child.kill).toHaveBeenCalledTimes(1);expect(child.stdout.listenerCount("data")).toBe(0);expect(child.listenerCount("exit")).toBe(0);expect(child.listenerCount("error")).toBe(0);
});
it("closing during pending startup absorbs a late child error", async () => {
  const child=worker();mocked.spawn.mockReturnValue(child);const events:unknown[]=[];
  const capture=new SpeechCapture("worker.ps1",e=>events.push(e));const started=capture.start();const rejected=expect(started).rejects.toThrow("beendet");
  capture.stop();expect(()=>child.emit("error",new Error("late startup failure"))).not.toThrow();
  await rejected;await vi.advanceTimersByTimeAsync(13000);expect(events).toEqual([]);expect(child.exitCode).toBe(0);
});
it("open-close-open ignores old ready, text and timeout while new capture stays active", async () => {
  const old=worker(),next=worker();mocked.spawn.mockReturnValueOnce(old).mockReturnValueOnce(next);const events:any[]=[];
  const capture=new SpeechCapture("worker.ps1",e=>events.push(e));const first=capture.start();const cancelled=expect(first).rejects.toThrow("beendet");
  capture.stop();const second=capture.start();
  old.stdout.write('{"kind":"ready"}\n{"kind":"text","text":"OLD"}\n');
  next.stdout.write('{"kind":"ready"}\n');await second;await cancelled;
  await vi.advanceTimersByTimeAsync(13000);next.stdout.write('{"kind":"text","text":"NEW"}\n');
  expect(next.kill).not.toHaveBeenCalled();expect(events.filter(e=>e.kind==="ready")).toHaveLength(1);expect(events.filter(e=>e.kind==="text").map(e=>e.text)).toEqual(["NEW"]);
  capture.stop();await vi.advanceTimersByTimeAsync(1200);expect(next.exitCode).toBe(0);expect(next.stdout.listenerCount("data")).toBe(0);
});
