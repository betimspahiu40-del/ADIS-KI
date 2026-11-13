import { _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
import assert from "node:assert/strict";
const executable = path.resolve(
  process.argv[2] || "releases/win-unpacked/ADIS KI Desktop.exe",
);
const label = process.argv[3] || "packaged";
assert.match(label, /^[a-z-]+$/);
const workspace = path.resolve(".local/" + label + "-workspace");
await fs.mkdir(workspace, { recursive: true });
await fs.writeFile(
  path.join(workspace, "native-proof.txt"),
  "packaged native runner",
);
const env = {
  ...process.env,
  ADIS_DESKTOP_DATA: path.resolve(".local/" + label + "-data"),
};
delete env.ELECTRON_RUN_AS_NODE;
const app = await electron.launch({
  executablePath: executable,
  args: [],
  env,
  timeout: 40000,
});
try {
  const page = await app.firstWindow();
  await page.waitForSelector(".welcome", { timeout: 30000 });
  const runtime = await page.evaluate(() => window.adis.runtime);
  assert.deepEqual(runtime, { contextIsolated: true, sandboxed: true });
  const bootstrap = await page.evaluate(() => window.adis.invoke("bootstrap"));
  assert(bootstrap.ok && bootstrap.value.runner.ok);
  assert.equal(bootstrap.value.runner.result.protocol, 1);
  assert.equal(bootstrap.value.health.ollama, true);
  assert.equal(bootstrap.value.backendConfigured, true);
  await app.evaluate(({ dialog }, folder) => {
    dialog.showOpenDialog = async () => ({
      canceled: false,
      filePaths: [folder],
    });
  }, workspace);
  await page
    .getByRole("button", { name: "Projekt öffnen", exact: true })
    .first()
    .click();
  const read = await page.evaluate(() =>
    window.adis.invoke("tool.run", {
      tool: "file.read",
      args: { path: "native-proof.txt" },
    }),
  );
  assert.equal(read.value.result.content, "packaged native runner");
  await page.screenshot({ path: "reports/" + label + "-smoke.png" });
  await fs.writeFile(
    "reports/" + label + "-smoke.json",
    JSON.stringify(
      {
        executable,
        version: bootstrap.value.version,
        renderer: runtime,
        nativeRunner: true,
        backend: true,
        ollama: true,
        scopedFileRead: true,
        testedAt: new Date().toISOString(),
      },
      null,
      2,
    ),
  );
  console.log(
    "PASS " +
      label +
      ": packaged renderer, native runner, project file and shared backend",
  );
} finally {
  await app.close();
}
