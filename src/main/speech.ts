import { spawn, execFile, type ChildProcessWithoutNullStreams } from "node:child_process";
import { promisify } from "node:util";
const run = promisify(execFile);
export class SpeechCapture {
  private generation = 0;
  private active?: { child: ChildProcessWithoutNullStreams; generation: number; cancel: () => void };
  constructor(private worker: string, private emit: (event: { type: string; [key: string]: unknown }) => void) {}
  async status() {
    try {
      const result = await run("powershell.exe", ["-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", this.worker, "-Probe"], { windowsHide: true, timeout: 10000 });
      return JSON.parse(result.stdout.trim());
    } catch (error) {
      return { ready: false, message: (error as Error).message, engine: "Windows System.Speech" };
    }
  }
  async start() {
    this.stop();
    const generation = ++this.generation;
    const child = spawn("powershell.exe", ["-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", this.worker], { windowsHide: true, stdio: "pipe" });
    let pending = "";
    await new Promise<void>((resolve, reject) => {
      const current = () => this.generation === generation && this.active?.child === child;
      const cleanup = () => { clearTimeout(timer); child.stdout.off("data", onData); child.off("error", onError); child.off("exit", onExit); };
      const fail = (error: Error) => { if (!current()) return; cleanup(); this.active = undefined; this.generation++; this.terminate(child); reject(error); };
      const timer = setTimeout(() => { if (current()) fail(new Error("Spracherkennung startet nicht")); }, 12000);
      child.stdout.setEncoding("utf8");
      const onData = (text: string) => {
        if (!current()) return;
        pending += text;
        if (pending.length > 64000) { fail(new Error("Ungültige Sprachausgabe")); return; }
        let end: number;
        while ((end = pending.indexOf("\n")) >= 0) {
          if (!current()) return;
          const line = pending.slice(0, end).trim(); pending = pending.slice(end + 1);
          if (!line) continue;
          try {
            const event = JSON.parse(line);
            if (event.kind === "ready") { clearTimeout(timer); resolve(); }
            if (event.kind === "error") { this.emit({ type: "voice", ...event }); fail(new Error(event.message)); return; }
            if (current()) this.emit({ type: "voice", ...event });
          } catch (error) { fail(error as Error); return; }
        }
      };
      const onError = (error: Error) => fail(error);
      const onExit = (code: number | null) => {
        if (!current()) return;
        cleanup(); this.active = undefined; this.generation++;
        if (code) this.emit({ type: "voice", kind: "error", message: "Spracherkennung wurde beendet. Mikrofon und Windows-Sprachpaket prüfen." });
        reject(new Error("Spracherkennung wurde beendet"));
      };
      this.active = { child, generation, cancel: () => { cleanup(); reject(new Error("Sprachstart wurde beendet")); } };
      child.stdout.on("data", onData); child.once("error", onError); child.once("exit", onExit);
    });
    if (this.active?.generation !== generation || this.active.child !== child) throw new Error("Sprachstart wurde ersetzt");
    return { listening: true };
  }
  stop() {
    this.generation++;
    const active = this.active; this.active = undefined;
    if (!active) return;
    active.cancel(); this.terminate(active.child);
  }
  private terminate(child: ChildProcessWithoutNullStreams) {
    if (child.exitCode !== null) return;
    const ignoreError = () => {};
    child.once("error", ignoreError);
    child.stdin.on("error", () => {});
    child.stdin.end("stop\n");
    const timer = setTimeout(() => { if (child.exitCode === null) child.kill(); }, 1200);
    child.once("exit", () => { clearTimeout(timer); child.off("error", ignoreError); });
    timer.unref();
  }
}
