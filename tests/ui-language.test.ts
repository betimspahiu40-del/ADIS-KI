import { describe, expect, it } from "vitest";
import { languageCode, translateLabel } from "../src/renderer/uiLanguage";
describe("device language", () => {
  it("uses the OS locale and a safe English fallback", () => {
    expect(languageCode("de-DE")).toBe("de");
    expect(languageCode("zh_TW")).toBe("zh-hant");
    expect(languageCode("zh-Hans")).toBe("zh");
    expect(languageCode("nb-NO")).toBe("no");
    expect(languageCode("xx/error")).toBe("en");
    expect(translateLabel("Einstellungen","en",{})).toBe("Settings");
    expect(translateLabel("Einstellungen","de",{})).toBe("Einstellungen");
    expect(translateLabel(" Einstellungen ","fr",{Settings:"Paramètres"})).toBe(" Paramètres ");
    expect(translateLabel("constructor","en",{})).toBe("constructor");
    expect(translateLabel("file.read","fr",{})).toBe("file.read");
  });
});
