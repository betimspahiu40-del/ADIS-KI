import { it, expect } from "vitest";
import { mkdtemp, mkdir, writeFile, utimes, rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import {
  listApplications,
  matchApplication,
  parseStartAppsOutput,
} from "../src/main/applications";

it("parses only actual packaged AUMIDs and identifies Windows Terminal", () => {
  const apps = parseStartAppsOutput(
    JSON.stringify([
      {
        Name: "Terminal",
        AppID: "Microsoft.WindowsTerminal_8wekyb3d8bbwe!App",
      },
      { Name: "Unsafe", AppID: "explorer.exe & calc.exe" },
      { Name: "Unsafe URI", AppID: "shell:AppsFolder\\anything!App" },
      { Name: "Win32 path", AppID: "C:\\Tools\\editor.exe" },
    ]),
  );
  expect(apps).toHaveLength(1);
  expect(apps[0].name).toBe("Windows Terminal");
  expect(apps[0].path).toBe(
    "shell:AppsFolder\\Microsoft.WindowsTerminal_8wekyb3d8bbwe!App",
  );
  expect(matchApplication(apps, "wt")).toBe(apps[0]);
});

it("rejects invalid and excessive Windows catalog output", () => {
  expect(parseStartAppsOutput("not json")).toEqual([]);
  expect(parseStartAppsOutput("x".repeat(2_000_001))).toEqual([]);
  expect(
    parseStartAppsOutput(
      JSON.stringify({
        Name: "hidden\u0000name",
        AppID: "Vendor.App_12345!App",
      }),
    ),
  ).toEqual([]);
});

it("matches exact app names before fuzzy aliases and reports ambiguous apps", () => {
  const apps = [
    { name: "CMD", path: "C:/Windows/System32/cmd.exe" },
    { name: "Visual Studio Code", path: "C:/code.exe", aliases: ["vscode"] },
    {
      name: "Visual Studio 2022 Community",
      path: "C:/vs.exe",
      aliases: ["Visual Studio"],
    },
    {
      name: "Visual Studio 2026 Community",
      path: "C:/vs26.exe",
      aliases: ["Visual Studio"],
    },
    {
      name: "Windows Terminal",
      path: "shell:AppsFolder\\Vendor.Terminal_123!App",
      appId: "Vendor.Terminal_123!App",
    },
  ];
  expect(matchApplication(apps, "  CLI ").name).toBe("CMD");
  expect(matchApplication(apps, "Eingabeaufforderung").name).toBe("CMD");
  expect(matchApplication(apps, "vscode").name).toBe("Visual Studio Code");
  expect(matchApplication(apps, "terminal").name).toBe("Windows Terminal");
  expect(matchApplication(apps, "Visual Studio 2022 Community").path).toBe(
    "C:/vs.exe",
  );
  expect(() => matchApplication(apps, "Visual Studio")).toThrow("Mehrere Apps");
  expect(() => matchApplication(apps, "")).toThrow("eindeutigen");
  expect(() => matchApplication(apps, "Missing App")).toThrow(
    "nicht im installierten",
  );
});

it("retains CMD as terminal fallback when Windows Terminal is absent", () => {
  const cmd = { name: "CMD", path: "C:/Windows/System32/cmd.exe" };
  expect(matchApplication([cmd], "terminal")).toEqual(cmd);
});

it("discovers only real bounded installs and chooses the newest Roblox Studio", async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), "adis-applications-"));
  const local = path.join(root, "Local");
  const programs = path.join(root, "ProgramFiles");
  const roaming = path.join(root, "Roaming");
  const system = path.join(root, "Windows");
  const files = [
    path.join(system, "System32/cmd.exe"),
    path.join(local, "Programs/Microsoft VS Code/Code.exe"),
    path.join(local, "Roblox/Versions/version-old/RobloxStudioBeta.exe"),
    path.join(local, "Roblox/Versions/version-new/RobloxStudioBeta.exe"),
    path.join(programs, "Android/Android Studio/bin/studio64.exe"),
    path.join(
      programs,
      "Microsoft Visual Studio/2022/Community/Common7/IDE/devenv.exe",
    ),
    path.join(
      roaming,
      "Microsoft/Windows/Start Menu/Programs/Visual Studio Code.lnk",
    ),
  ];
  try {
    for (const file of files) {
      await mkdir(path.dirname(file), { recursive: true });
      await writeFile(file, "fixture, never executed");
    }
    await utimes(files[2], new Date(1000), new Date(1000));
    await utimes(files[3], new Date(2000), new Date(2000));
    const apps = await listApplications({
      environment: {
        SystemRoot: system,
        LOCALAPPDATA: local,
        ProgramFiles: programs,
        APPDATA: roaming,
      },
      includePackagedApps: false,
    });
    expect(matchApplication(apps, "Roblox Studio").path).toBe(files[3]);
    expect(matchApplication(apps, "Android Studio").path).toBe(files[4]);
    expect(matchApplication(apps, "Visual Studio").path).toBe(files[5]);
    expect(
      apps.filter((app) => app.name === "Visual Studio Code"),
    ).toHaveLength(1);
    expect(matchApplication(apps, "VS Code").path).toBe(files[1]);
    expect(apps.some((app) => app.name === "PowerShell")).toBe(false);
  } finally {
    if (
      path.dirname(path.resolve(root)) !== path.resolve(os.tmpdir()) ||
      !path.basename(root).startsWith("adis-applications-")
    )
      throw new Error("Unexpected test cleanup target");
    await rm(root, { recursive: true, force: true });
  }
});

it.skipIf(process.platform !== "win32")(
  "reads the actual Windows catalog without launching user apps",
  async () => {
    const apps = await listApplications();
    expect(apps.length).toBeGreaterThan(3);
    expect(matchApplication(apps, "CLI").path.toLowerCase()).toContain(
      "cmd.exe",
    );
    expect(
      new Set(apps.map((app) => app.name.toLocaleLowerCase("de-DE"))).size,
    ).toBe(apps.length);
    expect(
      apps.every((app) => typeof app.path === "string" && !!app.path),
    ).toBe(true);
  },
  12000,
);
