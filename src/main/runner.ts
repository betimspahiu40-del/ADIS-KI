import { spawn, ChildProcessWithoutNullStreams } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import { EventEmitter } from "node:events";
import { ToolResult } from "../shared/protocol";
import path from "node:path";
import { existsSync } from "node:fs";
export class Runner extends EventEmitter {
  private child?: ChildProcessWithoutNullStreams;
  private secret = randomBytes(32).toString("hex");
  private pending = new Map<
    string,
    { resolve: (r: ToolResult) => void; timer: NodeJS.Timeout }
  >();
  constructor(private executable: string) {
    super();
  }
  async start() {
    const local = path.join(process.env.USERPROFILE || "", "AppData", "Local");
    const roots = [
      path.join(process.env.LOCALAPPDATA || local, "AdisKiDesktopTools"),
      path.join(
        local,
        "Packages",
        "OpenAI.Codex_2p2nqsd0c76g0",
        "LocalCache",
        "Local",
        "AdisKiDesktopTools",
      ),
    ];
    const tools =
      roots.find((p) =>
        existsSync(
          path.join(
            p,
            "winlibs-gcc-16.2.0",
            "mingw64",
            "bin",
            "x86_64-w64-mingw32-gcc.exe",
          ),
        ),
      ) || roots[0];
    const cargo = path.join(process.env.USERPROFILE || "", ".cargo", "bin");
    const gcc = path.join(tools, "winlibs-gcc-16.2.0", "mingw64", "bin");
    const toolPath = [
      cargo,
      gcc,
      path.join(tools, "node-v24.22.2-win-x64"),
    ].filter((p) => existsSync(p));
    this.child = spawn(this.executable, [], {
      windowsHide: true,
      stdio: "pipe",
      env: {
        ...Object.fromEntries(
          Object.entries(process.env).filter(([name]) =>
            /^(PATH|SYSTEMROOT|WINDIR|COMSPEC|PATHEXT|TEMP|TMP|USERPROFILE|LOCALAPPDATA|APPDATA|HOMEDRIVE|HOMEPATH|PROGRAMFILES|PROGRAMFILES\(X86\)|PROGRAMDATA|SYSTEMDRIVE|JAVA_HOME|ANDROID_HOME|ANDROID_SDK_ROOT|CARGO_HOME|RUSTUP_HOME|DOTNET_ROOT|NUMBER_OF_PROCESSORS|PROCESSOR_ARCHITECTURE|LANG|TERM)$/i.test(
              name,
            ),
          ),
        ),
        ADIS_RUNNER_SECRET: this.secret,
        PATH: [...toolPath, process.env.PATH || process.env.Path || ""].join(
          path.delimiter,
        ),
        ...(existsSync(path.join(gcc, "x86_64-w64-mingw32-gcc.exe"))
          ? {
              CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER: path.join(
                gcc,
                "x86_64-w64-mingw32-gcc.exe",
              ),
              RUSTFLAGS: "-C link-self-contained=yes",
            }
          : {}),
      },
    });
    let line = "";
    this.child.stdout.setEncoding("utf8");
    this.child.stdout.on("data", (chunk: string) => {
      line += chunk;
      if (line.length > 3_000_000) {
        this.child?.kill();
        return;
      }
      let at;
      while ((at = line.indexOf("\n")) >= 0) {
        const raw = line.slice(0, at);
        line = line.slice(at + 1);
        try {
          const v = JSON.parse(raw);
          if (v.event) this.emit("event", v);
          else {
            const p = this.pending.get(v.id);
            if (p) {
              clearTimeout(p.timer);
              this.pending.delete(v.id);
              p.resolve(v);
            }
          }
        } catch {
          this.emit("event", {
            event: "runner.error",
            error: "Ungültige Runner-Ausgabe",
          });
        }
      }
    });
    this.child.stderr.on("data", () =>
      this.emit("event", {
        event: "runner.error",
        error: "Runner-Diagnose vorhanden",
      }),
    );
    this.child.on("error", (e) => this.fail(e.message));
    this.child.on("exit", (code) => {
      this.fail(`Runner beendet (${code})`);
      this.emit("event", { event: "runner.exit", code });
    });
    const ready = await this.call("hello", {}, undefined, 10000);
    if (!ready.ok)
      throw new Error(ready.error || "Runner-Start fehlgeschlagen");
    return ready;
  }
  call(
    tool: string,
    args: Record<string, unknown>,
    workspace?: string,
    timeout = 1_000_000,
    id = randomUUID(),
  ): Promise<ToolResult> {
    if (!this.child?.stdin.writable)
      return Promise.reject(new Error("Lokaler Runner ist offline"));
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error("Runner-Zeitlimit"));
      }, timeout);
      this.pending.set(id, { resolve, timer });
      this.child!.stdin.write(
        JSON.stringify({ id, secret: this.secret, tool, args, workspace }) +
          "\n",
        (e) => {
          if (e) {
            clearTimeout(timer);
            this.pending.delete(id);
            reject(e);
          }
        },
      );
    });
  }
  private fail(error: string) {
    for (const p of this.pending.values()) {
      clearTimeout(p.timer);
      p.resolve({ ok: false, error });
    }
    this.pending.clear();
  }
  stop() {
    this.child?.stdin.end();
    setTimeout(() => this.child?.kill(), 1500).unref();
  }
}
