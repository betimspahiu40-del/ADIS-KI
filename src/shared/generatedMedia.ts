export type MediaKind = "image" | "video";
export function generationCommand(input: string): { kind: MediaKind; profile: string; prompt: string } | null {
  const match = input.trim().match(/^\/(bild|video)(?:\s+([\s\S]*))?$/i);
  if (!match) return null;
  return { kind: match[1].toLowerCase() === "bild" ? "image" : "video", profile: match[1].toLowerCase() === "bild" ? "Stable Diffusion 1.5" : "Zeroscope 576w", prompt: (match[2] || "").trim() };
}
export function safeArtifactName(name: string): boolean {
  if (!/^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$/.test(name) || name.includes("..") || name.endsWith(".") || /^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\.|$)/i.test(name)) return false;
  return true;
}
export function buildArtifact(name: string): boolean {
  return safeArtifactName(name) && /\.(apk|zip|exe|ipa|dmg|pkg|tar\.gz)$/i.test(name);
}
export function mediaType(name: string): string | null {
  if (!safeArtifactName(name)) return null;
  return ({ png: "image/png", jpg: "image/jpeg", jpeg: "image/jpeg", webp: "image/webp", gif: "image/gif", mp4: "video/mp4", webm: "video/webm" } as Record<string, string>)[name.split(".").at(-1)!.toLowerCase()] || null;
}
export function composerMediaProfile(input: string, activeProfile: string, busy: boolean): string {
  return generationCommand(input)?.profile || (busy ? activeProfile : "");
}
export function mediaUrl(name: string): string | null {
  return mediaType(name) ? `adis://app/_generated/${encodeURIComponent(name)}` : null;
}
export function byteRange(value: string | null, size: number): { start: number; end: number } | null | false {
  if (!value) return null;
  const match = value.match(/^bytes=(\d*)-(\d*)$/);
  if (!match || (!match[1] && !match[2]) || size <= 0) return false;
  let start = match[1] ? Number(match[1]) : Math.max(0, size - Number(match[2]));
  const end = match[1] ? (match[2] ? Math.min(Number(match[2]), size - 1) : size - 1) : size - 1;
  if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || start >= size || end < start || (!match[1] && Number(match[2]) <= 0)) return false;
  start = Math.max(0, start);
  return { start, end };
}
