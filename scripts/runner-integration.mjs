import { spawn, execFileSync } from "node:child_process";
import { randomBytes, randomUUID, createHash } from "node:crypto";
import fs from "node:fs/promises";
import path from "node:path";
import assert from "node:assert/strict";
const root = path.resolve(".local/runner-tests");
await fs.mkdir(root, { recursive: true });
const secret = randomBytes(32).toString("hex");
const child = spawn(
  "crates/windows-tool-runner/target/release/adis-runner.exe",
  [],
  { env: { ...process.env, ADIS_RUNNER_SECRET: secret }, windowsHide: true },
);
const pending = new Map();
const events = [];
let line = "";
child.stdout.setEncoding("utf8");
child.stdout.on("data", (data) => {
  line += data;
  let end;
  while ((end = line.indexOf("\n")) >= 0) {
    const v = JSON.parse(line.slice(0, end));
    line = line.slice(end + 1);
    if (v.event) {
      events.push(v);
      if (v.event === "terminal.output" && v.text.includes("\x1b[6n"))
        void call("terminal.input", { id: v.terminal, data: "\x1b[1;1R" });
    } else pending.get(v.id)?.(v);
  }
});
child.stderr.on("data", (d) => process.stderr.write(d));
const call = (tool, args = {}, workspace = "test", otherSecret = secret) =>
  new Promise((resolve, reject) => {
    const id = randomUUID();
    const timer = setTimeout(() => reject(new Error("timeout " + tool)), 20000);
    pending.set(id, (v) => {
      clearTimeout(timer);
      pending.delete(id);
      resolve(v);
    });
    child.stdin.write(
      JSON.stringify({ id, secret: otherSecret, tool, args, workspace }) + "\n",
    );
  });
