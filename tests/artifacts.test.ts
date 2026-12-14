import { expect, test } from "vitest";
import { buildArtifact, mediaUrl } from "../src/shared/generatedMedia";

test("downloadable results are distinct from playable media", () => {
  for (const name of ["Adiso.apk", "Adiso.ZIP", "ADIS-KI.tar.gz", "Adiso.exe"]) {
    expect(buildArtifact(name)).toBe(true);
    expect(mediaUrl(name)).toBeNull();
  }
  for (const name of ["NUL.apk", "../a.zip", "img.png", "a.zip.exe.js", "bad:app.exe", ".apk", "a/ab.zip"]) {
    expect(buildArtifact(name)).toBe(false);
  }
});
