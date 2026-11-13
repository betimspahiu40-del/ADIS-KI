import { readdir, stat } from "node:fs/promises";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import path from "node:path";

export type LocalApplication = {
  name: string;
  path: string;
  appId?: string;
  aliases?: string[];
};
type DiscoveryOptions = {
  environment?: NodeJS.ProcessEnv;
  includePackagedApps?: boolean;
};
const execute = promisify(execFile);
const normalize = (value: string) =>
  value
    .normalize("NFKC")
    .trim()
    .toLocaleLowerCase("de-DE")
    .replace(/\s+/g, " ");
const identity = (app: LocalApplication) =>
  (app.appId || app.path).toLowerCase();

/** Only AUMIDs from the native Windows app catalog are accepted, never commands. */
export function parseStartAppsOutput(output: string): LocalApplication[] {
  if (output.length > 2_000_000) return [];
  let value: unknown;
  try {
    value = JSON.parse(output.replace(/^\uFEFF/, "").trim());
  } catch {
    return [];
  }
  return (Array.isArray(value) ? value : [value])
    .slice(0, 600)
    .flatMap((entry) => {
      if (!entry || typeof entry !== "object") return [];
      const { Name: name, AppID: appId } = entry as Record<string, unknown>;
      if (
        typeof name !== "string" ||
        !name.trim() ||
        name.length > 200 ||
        /[\x00-\x1f]/.test(name)
      )
        return [];
      if (
        typeof appId !== "string" ||
        !/^[A-Za-z0-9][A-Za-z0-9._-]{2,180}![A-Za-z0-9][A-Za-z0-9._-]{0,120}$/.test(
          appId,
        )
      )
        return [];
      const terminal = /^Microsoft\.WindowsTerminal_/i.test(appId);
      return [
        {
          name: terminal ? "Windows Terminal" : name.trim(),
          path: "shell:AppsFolder\\" + appId,
          appId,
          ...(terminal ? { aliases: ["Terminal", "wt", "wt.exe"] } : {}),
        },
      ];
    });
}

let startAppsCache:
  { key: string; at: number; apps: LocalApplication[] } | undefined;
async function packagedApplications(
  environment: NodeJS.ProcessEnv,
): Promise<LocalApplication[]> {
  if (process.platform !== "win32") return [];
  const executable = path.join(
    environment.SystemRoot || environment.SYSTEMROOT || "C:/Windows",
    "System32/WindowsPowerShell/v1.0/powershell.exe",
  );
  const key = executable + "|" + environment.USERPROFILE;
  if (startAppsCache?.key === key && Date.now() - startAppsCache.at < 60000)
    return startAppsCache.apps;
  try {
    const childEnvironment = Object.fromEntries(
      Object.entries(environment).filter(([name]) =>
        /^(SystemRoot|WINDIR|PATH|PATHEXT|USERPROFILE|APPDATA|LOCALAPPDATA|ProgramData|TEMP|TMP)$/i.test(
          name,
        ),
      ),
    );
    const { stdout } = await execute(
      executable,
      [
        "-NoLogo",
        "-NoProfile",
        "-NonInteractive",
        "-Command",
        "[Console]::OutputEncoding=[Text.UTF8Encoding]::new($false); Get-StartApps | Select-Object -First 600 Name,AppID | ConvertTo-Json -Compress",
      ],
      {
        encoding: "utf8",
        windowsHide: true,
        timeout: 8000,
        maxBuffer: 2_000_000,
        env: childEnvironment,
      },
    );
    const apps = parseStartAppsOutput(stdout);
    startAppsCache = { key, at: Date.now(), apps };
    return apps;
  } catch {
    return [];
  }
}

