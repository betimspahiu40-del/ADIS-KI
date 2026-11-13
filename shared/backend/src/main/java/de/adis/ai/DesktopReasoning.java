package de.adis.ai;

import java.util.*;

/** UI effort is a requested profile; native controls remain model-specific. */
final class DesktopReasoning {
    private DesktopReasoning(){}
    static String validate(Object value){
        if(!(value instanceof String level)||!Set.of("light","medium","high","ultra").contains(level))throw new IllegalArgumentException("Reasoning: light, medium, high oder ultra erwartet");
        return level;
    }
    static Map<String,Object> profile(String model,String level,Map<String,Object> metadata){
        validate(level);
        String instruction=switch(level){case "light"->"Antworte direkt und knapp. Plane nur das Nötige, nutze echte Werkzeuge und prüfe Ergebnisse weiterhin sorgfältig.";case "high"->"Prüfe Annahmen und wichtige Fehlerfälle gründlich, arbeite dann mit konkreten Werkzeugschritten weiter.";case "ultra"->"Prüfe den Plan und schwierige Fehlerfälle besonders gründlich. Arbeite in überprüfbaren Teilaufgaben mit echten Werkzeugen, statt endlos nur zu planen.";default->"Plane zielgerichtet und arbeite in kleinen überprüfbaren Werkzeugschritten weiter.";};
        var thinking=metadata.get("thinking") instanceof Map<?,?>?Json.map(metadata.get("thinking")):Json.obj();
        var values=Json.list(thinking.get("values"));Object nativeThink=null;String mode="budget-only";
        if(level.equals("light")){
            if(values.contains("low"))nativeThink="low";
            else if(values.contains(Boolean.FALSE))nativeThink=Boolean.FALSE;
            else if(values.contains("medium"))nativeThink="medium";
            else if(values.contains(Boolean.TRUE))nativeThink=Boolean.TRUE;
            else if(model.toLowerCase(Locale.ROOT).startsWith("qwen3"))nativeThink=Boolean.FALSE;
            mode="direct-and-instructions";
        }
        else if(values.contains(level)){nativeThink=level;mode="native-level";}
        else if(values.contains(level.equals("medium")?"medium":"high")){nativeThink=level.equals("medium")?"medium":"high";mode="native-level-mapped";}
        else if(values.contains(Boolean.TRUE)){nativeThink=true;mode="toggle-and-instructions";}
        else if(values.equals(List.of(Boolean.FALSE))){nativeThink=false;mode="no-native-thinking";}
        else if(model.toLowerCase(Locale.ROOT).startsWith("qwen3")){nativeThink=true;mode="toggle-and-instructions";}
        return Json.obj("requested",level,"nativeThink",nativeThink,"mode",mode,"maxOutputTokens",-1,"instruction",instruction,
            "note",mode.equals("toggle-and-instructions")?"Dieses Modell hat einen Thinking-Schalter. Profile steuern die Arbeitsweise per Anweisung; es gibt kein festes App-Ausgabetokenlimit und keine drei nativen Modellstufen.":mode.equals("no-native-thinking")?"Das Modell meldet keine Thinking-Unterstützung. Kein festes App-Ausgabetokenlimit.":"Nur unterstützte Thinking-Werte; kein festes App-Ausgabetokenlimit.");
    }
}
