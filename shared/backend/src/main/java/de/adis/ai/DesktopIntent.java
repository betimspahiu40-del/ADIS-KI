package de.adis.ai;

import java.util.*;
import java.util.regex.Pattern;

/** Direct requests whose arguments are known without interpreting model output. */
record DesktopIntent(String action, Map<String,Object> arguments, String activity) {
    private static final Pattern MOVE = Pattern.compile("(?iu)^(?:bewege?|schieb(?:e)?|bewegst du) (?:doch |bitte |mal )*(?:mein(?:en?)? |den |die )?(?:maus\\s*zeiger|cursor|maus) (?:mal |bitte |ganz |nach |bis |ans? )*(unten|oben|links|rechts)(?: (?:bitte|am bildschirmrand))?[.!?]*$");
    private static final Pattern CLICK_START = Pattern.compile("(?iu)^(?:dann )?(?:klick(?:e)? (?:bitte |mal )*(?:links )?(?:auf |bei )?(?:das |den |die )?(?:windows[- ]?(?:icon|symbol)|start[- ]?(?:schaltfläche|symbol|button))(?: (?:in |auf |bei )der taskleiste)?|bewege? (?:mal |bitte )*(?:mein(?:en?)? |den )?(?:maus\\s*zeiger|cursor) (?:mal |bitte )*(?:bei |auf |zu )?(?:das |den |dem )?(?:windows[- ]?(?:icon|symbol)|start[- ]?(?:schaltfläche|symbol|button))(?: (?:wo )?(?:bei|in|auf) der taskleiste(?: ist)?)?(?: und| dann) (?:mach(?:e)? )?(?:dann |bitte |mal )*(?:links\\s*klick|klick(?:e)? links))[.!?]*$");
    private static final Pattern SHARE = Pattern.compile("(?iu)^(?:(?:starte?|aktiviere?|öffne|fordere) (?:doch |mal |bitte )*(?:die )?(?:bildschirm\\s*freigabe|computer use)(?: an)?|gib (?:doch |bitte |mal )*(?:mein(?:en)? |den )?bildschirm frei)[.!?]*$");
    private static final Pattern FOLDER = Pattern.compile("(?iu)^öffne (?:doch |bitte |mal )*(?:den? |meinen? )?(?:aktuellen? )?(?:projektordner|workspace)(?: (?:im explorer|auf meinem laptop))?[.!?]*$");
    private static final Pattern RETRY = Pattern.compile("(?iu)^(?:versuch(?:e)? (?:es |das |mal |bitte )*(?:noch ?mal|erneut)|mach(?:e)? (?:es |das )?(?:doch |bitte |mal )*selb(?:er|st))[.!?]*$");
    private static final Pattern SCRIPT = Pattern.compile("(?isu)^(?:führ(?:e)?|starte) (?:bitte |mal |doch )*(?:(?:dieses|das|den|folgenden|folgendes) )?(?:(?:power\\s*shell|cmd)[- ]?)?(?:skript|script|befehl) *(?:aus)?[ :]*\\R+```(powershell|pwsh|ps1|cmd|bat) *\\R(.+?)\\R```(?:\\s*aus[.!]?)?$");
    private static final Pattern SHELL_REQUEST = Pattern.compile("(?iu)^(?:führ(?:e)?|starte|run|execute|teste)\\b[^.?!\\r\\n]{0,250}\\b(?:skript|script|befehl)\\w*(?:[^?]{0,250})$");

    static DesktopIntent parse(String request, List<Object> history) {
        var direct = direct(request);
        if (direct != null) return direct;
        if (!RETRY.matcher(request.strip()).matches()) return null;
        // A retry can reuse a harmless pointer/consent request, never a script.
        boolean latest = true;
        for (int i = history.size() - 1; i >= 0; i--) {
            var message = Json.map(history.get(i));
            if (!"user".equals(message.get("role"))) continue;
            if (latest) { latest = false; continue; }
            String previous = Json.str(message, "content", "").strip();
            if (RETRY.matcher(previous).matches()) continue;
            var earlier = direct(previous);
            return earlier != null && Set.of("computer.movePointer", "computer.share").contains(earlier.action()) ? earlier : null;
        }
        return null;
    }

    private static DesktopIntent direct(String request) {
        String value = request.strip();
        if (CLICK_START.matcher(value).matches() || value.matches("(?iu)^öffne (?:mal |bitte )*(?:das )?(?:windows[- ]?)?startmenü[.!?]*$"))
            return new DesktopIntent("computer.clickStart", Json.obj(), "Ich suche das Windows-Symbol, klicke und prüfe das Startmenü …");
        var move = MOVE.matcher(value);
        if (move.matches()) return new DesktopIntent("computer.movePointer",
                Json.obj("direction", move.group(1).toLowerCase(Locale.ROOT)), "Ich bewege den Mauszeiger und prüfe seine Position …");
        if (SHARE.matcher(value).matches()) return new DesktopIntent("computer.share", Json.obj(), "Ich öffne die sichtbare Bildschirmfreigabe …");
        if (FOLDER.matcher(value).matches()) return new DesktopIntent("workspace.open", Json.obj(), "Ich öffne den Projektordner im Explorer …");
        var script = SCRIPT.matcher(value);
        if (script.matches() && !script.group(2).contains("```")) {
            String language = Set.of("cmd","bat").contains(script.group(1).toLowerCase(Locale.ROOT)) ? "cmd" : "powershell";
            return new DesktopIntent("shell.exec", Json.obj("shell", language, "script", script.group(2), "timeoutSeconds",120), "Ich führe das angegebene Skript im Projekt aus …");
        }
        return null;
    }

    static boolean requiresShell(String request) {
        return SHELL_REQUEST.matcher(request.strip()).matches()
                && !request.matches("(?isu).*\\b(?:mcp|sandbox|container|termux|shizuku)\\b.*");
    }

    static Map<String,Object> payload(Map<String,Object> reply) {
        try { return Json.map(Json.map(Json.read(Json.str(reply,"output",""))).get("result")); }
        catch (IllegalArgumentException ignored) { return Json.obj(); }
    }

    static String failure(Map<String,Object> reply) {
        String output = Json.str(reply,"output","");
        if (output.startsWith("{")) {
            try { output = Json.str(Json.map(Json.read(output)),"error","Windows hat die Aktion nicht bestätigt."); }
            catch (IllegalArgumentException ignored) { output = ""; }
        }
        return output.isBlank() ? "Windows hat die Aktion nicht bestätigt." : PhoneConnect.clip(output,1000);
    }
}
