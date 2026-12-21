import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import {
  copyFile, lstat, mkdir, mkdtemp, readdir, readFile, realpath, rm, stat, writeFile,
} from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { promisify } from "node:util";
import { z } from "zod";
import { safeRelative } from "../shared/protocol";

const execute = promisify(execFile);
export const localAndroidBuildArgs = z.object({
  projectPath: z.string().max(512).default(""),
  name: z.string().trim().min(1).max(64),
}).strict();

function isWithin(root: string, child: string) {
  const relative = path.relative(root, child);
  return relative !== ".." && !relative.startsWith(".." + path.sep) && !path.isAbsolute(relative);
}

async function workspaceEntry(root: string, relative: string) {
  if (!safeRelative(relative.toLowerCase()) ||
      relative.split(/[\\/]/).some(part => /[<>"|?*\p{Cc}]|[. ]$/u.test(part))) {
    throw new Error("Android-Projektpfad muss relativ und im freigegebenen Projekt liegen.");
  }
  let current = root;
  for (const part of relative.split(/[\\/]/).filter(Boolean)) {
    current = path.join(current, part);
    if ((await lstat(current)).isSymbolicLink())
      throw new Error("Verknüpfungen sind im Android-Projekt nicht erlaubt.");
  }
  const canonical = await realpath(current);
  if (!isWithin(root, canonical)) throw new Error("Datei liegt außerhalb des freigegebenen Projekts.");
  return canonical;
}

async function stageFiles(project: string, privateBuild: string, signal: AbortSignal) {
  let files = 0;
  let directories = 0;
  let bytes = 0;
  const projectEntries = await readdir(project);
  let sourceRoot = "";
  let javaFolder = "src";
  if (!projectEntries.includes("AndroidManifest.xml")) {
    for (const candidate of ["app/src/main", "src/main"]) {
      try {
        const directory = await workspaceEntry(project, candidate);
        if (!(await readdir(directory)).includes("AndroidManifest.xml")) continue;
        sourceRoot = candidate;
        javaFolder = "java";
        break;
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
      }
    }
    if (!sourceRoot) throw new Error(
      "Kein AndroidManifest.xml. Lege es in die Projektwurzel mit src/ oder in app/src/main mit java/.",
    );
  }
  async function copy(relative: string, target: string, javaOnly = false) {
    signal.throwIfAborted();
    const source = await workspaceEntry(project, path.join(sourceRoot, relative));
    const info = await stat(source);
    const destination = path.join(privateBuild, target);
    if (info.isDirectory()) {
      if (++directories > 192) throw new Error("Android-Build enthält zu viele Verzeichnisse.");
      await mkdir(destination, { recursive: true });
      for (const name of await readdir(source)) {
        await copy(path.join(relative, name), path.join(target, name), javaOnly);
      }
    } else if (info.isFile() && (!javaOnly || relative.endsWith(".java"))) {
      bytes += info.size;
      if (++files > 512 || bytes > 32 * 1024 * 1024) throw new Error("Android-Build enthält zu viele oder zu große Dateien.");
      await copyFile(source, destination);
    }
  }
  await copy("AndroidManifest.xml", "AndroidManifest.xml");
  await copy(javaFolder, "src", true);
  const entries = await readdir(sourceRoot ? await workspaceEntry(project, sourceRoot) : project);
  for (const name of ["res", "assets"]) {
    if (entries.includes(name)) await copy(name, name);
  }
  return entries;
}

function diagnostic(error: unknown) {
  const info = error as { stdout?: string; stderr?: string; message?: string };
  return (info.stderr || info.stdout || info.message || String(error)).trim().slice(-6000);
}

async function findJavaHome() {
  if (process.env.JAVA_HOME && path.isAbsolute(process.env.JAVA_HOME)) return process.env.JAVA_HOME;
  if (!process.env.ProgramFiles) return "";
  const vendors = ["Eclipse Adoptium", "Microsoft", "Java"];
  for (const vendor of vendors) {
    const root = path.join(process.env.ProgramFiles, vendor);
    const installations = await readdir(root, { withFileTypes: true }).catch(() => []);
    for (const installation of installations.filter(item => item.isDirectory()).sort((a,b) => b.name.localeCompare(a.name))) {
      if (!/^jdk-?17(?:\D|$)/i.test(installation.name)) continue;
      const candidate = path.join(root, installation.name);
      if (await stat(path.join(candidate,"bin","javac.exe")).then(file => file.isFile()).catch(() => false))
        return candidate;
    }
  }
  return "";
}

export async function buildAndroidOnWindows(
  workspace: string,
  args: z.infer<typeof localAndroidBuildArgs>,
  signal: AbortSignal,
) {
  if (process.platform !== "win32") throw new Error("Der lokale Android-Build benötigt Windows.");
  signal.throwIfAborted();
  const root = await realpath(workspace);
  const requested = args.projectPath === "." ? "" : args.projectPath;
  const project = await workspaceEntry(root, requested);
  if (!(await stat(project)).isDirectory()) throw new Error(
    "projectPath muss ein Ordner sein. Verwende den Projektordner oder lasse projectPath für die Projektwurzel weg.",
  );
  const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT ||
    path.join(process.env.LOCALAPPDATA || "", "Android", "Sdk");
  const javaHome = await findJavaHome();
  const jdk = path.join(javaHome, "bin");
  const tools = path.join(sdk, "build-tools", "35.0.0");
  const platform = path.join(sdk, "platforms", "android-35", "android.jar");
  if (!javaHome || !path.isAbsolute(javaHome) || !path.isAbsolute(sdk))
    throw new Error("JDK 17 (JAVA_HOME) und Android SDK 35 müssen lokal eingerichtet sein.");
  const aapt = path.join(tools, "aapt2.exe");
  const align = path.join(tools, "zipalign.exe");
  const java = path.join(jdk, "java.exe");
  const javac = path.join(jdk, "javac.exe");
  const jar = path.join(jdk, "jar.exe");
  const keytool = path.join(jdk, "keytool.exe");
  const d8 = path.join(tools, "lib", "d8.jar");
  const signer = path.join(tools, "lib", "apksigner.jar");
  for (const tool of [java, javac, jar, keytool, aapt, align, d8, signer, platform]) {
    const canonical = await realpath(tool).catch(() => undefined);
    if (!canonical || isWithin(root, canonical) || !(await stat(canonical)).isFile())
      throw new Error("Lokales Android SDK 35.0.0 oder JDK 17 unvollständig.");
  }
  const build = await mkdtemp(path.join(os.tmpdir(), "adis-android-"));
  const env = { ...process.env };
  for (const key of ["JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH"])
    delete env[key];
  const tool = async (label: string, executable: string, parameters: string[]) => {
    signal.throwIfAborted();
    try {
      const { stdout } = await execute(executable, parameters, {
        cwd: build, signal, env, windowsHide: true, timeout: 90_000, maxBuffer: 2 * 1024 * 1024,
      });
      return stdout;
    } catch (error) {
      signal.throwIfAborted();
      throw new Error(`${label}: ${diagnostic(error)}`);
    }
  };
  try {
    const entries = await stageFiles(project, build, signal);
    await mkdir(path.join(build, "classes"));
    await mkdir(path.join(build, "generated"));
    await mkdir(path.join(build, "dex"));
    const link = ["link", "-o", "unsigned.apk", "-I", platform, "--manifest", "AndroidManifest.xml",
      "--java", "generated", "--min-sdk-version", "26", "--target-sdk-version", "35"];
    if (entries.includes("res")) {
      await tool("Android-Ressourcen", aapt, ["compile", "--dir", "res", "-o", "resources.zip"]);
      link.push("resources.zip");
    }
    if (entries.includes("assets")) link.push("-A", "assets");
    await tool("Android-Manifest und Ressourcen", aapt, link);
    const sources = (await readdir(path.join(build, "src"), { recursive: true }))
      .filter(p => p.endsWith(".java")).map(p => path.join("src", p));
    if (!sources.length) throw new Error("Für den lokalen Build werden Java-Dateien unter src benötigt.");
    sources.push(...(await readdir(path.join(build, "generated"), { recursive: true }))
      .filter(p => p.endsWith(".java")).map(p => path.join("generated", p)));
    const javacArgs = ["-proc:none", "-encoding", "UTF-8", "-source", "8", "-target", "8",
      "-bootclasspath", path.join(tools, "core-lambda-stubs.jar") + path.delimiter + platform,
      "-d", "classes", ...sources];
    const argumentFile = javacArgs.map(arg => '"' + arg.replaceAll("\\", "/") + '"').join("\n");
    await writeFile(path.join(build, "javac.args"), argumentFile, { flag: "wx" });
    await tool("Java-Kompilierung", javac, ["@javac.args"]);
    await tool("Java-Archiv", jar, ["cf", "classes.jar", "-C", "classes", "."]);
    await tool("DEX-Build", java, ["-cp", d8, "com.android.tools.r8.D8", "--lib", platform,
      "--min-api", "26", "--output", "dex", "classes.jar"]);
    const dex = (await readdir(path.join(build, "dex"))).filter(p => /^classes\d*\.dex$/.test(p));
    if (!dex.includes("classes.dex")) throw new Error("Android-Build enthält keinen ausführbaren DEX-Code.");
    await tool("APK-Archiv", jar, ["uf", "unsigned.apk", ...dex.flatMap(p => ["-C", "dex", p])]);
    await tool("APK-Ausrichtung", align, ["-p", "4", "unsigned.apk", "aligned.apk"]);
    await tool("Temporäre Test-Signatur", keytool, ["-genkeypair", "-noprompt", "-keystore", "debug.p12",
      "-storetype", "PKCS12", "-storepass", "android", "-keypass", "android", "-alias", "adis",
      "-dname", "CN=ADIS test build", "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650"]);
    const sign = ["-jar", signer];
    await tool("APK-Signierung", java, [...sign, "sign", "--ks", "debug.p12", "--ks-pass", "pass:android",
      "--out", "verified.apk", "aligned.apk"]);
    await tool("APK-Signaturprüfung", java, [...sign, "verify", "--verbose", "verified.apk"]);
    const info = await tool("APK-Paketprüfung", aapt, ["dump", "badging", "verified.apk"]);
    const packageName = info.match(/^package: name='([a-zA-Z0-9._]+)'/m)?.[1];
    if (!packageName || !info.includes("launchable-activity:"))
      throw new Error("Die App benötigt ein gültiges Paket und eine startbare Activity.");
    signal.throwIfAborted();
    const archive = await readFile(path.join(build, "verified.apk"));
    const sha256 = createHash("sha256").update(archive).digest("hex");
    const output = path.join(project, "build-adis");
    await mkdir(output).catch(error => {
      if (error.code !== "EEXIST") throw error;
    });
    const directory = await workspaceEntry(project, "build-adis");
    const name = args.name.normalize("NFKD").replace(/[^a-zA-Z0-9_-]+/g, "-").replace(/^-+|-+$/g, "");
    const destination = path.join(directory, `${name || "ADIS-App"}-${sha256.slice(0, 12)}.apk`);
    await writeFile(destination, archive, { flag: "wx" });
    return { path: path.relative(root, destination).split(path.sep).join("/"), sha256,
      bytes: archive.length, packageName, signatureVerified: true, executionTarget: "windows-host" };
  } finally {
    await rm(build, { recursive: true, force: true });
  }
}
