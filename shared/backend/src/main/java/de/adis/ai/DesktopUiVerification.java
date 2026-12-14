package de.adis.ai;

import java.util.*;
import java.util.regex.Pattern;

/** Evidence for the requested input and the model's assessment of a later frame. */
final class DesktopUiVerification {
    private static final Pattern INPUT = Pattern.compile("(?iu)\\b(klick\\w*|click\\w*|tipp\\w*|type|scroll\\w*|zieh\\w*|beweg\\w*|schieb\\w*|drück\\w*)\\b");
    private static final Pattern TARGET = Pattern.compile("(?iu)\\b(maus(?:\\s*zeiger)?|cursor|taskleiste|bildschirm|fenster|links\\s*klick|rechts\\s*klick|schaltfläche|taste|tastatur|button|windows\\s*[- ]?icon)\\b");
    private static final Pattern DRAW_PAINT = Pattern.compile("(?iu)(?:^|\\b(?:und|dann|danach|bitte)\\s+)(?:zeichne|male|draw|sketch)\\b(?![^.!?]*\\b(?:nicht|nichts|kein(?:e|en)?)\\b)");
    private static final Pattern DIRECT_INPUT = Pattern.compile(
            "(?iu)(?:^|[.!?]\\s+|\\b(?:und|dann|danach|anschließend|bitte|kannst du)\\s+)"
            +"(klick(?:e|en)?|click|tipp(?:e|en)?|type|scroll(?:e|en)?|zieh(?:e|en)?|beweg(?:e|en)?|schieb(?:e|en)?|drück(?:e|en)?)"
            +"\\s+(?:(?:bitte|mal|danach|anschließend|jetzt)\\s+)*(?:auf|an|in|den|die|das|mit|mein\\w*|on|the)\\b");
    private final String expected;
    private final boolean paint;
    private final boolean motif;
    private int confirmedStrokes;
    private Map<String,Object> canvas = Map.of();
    private final Set<String> issued = new HashSet<>();
    private boolean inputSent;
    private boolean beforeFrame;
    private boolean afterFrame;
    private boolean framePresented;
    private boolean verified;
    private boolean denied;
    private int failedInputs;
    private String failure = "";

    private DesktopUiVerification(String expected,boolean paint,boolean motif) {
        this.expected=expected;
        this.paint=paint;
        this.motif=motif;
    }

    boolean paint() { return paint; }

