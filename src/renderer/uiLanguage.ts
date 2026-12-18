import english from "../../clients/flutter/assets/i18n/en.json";

type Labels = Record<string, string>;
const catalog = import.meta.glob<Labels>(["../../clients/flutter/assets/i18n/*.json", "!../../clients/flutter/assets/i18n/en.json"], { import: "default" });
const aliases: Labels = { iw: "he", in: "id", ji: "yi", nb: "no", nn: "no", fil: "tl" };
const base: Labels = english;
let translations: Labels = {};

export function languageCode(locale: string) {
  try {
    const tag = new Intl.Locale(locale.replaceAll("_", "-"));
    if (tag.language === "zh" && tag.maximize().script === "Hant") return "zh-hant";
    return aliases[tag.language] || tag.language;
  } catch { return "en"; }
}

function preferredLanguage() {
  if (typeof window === "undefined") return "de-DE";
  try {
    return new Intl.Locale(window.adis?.runtime?.locale || window.navigator.language).toString();
  } catch { return "en"; }
}

export const deviceLanguage = preferredLanguage();
const language = languageCode(deviceLanguage);

export async function loadLanguage() {
  document.documentElement.lang = deviceLanguage;
  document.documentElement.dir = ["ar", "fa", "he", "ps", "sd", "ur", "yi"].includes(language) ? "rtl" : "ltr";
  if (language === "de" || language === "en") return;
  const read = catalog["../../clients/flutter/assets/i18n/" + language + ".json"];
  if (read) translations = await read().catch(() => ({}));
}

// Call only for interface copy. Never translate user text, commands or protocol fields.
export function translateLabel(text: string, code: string, labels: Labels) {
  if (code === "de") return text;
  const key = text.trim();
  if (!Object.hasOwn(base, key)) return text;
  const fallback = base[key];
  const result = Object.hasOwn(labels, fallback) && labels[fallback]?.trim() ? labels[fallback] : fallback;
  return text.replace(key, () => result);
}

export function ui(text: string) {
  return translateLabel(text, language, translations);
}
