export type SpeedMode = "normal" | "fast" | "fastdai";
export function chatCommand(input: string, pending: SpeedMode = "normal") {
  const match = input.trim().match(/^\/(fastdai|fast|normal|help|plan|review|status)(?:\s+([\s\S]*))?$/);
  if (!match) return { text: input, mode: pending };
  const [, command, rest = ""] = match;
  if (command === "help") return { text: "", mode: pending, notice: "/fast · schnelle nächste Antwort; /fastdai · nächster Projektauftrag gebündelt; /normal · zurücksetzen; /plan <Aufgabe>; /review <Aufgabe>; /status" };
  if (command === "status") return { text: "", mode: pending, notice: "Status wird angezeigt", status: true };
  if (["fast", "fastdai", "normal"].includes(command)) return { text: rest, mode: command as SpeedMode, notice: command === "normal" ? "Standard angewendet" : `${command === "fast" ? "Schnellmodus" : "Schnellprojektmodus"} angewendet · nur nächster Auftrag` };
  return { text: (command === "plan" ? "Erstelle einen vollständigen Projektplan. Noch keine Dateien ändern. Aufgabe: " : "Prüfe das Projekt anhand echter Dateien, berichte Fehler und Tests. Noch keine Dateien ändern. Auftrag: ") + rest, mode: pending };
}