/** Bounded known install locations and Start Menu only; no general disk scan. */
export async function listApplications(
  options: DiscoveryOptions = {},
): Promise<LocalApplication[]> {
  const environment = options.environment || process.env;
  const result: LocalApplication[] = [];
  const system = path.join(
    environment.SystemRoot || environment.SYSTEMROOT || "C:/Windows",
    "System32",
  );
  const add = async (
    name: string,
    location: string,
    aliases: string[] = [],
  ) => {
    if ((await stat(location).catch(() => null))?.isFile())
      result.push({
        name,
        path: location,
        ...(aliases.length ? { aliases } : {}),
      });
  };
  for (const [name, file, aliases] of [
    [
      "CMD",
      "cmd.exe",
      [
        "CLI",
        "Eingabeaufforderung",
        "Kommandozeile",
        "Konsole",
        "command prompt",
        "cmd.exe",
      ],
    ],
    ["Editor / Notepad", "notepad.exe", ["Editor", "Notepad", "notepad.exe"]],
    [
      "PowerShell",
      "WindowsPowerShell/v1.0/powershell.exe",
      ["Windows PowerShell", "powershell.exe"],
    ],
    [
      "Explorer",
      "../explorer.exe",
      ["Datei-Explorer", "Windows Explorer", "explorer.exe"],
    ],
  ] as const)
    await add(name, path.resolve(system, file), [...aliases]);

  const local = environment.LOCALAPPDATA;
  const programRoots = [
    ...new Set(
      [
        environment.ProgramFiles,
        environment.PROGRAMFILES,
        environment["ProgramFiles(x86)"],
      ].filter((root): root is string => !!root),
    ),
  ];
  if (local) {
    await add(
      "Visual Studio Code",
      path.join(local, "Programs/Microsoft VS Code/Code.exe"),
      ["VS Code", "vscode", "code"],
    );
    await add(
      "Android Studio",
      path.join(local, "Programs/Android Studio/bin/studio64.exe"),
      ["androidstudio", "studio64.exe"],
    );
    const versions = path.join(local, "Roblox/Versions");
    const candidates = await Promise.all(
      (await readdir(versions, { withFileTypes: true }).catch(() => []))
        .filter(
          (entry) =>
            entry.isDirectory() &&
            !entry.isSymbolicLink() &&
            /^version-[a-zA-Z0-9-]+$/.test(entry.name),
        )
        .slice(0, 100)
        .map(async (entry) => {
          const location = path.join(
            versions,
            entry.name,
            "RobloxStudioBeta.exe",
          );
          const info = await stat(location).catch(() => null);
          return info?.isFile() ? { location, modified: info.mtimeMs } : null;
        }),
    );
    const latest = candidates
      .filter(
        (entry): entry is { location: string; modified: number } => !!entry,
      )
      .sort((a, b) => b.modified - a.modified)[0];
    if (latest)
      await add("Roblox Studio", latest.location, [
        "RobloxStudio",
        "Roblox Studio Beta",
        "RobloxStudioBeta.exe",
      ]);
  }
  for (const root of programRoots) {
    await add(
      "Visual Studio Code",
      path.join(root, "Microsoft VS Code/Code.exe"),
      ["VS Code", "vscode", "code"],
    );
    await add(
      "Android Studio",
      path.join(root, "Android/Android Studio/bin/studio64.exe"),
      ["androidstudio", "studio64.exe"],
    );
    await add("PowerShell 7", path.join(root, "PowerShell/7/pwsh.exe"), [
      "pwsh",
      "pwsh.exe",
      "PowerShell7",
    ]);
    const visualStudio = path.join(root, "Microsoft Visual Studio");
    for (const version of (
      await readdir(visualStudio, { withFileTypes: true }).catch(() => [])
    )
      .filter(
        (entry) =>
          entry.isDirectory() &&
          !entry.isSymbolicLink() &&
          /^\d{2,4}$/.test(entry.name),
      )
      .slice(0, 12)) {
      const directory = path.join(visualStudio, version.name);
      for (const edition of [
        "Community",
        "Professional",
        "Enterprise",
        "Preview",
      ])
        await add(
          `Visual Studio ${version.name} ${edition}`,
          path.join(directory, edition, "Common7/IDE/devenv.exe"),
          ["Visual Studio", "devenv", "devenv.exe"],
        );
    }
  }

  async function walk(folder: string, depth: number) {
    if (depth > 4 || result.length >= 600) return;
    for (const entry of await readdir(folder, { withFileTypes: true }).catch(
      () => [],
    )) {
      if (entry.isSymbolicLink()) continue;
      const location = path.join(folder, entry.name);
      if (entry.isDirectory()) await walk(location, depth + 1);
      else if (/\.lnk$/i.test(entry.name))
        result.push({
          name: entry.name.replace(/\.lnk$/i, ""),
          path: location,
        });
      if (result.length >= 600) break;
    }
  }
  for (const root of [
    environment.APPDATA,
    environment.ProgramData,
    environment.PROGRAMDATA,
  ].filter((root): root is string => !!root))
    await walk(path.join(root, "Microsoft/Windows/Start Menu/Programs"), 0);
  if (options.includePackagedApps !== false)
    result.push(...(await packagedApplications(environment)));

  const unique = new Map<string, LocalApplication>();
  for (const application of result)
    if (!unique.has(identity(application)))
      unique.set(identity(application), application);
  const apps = [...unique.values()];
  // Prefer a discovered real install to identically named Start Menu links.
  const knownNames = new Set(
    apps
      .filter((app) => !/\.lnk$/i.test(app.path))
      .map((app) => normalize(app.name)),
  );
  const filtered = apps.filter(
    (app) => !/\.lnk$/i.test(app.path) || !knownNames.has(normalize(app.name)),
  );
  const counts = new Map<string, number>();
  for (const app of filtered)
    counts.set(normalize(app.name), (counts.get(normalize(app.name)) || 0) + 1);
  const labels = new Map<string, number>();
  return filtered
    .map((app) => {
      if (counts.get(normalize(app.name)) === 1) return app;
      const origin = app.appId
        ? "Store"
        : /\.lnk$/i.test(app.path)
          ? "Startmenü"
          : "Installation";
      const labelKey = normalize(app.name);
      const number = (labels.get(labelKey) || 0) + 1;
      labels.set(labelKey, number);
      return {
        ...app,
        aliases: [...(app.aliases || []), app.name],
        name: `${app.name.slice(0, 170)} (${origin} ${number})`,
      };
    })
    .sort((a, b) => a.name.localeCompare(b.name, "de"));
}

