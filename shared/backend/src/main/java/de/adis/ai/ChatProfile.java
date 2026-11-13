package de.adis.ai;
import java.util.*;
/** Request-scoped speed; permissions, context and validation remain unchanged. */
final class ChatProfile {
    static String speed(Object value){String s=value instanceof String?(String)value:"normal";if(!Set.of("normal","fast","fastdai").contains(s))throw new IllegalArgumentException("Unbekannter Schnellmodus");return s;}
    static String apply(String text,Map<String,Object> body,Map<String,Object> config){
        String mode=speed(body.get("speedMode"));String trimmed=text.stripLeading();
        for(String command:List.of("/fastdai","/fast"))if(trimmed.equals(command)||trimmed.startsWith(command+" ")||trimmed.startsWith(command+"\n")){mode=command.substring(1);text=trimmed.substring(command.length()).stripLeading();break;}
        String level=DesktopReasoning.validate(body.getOrDefault("reasoningLevel",body.getOrDefault("desktopReasoning",config.getOrDefault("reasoningLevel","medium"))));
        if(!mode.equals("normal"))level="light";
        config.put("reasoningLevel",level);config.put("speedMode",mode);config.put("fileBatchSize",mode.equals("fastdai")?4:2);
        if(config.containsKey("desktopReasoning"))config.put("desktopReasoning",level);
        return text;
    }
    static String instruction(Map<String,Object> config){
        String mode=speed(config.get("speedMode"));int batch=Json.integer(config,"fileBatchSize",2);
        return "\nArbeitsprofil: "+DesktopReasoning.profile("",Json.str(config,"reasoningLevel","medium"),Json.obj()).get("instruction")
            +" Zusammengehörige, unabhängige Dateiänderungen möglichst in Gruppen von "+batch+" Dateien erledigen (files_create_batch bzw. desktop_tool file.writeBatch). Keine überflüssigen Dateien erfinden; bei Abhängigkeiten erst das echte Ergebnis abwarten. Bei Sandbox-Projekten mehrere Quelldateien in einem geprüften Build-Skript anlegen. Große Nutzerprojekte in vollständige überprüfbare Meilensteine aufteilen; Anforderungen nicht heimlich auf eine Demo reduzieren."
            +(mode.equals("normal")?"":" Schnellmodus nur für diesen Auftrag: kurz planen, unmittelbar passende Werkzeuge nutzen, Zwischenprosa knapp halten. Validierung, Tests, bestehende Freigaben und Fehlerkorrektur gelten unverändert. Keine feste Beschleunigung oder Fehlerfreiheit behaupten.");
    }
}