let checks = 0;
const check = (v, label) => {
  assert.ok(v, label);
  checks++;
  console.log("PASS", label);
};
try {
  check((await call("hello")).result.protocol === 1, "runner handshake");
  check(!(await call("hello", {}, "test", "wrong")).ok, "session binding");
  check(
    (await call("workspace.grant", { id: "test", path: root })).ok,
    "workspace grant",
  );
  for (const name of ["new.txt", "new2.txt"])
    await fs.rm(path.join(root, name), { force: true });
  check(!(await call("file.read", { path: "../secret" })).ok, "path traversal");
  check(!(await call("file.read", { path: ".env" })).ok, "secret guard");
  const outside = path.resolve(".local/outside-junction");
  await fs.mkdir(outside, { recursive: true });
  await fs.writeFile(path.join(outside, "secret.txt"), "outside marker");
  const link = path.join(root, "link-" + randomUUID());
  await fs.symlink(outside, link, "junction");
  check(
    !(await call("file.read", { path: path.basename(link) + "/secret.txt" }))
      .ok,
    "actual Windows junction rejected",
  );
  await fs.copyFile(
    path.join(process.env.SystemRoot, "System32", "cmd.exe"),
    path.join(root, "git.exe"),
  );
  check(
    (await call("git.init")).result.exitCode === 0,
    "trusted Git ignores workspace executable",
  );
  const git = "C:/Program Files/Git/cmd/git.exe";
  await fs.writeFile(
    path.join(root, "fsmonitor-hook.cmd"),
    "@echo off\r\necho UNEXPECTED>fsmonitor-ran.txt\r\n",
  );
  await fs.rm(path.join(root, "fsmonitor-ran.txt"), { force: true });
  execFileSync(
    git,
    [
      "-C",
      root,
      "config",
      "core.fsmonitor",
      path.join(root, "fsmonitor-hook.cmd"),
    ],
    { windowsHide: true },
  );
  check((await call("git.status")).result.exitCode === 0, "native Git status");
  check(
    !(await fs.stat(path.join(root, "fsmonitor-ran.txt")).catch(() => null)),
    "read-only Git does not run fsmonitor hook",
  );
  const write = await call("file.write", {
    path: "new.txt",
    content: "eins",
    expectedHash: null,
  });
  check(write.ok, "atomic file creation");
  const read = await call("file.read", { path: "new.txt" });
  check(read.result.content === "eins", "real file read");
  check(
    !(
      await call("file.write", {
        path: "new.txt",
        content: "bad",
        expectedHash: "wrong",
      })
    ).ok,
    "stale hash rejected",
  );
  check(
    (
      await call("file.write", {
        path: "new.txt",
        content: "zwei",
        expectedHash: read.result.sha256,
      })
    ).ok,
    "hash guarded update",
  );
  const hash = createHash("sha256").update("zwei").digest("hex");
  const del = await call("file.delete", {
    path: "new.txt",
    expectedHash: hash,
  });
  check(del.ok && !!del.result.backup, "delete creates undo backup");
  check(
    (await call("file.restore", { backup: del.result.backup })).ok,
    "undo restore",
  );
  const cmd = await call("shell.exec", {
    shell: "cmd",
    script: "echo RUNNER_CMD_OK",
    timeoutSeconds: 10,
  });
  check(
    cmd.result.exitCode === 0 && cmd.result.output.includes("RUNNER_CMD_OK"),
    "real CMD exit/output",
  );
  const ps = await call("shell.exec", {
    shell: "powershell",
    script: "Write-Output RUNNER_PS_OK",
    timeoutSeconds: 10,
  });
  check(
    ps.result.exitCode === 0 && ps.result.output.includes("RUNNER_PS_OK"),
    "real PowerShell exit/output",
  );
  const timeout = await call("shell.exec", {
    shell: "powershell",
    script: "Start-Sleep -Seconds 10",
    timeoutSeconds: 1,
  });
  check(timeout.result.timedOut, "process tree timeout");
  for (const sh of ["cmd", "powershell"]) {
    const r = await call("terminal.open", { shell: sh });
    check(r.ok && r.result.conpty, "real ConPTY " + sh);
    await call("terminal.resize", { id: r.result.id, rows: 33, cols: 111 });
    await new Promise((r) => setTimeout(r, 800));
    await call("terminal.input", {
      id: r.result.id,
      data:
        (sh === "cmd" ? "echo" : "Write-Output") + " CONPTY_" + sh + "_OK\r",
    });
    await new Promise((r) => setTimeout(r, 2000));
    check(
      events
        .filter((e) => e.terminal === r.result.id)
        .map((e) => e.text || "")
        .join("")
        .includes("CONPTY_" + sh + "_OK"),
      "ConPTY input/output " + sh,
    );
    const proof = "conpty-" + sh + ".txt";
    await fs.rm(path.join(root, proof), { force: true });
    await call("terminal.input", {
      id: r.result.id,
      data:
        (sh === "cmd"
          ? "echo PROOF_EXECUTED>" + proof
          : '[IO.File]::WriteAllText("' + proof + '","PROOF_EXECUTED")') + "\r",
    });
    const deadline = Date.now() + 5000;
    while (
      Date.now() < deadline &&
      !(await fs.stat(path.join(root, proof)).catch(() => null))
    )
      await new Promise((r) => setTimeout(r, 100));
    check(
      (await fs.readFile(path.join(root, proof), "utf8")).includes(
        "PROOF_EXECUTED",
      ),
      "ConPTY executes real file write " + sh,
    );
    await call("terminal.close", { id: r.result.id });
  }
  await fs.mkdir(path.join(root, "large"), { recursive: true });
  for (let i = 0; i < 3000; i++)
    await fs.writeFile(
      path.join(root, "large", `f-${i}.ts`),
      `export const n${i} = ${i};\n`,
    );
  const search = await call("file.search", { query: "n2999" });
  check(
    search.result.hits.some((h) => h.path.includes("f-2999.ts")),
    "3000-file repository search",
  );
  await fs.mkdir("reports", { recursive: true });
  await fs.writeFile(
    "reports/runner-tests.json",
    JSON.stringify(
      { checks, realWindows: true, files: 3000, events: events.length },
      null,
      2,
    ),
  );
} finally {
  child.stdin.end();
  setTimeout(() => child.kill(), 1000).unref();
}
