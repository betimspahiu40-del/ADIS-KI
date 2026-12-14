package de.adis.ai;
import java.util.*;
/** Request-scoped speed; permissions, context and validation remain unchanged. */
final class ChatProfile {
    static String speed(Object value){String s=value instanceof String?(String)value:"normal";if(!Set.of("normal","fast","fastdai").contains(s))throw new IllegalArgumentException("Unbekannter Schnellmodus");return s;}
    static String apply(String text,Map<String,Object> body,Map<String,Object> config){
        String mode=speed(body.get("speedMode"));String trimmed=text.strip();
        var prefix=java.util.regex.Pattern.compile("(?is)^/(fastdai|fast|normal)(?:\\s+([\\s\\S]*))?$").matcher(trimmed);
        var suffix=java.util.regex.Pattern.compile("(?is)^([\\s\\S]*\\S)\\s+/(fastdai|fast|normal)\\s*$").matcher(trimmed);
        if(prefix.matches()){mode=prefix.group(1).toLowerCase(Locale.ROOT);text=prefix.group(2)==null?"":prefix.group(2);}
        else if(suffix.matches()&&naturalCommandSuffix(suffix.group(1))){mode=suffix.group(2).toLowerCase(Locale.ROOT);text=suffix.group(1);}
        String level=DesktopReasoning.validate(body.getOrDefault("reasoningLevel",body.getOrDefault("desktopReasoning",config.getOrDefault("reasoningLevel","medium"))));
        if(!mode.equals("normal"))level="light";
        config.put("reasoningLevel",level);config.put("speedMode",mode);config.put("fileBatchSize",mode.equals("fastdai")?4:2);
        if(config.containsKey("desktopReasoning"))config.put("desktopReasoning",level);
        return text;
    }
    private static boolean naturalCommandSuffix(String text){return !text.contains("`")&&!java.util.regex.Pattern.compile("(?is)^(?:[$>{}]|(?:echo|printf|print|code|write-host|write-output|curl|python|node|powershell|pwsh|cmd|gradle|const|let|var|return|import|from|function|def|class|set|call|rem)\\b)").matcher(text.stripLeading()).find();}
    static Map<String,Object> snapshot(Map<String,Object> config){return Json.obj("speedMode",speed(config.get("speedMode")),"reasoningLevel",config.get("reasoningLevel"),"fileBatchSize",Json.integer(config,"fileBatchSize",2));}
    static String instruction(Map<String,Object> config){
        String mode=speed(config.get("speedMode"));int batch=Json.integer(config,"fileBatchSize",2);
        return "\nArbeitsprofil: "+DesktopReasoning.profile("",Json.str(config,"reasoningLevel","medium"),Json.obj()).get("instruction")
            +" Zusammengehörige, unabhängige Dateiänderungen möglichst in Gruppen von "+batch+" Dateien erledigen (files_create_batch bzw. desktop_tool file.writeBatch). Keine überflüssigen Dateien erfinden; bei Abhängigkeiten erst das echte Ergebnis abwarten. Bei Sandbox-Projekten mehrere Quelldateien in einem geprüften Build-Skript anlegen. Große Nutzerprojekte in vollständige überprüfbare Meilensteine aufteilen; Anforderungen nicht heimlich auf eine Demo reduzieren."
            +(mode.equals("normal")?"":" Schnellmodus nur für diesen Auftrag: kurz planen, unmittelbar passende Werkzeuge nutzen, Zwischenprosa knapp halten. Validierung, Tests, bestehende Freigaben und Fehlerkorrektur gelten unverändert. Keine feste Beschleunigung oder Fehlerfreiheit behaupten.");
    }
}