export function matchApplication(apps: LocalApplication[], query: string) {
  const q = normalize(query);
  if (!q || q.length > 200 || /[\x00-\x1f]/.test(q))
    throw new Error("Einen eindeutigen App-Namen angeben");
  const exact = apps.filter((app) => normalize(app.name) === q);
  const alias = apps.filter((app) =>
    app.aliases?.some((name) => normalize(name) === q),
  );
  const fallbackAliases: Record<string, string> = {
    cli: "cmd",
    eingabeaufforderung: "cmd",
    kommandozeile: "cmd",
    "windows powershell": "powershell",
  };
  const preferred =
    q === "terminal" || q === "wt" || q === "wt.exe"
      ? apps.filter((app) => normalize(app.name) === "windows terminal")
      : [];
  const target = fallbackAliases[q] || (q === "terminal" ? "cmd" : q);
  const fallback = apps.filter((app) => normalize(app.name) === target);
  const matches = exact.length
    ? exact
    : preferred.length
      ? preferred
      : alias.length
        ? alias
        : fallback.length
          ? fallback
          : apps.filter((app) => normalize(app.name).includes(target));
  const distinct = [
    ...new Map(matches.map((app) => [identity(app), app])).values(),
  ];
  if (!distinct.length)
    throw new Error(
      "App nicht im installierten Katalog gefunden. Mit app.list prüfen oder den tatsächlichen Programmpfad gezielt suchen.",
    );
  if (distinct.length > 1)
    throw new Error(
      "Mehrere Apps gefunden: " +
        distinct
          .slice(0, 12)
          .map((app) => app.name)
          .join(", "),
    );
  return distinct[0];
}
