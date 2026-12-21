import { createHash } from "node:crypto";
import { mkdir, mkdtemp, readFile, rename, rm, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { buildAndroidOnWindows, localAndroidBuildArgs } from "../src/main/android-local-build";

describe("local Android build", () => {
  it("accepts a project path and display name without accepting arbitrary executables", () => {
    expect(localAndroidBuildArgs.parse({name: "Workshop"})).toEqual({name:"Workshop", projectPath:""});
    expect(localAndroidBuildArgs.safeParse({name:"Workshop", command:"gradle"}).success).toBe(false);
  });

  it.skipIf(process.platform !== "win32" || process.env.ADIS_QA_LOCAL_ANDROID !== "1")(
    "builds and verifies a native APK using the local Windows JDK and Android SDK",
    async () => {
      const workspace = await mkdtemp(path.join(os.tmpdir(), "ADIS Android Projekt "));
      try {
        const fixture = path.join(workspace, "Workshop App");
        const src = path.join(fixture, "src", "de", "adis", "test");
        const resources = path.join(fixture, "res", "values");
        await mkdir(src, { recursive:true });
        await mkdir(resources, { recursive:true });
        await writeFile(path.join(fixture, "AndroidManifest.xml"),
          '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="de.adis.test"><application android:label="@string/app_name"><activity android:name=".MainActivity" android:exported="true"><intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter></activity></application></manifest>');
        await writeFile(path.join(resources, "strings.xml"), '<resources><string name="app_name">Testwerkstatt</string></resources>');
        await writeFile(path.join(src, "MainActivity.java"),
          'package de.adis.test; import android.app.Activity; import android.os.Bundle; import android.widget.Button; public final class MainActivity extends Activity { int count; @Override protected void onCreate(Bundle state) { super.onCreate(state); Button button = new Button(this); button.setText(R.string.app_name); setContentView(button); button.setOnClickListener(v -> button.setText(Integer.toString(++count))); }}');
        const signal = AbortSignal.timeout(90_000);
        const result = await buildAndroidOnWindows(workspace, {name:"Testwerkstatt", projectPath:"Workshop App"}, signal);
        expect(result.path).toMatch(/^Workshop App\/build-adis\/Testwerkstatt-[a-f0-9]{12}\.apk$/);
        expect(result.executionTarget).toBe("windows-host");
        expect(result.packageName).toBe("de.adis.test");
        expect(result.signatureVerified).toBe(true);
        const apk = await readFile(path.join(workspace, result.path));
        expect(apk.subarray(0, 2).toString()).toBe("PK");
        expect(createHash("sha256").update(apk).digest("hex")).toBe(result.sha256);
        const standardMain = path.join(fixture, "app", "src", "main");
        await mkdir(standardMain, { recursive:true });
        await rename(path.join(fixture, "AndroidManifest.xml"), path.join(standardMain, "AndroidManifest.xml"));
        await rename(path.join(fixture, "res"), path.join(standardMain, "res"));
        await rename(path.join(fixture, "src"), path.join(standardMain, "java"));
        const standard = await buildAndroidOnWindows(workspace,
          {name:"Testwerkstatt Modul", projectPath:"Workshop App"}, AbortSignal.timeout(90_000));
        expect(standard.packageName).toBe("de.adis.test");
        expect(standard.signatureVerified).toBe(true);
      } finally {
        await rm(workspace, {recursive:true, force:true});
      }
    }, 200_000,
  );
});