    static DesktopUiVerification forRequest(String request) {
        String text = request.strip();
        if (text.matches("(?isu)^(?:was|warum|wie|erklär\\w*|beschreib\\w*|schreib\\w*|zeig\\w*|merk\\w*).*$")) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.matches("(?s).*\\b(?:paint|mspaint)\\b.*")
                && DRAW_PAINT.matcher(text).find())
            return new DesktopUiVerification("mouse.drag",true,
                    lower.matches("(?s).*\\b(etwas|was|motiv|bild|landschaft|haus|stern|dreieck|viereck|quadrat|rechteck|rakete|something|picture)\\b.*")
                    && !lower.matches("(?s).*\\b(strich|linie|line|stroke|einzig\\w*)\\b.*"));
        if (!INPUT.matcher(text).find() || !TARGET.matcher(text).find()) return null;
        if (DesktopBridge.fileTask(text)) {
            var input = DIRECT_INPUT.matcher(text);
            if (!input.find()) return null;
            lower = input.group(1).toLowerCase(Locale.ROOT);
        }
        String expected = lower.matches("(?s).*(klick|click).*") ? "mouse.click"
                : lower.contains("scroll") ? "mouse.scroll"
                : lower.matches("(?s).*(zieh|drag).*") ? "mouse.drag"
                : lower.matches("(?s).*(tipp|type).*") ? "keyboard.type"
                : lower.contains("drück") ? "keyboard.shortcut" : "mouse.move";
        return new DesktopUiVerification(expected,false,false);
    }

    void canvas(Map<String,Object> value) { canvas = new LinkedHashMap<>(value); }
    List<Map<String,Object>> plan(Object input) {
        if (!paint) throw new IllegalArgumentException("Keine Paint-Zeichnung angefordert.");
        var commands = PaintPath.plan(input,canvas);
        for (var segment:commands) if (issued.contains("stroke:"+PaintPath.key(segment)))
            throw new IllegalArgumentException("Diese Strecke wurde bereits angesteuert. Nur neue Strecken ergänzen.");
        return commands;
    }

    static boolean isInput(String action) {
        return action.startsWith("mouse.") || action.startsWith("keyboard.");
    }

    boolean maySend(String action, Map<String,Object> args) {
        if (paint && !Set.of("screenshot.capture","ui.inspect","mouse.move","mouse.drag").contains(action)) {
            failure = "Für diesen Auftrag ist das geöffnete Paint-Fenster das Ziel.";
            return false;
        }
        if (!isInput(action)) return true;
        if (!beforeFrame) { failure = "Eine aktuelle Aufnahme des freigegebenen Ziels fehlt."; return false; }
        if (!paint && issued.size() >= 10) { failure = "Die Eingabe konnte nach mehreren Versuchen nicht überprüft werden."; return false; }
        String key = paint && action.equals("mouse.drag") ? "stroke:"+PaintPath.key(args) : action+"\n"+Json.write(args);
        if (!issued.add(key)) {
            failure = "Der unveränderte Eingabeversuch wurde nicht wiederholt. Prüfe die neue Aufnahme und korrigiere das Ziel.";
            return false;
        }
        return true;
    }

    void observe(String action, Map<String,Object> receipt, boolean frame) {
        if (!Json.bool(receipt,"ok",false)) {
            if (paint && isInput(action)) { verified=false; afterFrame=false; framePresented=false; }
            if (isInput(action) || action.equals("screenshot.capture") || action.startsWith("computer.")) {
                failure = DesktopIntent.failure(receipt);
                denied = failure.equals("Abgelehnt") || failure.equals("Vom Nutzer abgelehnt");
            }
            if(paint&&!action.equals("screenshot.capture"))failedInputs++;
            return;
        }
        if (isInput(action)) {
            failedInputs=0;
            if (paint && action.equals("mouse.drag") && frame) confirmedStrokes++;
            inputSent |= expected.equals(action);
            afterFrame = inputSent && frame;
            framePresented = false;
            beforeFrame = frame;
            verified = false;
        } else if (action.equals("screenshot.capture") && frame) {
            beforeFrame = true;
            if (inputSent) { afterFrame = true; framePresented = false; }
        }
    }

    void presentFrame() { framePresented = afterFrame; }

    Map<String,Object> confirm(Map<String,Object> args) {
        if (!inputSent || !framePresented) return Json.obj("ok",false,"error",
                "Echte Eingabe "+expected+" und anschließende Aufnahme erforderlich.");
        if (paint && (confirmedStrokes == 0 || motif && confirmedStrokes < 3)) {
            failure="Die Aufnahme bestätigt noch kein vollständiges Motiv. Ergänze die fehlenden Konturen mit paint_path.";
            return Json.obj("ok",false,"verified",false,"confirmedStrokes",confirmedStrokes,"error",failure);
        }
        if (!Json.bool(args,"goalReached",false)) {
            failure = "Die neue Aufnahme bestätigt den gewünschten Zustand noch nicht.";
            return Json.obj("ok",true,"verified",false,"next","Sichtbare Ursache und aktuelle Zielkoordinaten prüfen. Bei korrigierbarem Ziel gezielt erneut versuchen.");
        }
        verified = true;
        return Json.obj("ok",true,"verified",true);
    }

    boolean verified() { return verified; }
    boolean denied() { return denied; }
    boolean stalled() { return paint&&failedInputs>=3; }
    boolean inputSent() { return inputSent; }
    String failure() {
        if (!failure.isBlank()) return failure;
        if (!inputSent) return "Die angeforderte Eingabe wurde nicht ausgeführt.";
        return "Die Eingabe wurde gesendet. Der gewünschte Zustand wurde im Screenshot noch nicht bestätigt.";
    }
    String instruction() {
        if(paint)return "Paint wird vor deiner Antwort geöffnet und sein freigegebenes Fenster aufgenommen. "
                +(motif?"Entwirf ein erkennbares Motiv nach dem Auftrag. Bei freier Wahl bestimme das Motiv selbst. Ein einzelner Strich genügt nicht. Zeichne die Kontur direkt mit paint_path und mehreren Punkten {x,y}, dann nötige Details. "
                        :"Verwende paint_stroke mit x, y, x2 und y2 für einen einzelnen Strich oder paint_path für verbundene Linien. ")
                +"Alle Punkte in Pixeln der sichtbaren Leinwand in der Aufnahme. "
                +"Plane Striche nach dem Nutzerwunsch. Die Folgeaufnahme zeigt das tatsächliche Ergebnis. Prüfe sie mit desktop_verify, sobald die Zeichnung dem Auftrag entspricht. "
                +"Verwende paint_frame nur bei fehlender oder veralteter Aufnahme. Keine Taskleiste und kein Startmenü.";
        return "Dieser Auftrag erfordert "+expected+" und eine Sichtprüfung im danach entstandenen Screenshot. "
                +"Fordere zuerst echte Bildschirmfreigabe und Aufnahme an. Verwende danach das passende Desktop-Werkzeug. "
                +"Prüfe die Folgeaufnahme anhand des Nutzerziels und rufe desktop_verify auf. "
                +"Bei falschem Ziel neu beobachten und eine geänderte Eingabe versuchen. Bestätige ausschließlich den sichtbar festgestellten Zustand.";
    }
    static Map<String,Object> paintStrokeDefinition(){
        var pixel=Json.obj("type","integer","minimum",0);
        return Json.obj("type","function","function",Json.obj("name","paint_stroke","description","Zieht einen durchgehenden Strich mit der Maus im freigegebenen Paint-Fenster. x/y sind Start und x2/y2 Ende in Pixeln der Aufnahme.",
                "parameters",Json.obj("type","object","properties",Json.obj("x",pixel,"y",pixel,"x2",pixel,"y2",pixel),"required",List.of("x","y","x2","y2"),"additionalProperties",false)));
    }
    static Map<String,Object> paintFrameDefinition(){
        return Json.obj("type","function","function",Json.obj("name","paint_frame","description","Erfasst die aktuelle Ansicht des freigegebenen Paint-Fensters.","parameters",ToolRegistry.schema()));
    }
    static Map<String,Object> definition() {
        return Json.obj("type","function","function",Json.obj("name","desktop_verify",
                "description","Vergleicht den neuesten Screenshot nach einer ausgeführten Desktop-Eingabe mit dem Nutzerziel. Bei Nichterfolg goalReached=false; danach Ursache und verbessertes Ziel prüfen.",
                "parameters",Json.obj("type","object","properties",Json.obj("goalReached",Json.obj("type","boolean"),
                        "finding",Json.obj("type","string","maxLength",400)),
                        "required",List.of("goalReached","finding"),"additionalProperties",false)));
    }
}
