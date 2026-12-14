package de.adis.ai;
import java.util.*;

/** Shared, persisted user choices. Output resolution is distinct from native diffusion resolution. */
final class MediaPreferences {
    static Map<String,Object> defaults(){return Json.obj("imageResolution","4k","videoResolution","1080p","videoSeconds",10,"videoFps",24,"quality","balanced","sound",true,"narration",true);}
    static Map<String,Object> merge(Object current,Object patch){
        var result=defaults();
        if(current!=null){if(!(current instanceof Map<?,?>))throw new IllegalArgumentException("Medieneinstellungen: Objekt erwartet");for(var e:Json.map(current).entrySet())if(result.containsKey(e.getKey()))result.put(e.getKey(),e.getValue());}
        if(patch!=null){if(!(patch instanceof Map<?,?>))throw new IllegalArgumentException("Medieneinstellungen: Objekt erwartet");for(var e:Json.map(patch).entrySet()){if(!result.containsKey(e.getKey()))throw new IllegalArgumentException("Unbekannte Medieneinstellung: "+e.getKey());result.put(e.getKey(),e.getValue());}}
        choice(result,"imageResolution",Set.of("1024","2048","4k","4k-square"));choice(result,"videoResolution",Set.of("native","720p","1080p","4k"));choice(result,"quality",Set.of("balanced","high"));
        integer(result,"videoSeconds",2,30);integer(result,"videoFps",4,30);if(!Set.of(4,8,12,24,30).contains(Json.integer(result,"videoFps",24)))throw new IllegalArgumentException("Videobildrate: 4, 8, 12, 24 oder 30 wählen");
        for(String k:List.of("sound","narration"))if(!(result.get(k) instanceof Boolean))throw new IllegalArgumentException("Medienschalter erwartet: "+k);
        return result;
    }
    private static void choice(Map<String,Object> m,String k,Set<String> allowed){if(!(m.get(k) instanceof String s)||!allowed.contains(s))throw new IllegalArgumentException("Ungültige Medieneinstellung: "+k);}
    private static void integer(Map<String,Object> m,String k,int min,int max){if(!(m.get(k) instanceof Number n)||!Double.isFinite(n.doubleValue())||n.doubleValue()!=n.intValue()||n.intValue()<min||n.intValue()>max)throw new IllegalArgumentException(k+": Ganzzahl "+min+"–"+max+" erwartet");}
    record Render(int nativeWidth,int nativeHeight,int width,int height,int frames,int sourceFps,int fps,int seconds,int steps,boolean sound,boolean narration){}
    static Render render(String kind,Map<String,Object> raw){var p=merge(null,raw);int seconds=Json.integer(p,"videoSeconds",10),steps=p.get("quality").equals("high")?30:20;
        if(kind.equals("image")){String r=Json.str(p,"imageResolution","4k");int w=switch(r){case "1024"->1024;case "2048"->2048;case "4k-square"->4096;default->3840;};int h=r.equals("4k")?2160:w;return new Render(512,r.equals("4k")?288:512,w,h,0,4,4,seconds,steps,false,false);}
        String r=Json.str(p,"videoResolution","1080p");int w=switch(r){case "native"->576;case "720p"->1280;case "4k"->3840;default->1920;};int h=switch(r){case "native"->320;case "720p"->720;case "4k"->2160;default->1080;};return new Render(576,320,w,h,seconds*4,4,Json.integer(p,"videoFps",24),seconds,steps,Json.bool(p,"sound",true),Json.bool(p,"narration",true));
    }
}
