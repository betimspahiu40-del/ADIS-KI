package de.adis.ai;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shared speech presets. Custom settings are kept when switching presets. */
final class VoicePreferences {
    private static final Set<String> PRESETS = Set.of("male", "female", "friendly", "calm", "angry", "custom");
    private static final Set<String> TONES = Set.of("neutral", "friendly", "calm", "angry");
    static final List<Object> OPTIONS = List.of(
        Json.obj("id","male","label","Thorsten · Klar"),
        Json.obj("id","female","label","Kerstin · Klar"),
        Json.obj("id","friendly","label","Thorsten · Freundlich"),
        Json.obj("id","calm","label","Thorsten · Ruhig"),
        Json.obj("id","angry","label","Thorsten · Verärgert")
    );

    static Map<String,Object> defaults() {
        return Json.obj("preset","male","base","male","tone","neutral",
            "pitch",0,"speed",0.96,"volume",1.0,"emphasis",1.0);
    }

    static Map<String,Object> validate(Map<String,Object> value) {
        for (String key : value.keySet())
            if (!defaults().containsKey(key)) throw new IllegalArgumentException("Unbekannte Stimmeinstellung: "+key);
        String preset = choice(value,"preset",PRESETS);
        String base = choice(value,"base",Set.of("male","female"));
        String tone = choice(value,"tone",TONES);
        if (base.equals("female") && !tone.equals("neutral"))
            throw new IllegalArgumentException("Kerstin unterstützt die klare Betonung. Weitere Betonungen gibt es bei Thorsten.");
        return Json.obj("preset",preset,"base",base,"tone",tone,
            "pitch",number(value,"pitch",-4,4),"speed",number(value,"speed",.8,1.2),
            "volume",number(value,"volume",.65,1.25),"emphasis",number(value,"emphasis",.7,1.3));
    }

    private static String choice(Map<String,Object> value,String key,Set<String> choices) {
        Object selected = value.get(key);
        if (!(selected instanceof String id) || !choices.contains(id))
            throw new IllegalArgumentException("Ungültige Stimmeinstellung: "+key);
        return id;
    }

    private static double number(Map<String,Object> value,String key,double min,double max) {
        if (!(value.get(key) instanceof Number selected) || !Double.isFinite(selected.doubleValue())
            || selected.doubleValue()<min || selected.doubleValue()>max)
            throw new IllegalArgumentException("Stimmeinstellung außerhalb des Bereichs: "+key);
        return selected.doubleValue();
    }
}
