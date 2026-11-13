package de.adis.ai;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Volatile, token-bound phone sessions. Every command waits for approval on the phone. */
public final class DeviceBridge {
    private static final class Session {
        final String owner;final long expires=System.currentTimeMillis()+30*60_000;
        volatile long seen=System.currentTimeMillis();volatile Command pending;
        Session(String owner){this.owner=owner;}
    }
    private record Command(String id,Map<String,Object> args,CompletableFuture<Map<String,Object>> result){}
    private final Map<String,Session> sessions=new ConcurrentHashMap<>();
    public static Map<String,Object> definition(){
        var props=Json.obj("action",Json.obj("type","string","enum",List.of("observe","tap","swipe","type","back","home","recents","apps","launch","install_apk","shizuku","termux")),
            "text",Json.obj("type","string","description","Text oder wirklich benötigtes Shizuku-Shellskript; Echo allein erledigt keine Bedienaufgabe"),"target",Json.obj("type","string","description","App-Name oder Paketname für launch, Workspace-APK-Dateiname für install_apk oder Knoten-ID für type/tap"),
            "via",Json.obj("type","string","enum",List.of("app","shizuku","termux"),"description","Optionaler Startweg für launch. Standard app; auf Wunsch shizuku oder termux."),
            "x",Json.obj("type","integer"),"y",Json.obj("type","integer"),"x2",Json.obj("type","integer"),"y2",Json.obj("type","integer"),"durationMs",Json.obj("type","integer"),
            "scripts",Json.obj("type","array","items",Json.obj("type","string"),"description","Bis acht Termux-Bash-Skripte, nacheinander; Abbruch beim ersten Fehler"));
        return Json.obj("type","function","function",Json.obj("name","phone_action","description","Steuert das ausdrücklich verbundene Android-Gerät nach sichtbarer Freigabe. apps listet startbare Apps. Zum Öffnen sofort launch mit target=App-Name oder Paketname verwenden, bei Wunsch via=shizuku oder termux. Keine Beobachtung für App-Start oder reine Shellskripte nötig. observe liefert Knoten und Screenshot für nachfolgende tap/type/swipe. Niemals Zugangsdaten, Systemfreigaben, Käufe oder Nachrichtenversand automatisch bestätigen. Ein Echo ist nur eine Ausgabe und erledigt keine echte Aufgabe. Keine Cheats oder illegalen Aktionen.","parameters",Json.obj("type","object","properties",props,"required",List.of("action"),"additionalProperties",false)));
    }
    public synchronized Map<String,Object> open(String id,String owner){
        if(!id.matches("[a-fA-F0-9-]{36}"))throw new IllegalArgumentException("Ungültige Sitzung");
        sessions.entrySet().removeIf(e->e.getValue().expires<System.currentTimeMillis());
        if(sessions.containsKey(id))throw new IllegalArgumentException("Sitzung existiert bereits");
        if(sessions.size()>=4)throw new IllegalArgumentException("Zu viele Gerätesitzungen");
        var s=new Session(owner);sessions.put(id,s);return Json.obj("sessionId",id,"expires",s.expires);
    }
    private Session session(String id,String owner){
        var s=sessions.get(id);if(s==null||!s.owner.equals(owner)||s.expires<System.currentTimeMillis())throw new SecurityException("Handy-Sitzung fehlt, ist fremd oder abgelaufen");return s;
    }
    public void check(String id,String owner){var s=session(id,owner);if(System.currentTimeMillis()-s.seen>45_000)throw new SecurityException("Handy ist nicht mehr verbunden");}
    public List<Object> ownSessions(String owner){return sessions.entrySet().stream().filter(e->e.getValue().owner.equals(owner)&&e.getValue().expires>System.currentTimeMillis()).map(e->(Object)Json.obj("sessionId",e.getKey(),"expires",e.getValue().expires,"connected",System.currentTimeMillis()-e.getValue().seen<=45_000)).toList();}
    public Map<String,Object> poll(String id,String owner){var s=session(id,owner);s.seen=System.currentTimeMillis();var c=s.pending;return Json.obj("command",c==null?null:Json.obj("id",c.id,"arguments",c.args),"expires",s.expires);}
    public void close(String id,String owner){var s=session(id,owner);sessions.remove(id,s);if(s.pending!=null)s.pending.result.completeExceptionally(new CancellationException("Handy-Sitzung beendet"));}
    public void complete(String id,String owner,String commandId,Map<String,Object> result){
        var s=session(id,owner);var c=s.pending;if(c==null||!c.id.equals(commandId)||c.result.isDone())throw new SecurityException("Kein passender offener Handy-Auftrag");
        String output=Json.str(result,"output","");if(output.length()>48_000)throw new IllegalArgumentException("Handy-Ausgabe zu groß");
        var safe=Json.obj("output",output,"ok",Json.bool(result,"ok",false));
        String image=Json.str(result,"screenshot","");if(!image.isEmpty()){
            if(image.length()>2_800_000)throw new IllegalArgumentException("Screenshot zu groß");byte[] data=Base64.getDecoder().decode(image);
            if(data.length<8||!((data[0]==(byte)0xff&&data[1]==(byte)0xd8)||(data[0]==(byte)0x89&&data[1]==0x50)))throw new IllegalArgumentException("Screenshot ist kein JPEG/PNG");safe.put("screenshot",image);
        }
        c.result.complete(safe);
    }
    public Map<String,Object> execute(String id,String owner,Map<String,Object> args,AtomicBoolean cancelled)throws Exception {
        check(id,owner);validate(args);var s=session(id,owner);var command=new Command(Store.id(),new LinkedHashMap<>(args),new CompletableFuture<>());
        synchronized(s){if(s.pending!=null)throw new IllegalArgumentException("Ein Handy-Auftrag läuft bereits");s.pending=command;}
        try{long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(15);
            while(true){if(cancelled.get()||System.nanoTime()>deadline)throw new CancellationException("Handy-Auftrag abgebrochen oder Zeitlimit");check(id,owner);try{return command.result.get(250,TimeUnit.MILLISECONDS);}catch(TimeoutException ignored){}}
        }finally{synchronized(s){if(s.pending==command)s.pending=null;}}
    }
    static void validate(Map<String,Object> args){
        ToolRegistry.validate(Json.map(Json.map(definition().get("function")).get("parameters")),args,0);
        String action=Json.str(args,"action","");if(Json.str(args,"text","").length()>20_000)throw new IllegalArgumentException("Skript/Text maximal 20.000 Zeichen");
        var scripts=Json.list(args.get("scripts"));if(action.equals("termux")&&(scripts.isEmpty()||scripts.size()>8))throw new IllegalArgumentException("Ein bis acht Termux-Skripte erforderlich");
        for(Object script:scripts)if(!(script instanceof String text)||text.isBlank()||text.length()>20_000)throw new IllegalArgumentException("Ungültiges Termux-Skript");
        if(action.equals("shizuku")&&Json.str(args,"text","").isBlank())throw new IllegalArgumentException("Shizuku-Skript fehlt");
        if(action.equals("launch")&&(Json.str(args,"target","").isBlank()||Json.str(args,"target","").length()>120||Json.str(args,"target","").contains("/")||Json.str(args,"target","").contains("\\")||Json.str(args,"target","").chars().anyMatch(Character::isISOControl)))throw new IllegalArgumentException("App-Name oder Paketname erforderlich; keine Dateipfade");
        if(action.equals("install_apk")){String name=Json.str(args,"target","");if(!name.matches("(?i)[A-Za-z0-9][A-Za-z0-9._-]{0,115}\\.apk")||name.contains(".."))throw new IllegalArgumentException("Sicherer Workspace-APK-Dateiname erforderlich");}
    }
}
