package de.adis.ai;

import java.util.*;

/** Partial updates preserve the latest prompt and preferences from other settings screens. */
public final class Settings {
    private Settings(){}
    public static Map<String,Object> defaults(){return Json.obj("model","","systemPrompt","Du bist ADIS KI. Antworte hilfreich auf Deutsch.","temperature",0.7,"num_ctx",4096,"maxSteps",0,"memoryEnabled",true,"improveModels",false,"reasoningEnabled",false,"reasoningLevel","medium");}
    public static Map<String,Object> merge(Map<String,Object> current,Map<String,Object> patch){
        var next=defaults();next.put("media",MediaPreferences.defaults());for(String key:next.keySet())if(current.containsKey(key))next.put(key,current.get(key));
        for(String key:new ArrayList<>(next.keySet()))if(patch.containsKey(key))next.put(key,patch.get(key));
        next.put("media",MediaPreferences.merge(current.get("media"),patch.get("media")));
        if(!(next.get("systemPrompt") instanceof String prompt)||prompt.length()>8000)throw new IllegalArgumentException("Systemprompt maximal 8.000 Zeichen");
        if(!(next.get("model") instanceof String model)||model.length()>200)throw new IllegalArgumentException("Ungültiger Modellname");
        if(!(next.get("temperature") instanceof Number temp)||!Double.isFinite(temp.doubleValue())||temp.doubleValue()<0||temp.doubleValue()>2)throw new IllegalArgumentException("Temperatur muss zwischen 0 und 2 liegen");
        for(String key:List.of("num_ctx","maxSteps")){Object value=next.get(key);if(!(value instanceof Number n)||n.doubleValue()!=n.intValue())throw new IllegalArgumentException("Ganzzahl erforderlich: "+key);}
        int context=((Number)next.get("num_ctx")).intValue(),steps=((Number)next.get("maxSteps")).intValue();
        if(context<512||context>16384)throw new IllegalArgumentException("Kontext außerhalb des erlaubten Bereichs");
        DesktopReasoning.validate(next.get("reasoningLevel"));
        next.put("maxSteps",0); // Legacy clients may send the old preference; it no longer stops work.
        for(String key:List.of("memoryEnabled","improveModels","reasoningEnabled"))if(!(next.get(key) instanceof Boolean))throw new IllegalArgumentException("Schalter erwartet: "+key);
        return next;
    }
}
