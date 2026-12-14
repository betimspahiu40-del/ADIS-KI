import { generationCommand } from "./generatedMedia";
export type SpeedMode = "normal" | "fast" | "fastdai";
export function chatCommand(input: string, pending: SpeedMode = "normal") {
  const generation = generationCommand(input);
  if (generation) return { text: generation.prompt ? input : "", mode: pending, notice: generation.prompt ? `${generation.profile} · Auftrag wird vorbereitet` : `Nach /${generation.kind === "image" ? "Bild" : "video"} eine Beschreibung eingeben` };
  const prefix = input.trim().match(/^\/(fastdai|fast|normal|help|plan|review|status)(?:\s+([\s\S]*))?$/i);
  const suffix = input.trim().match(/^([\s\S]*\S)\s+\/(fastdai|fast|normal)\s*$/i);
  const natural = suffix && !suffix[1].includes("`") && !/^(?:[$>{}]|(?:echo|printf|print|code|write-host|write-output|curl|python|node|powershell|pwsh|cmd|gradle|const|let|var|return|import|from|function|def|class|set|call|rem)\b)/i.test(suffix[1].trimStart());
  const match = prefix || (natural ? [suffix[0], suffix[2], suffix[1]] : null);
  if (!match) return { text: input, mode: pending };
  const command = match[1].toLowerCase(), rest = match[2] || "";
  if (command === "help") return { text: "", mode: pending, notice: "/fast · schnelle nächste Antwort; /fastdai · nächster Projektauftrag gebündelt; /normal · zurücksetzen; /Bild <Beschreibung>; /video <Beschreibung>; /plan <Aufgabe>; /review <Aufgabe>; /status" };
  if (command === "status") return { text: "", mode: pending, notice: "Status wird angezeigt", status: true };
  if (["fast", "fastdai", "normal"].includes(command)) return { text: rest, mode: command as SpeedMode, notice: command === "normal" ? "Standard angewendet" : `${command === "fast" ? "Schnellmodus" : "Schnellprojektmodus"} angewendet · nur nächster Auftrag` };
  return { text: (command === "plan" ? "Erstelle einen vollständigen Projektplan. Noch keine Dateien ändern. Aufgabe: " : "Prüfe das Projekt anhand echter Dateien, berichte Fehler und Tests. Noch keine Dateien ändern. Auftrag: ") + rest, mode: pending };
}
