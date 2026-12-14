package de.adis.ai;

import java.util.*;

/** Repeated guesses must not create another project, snapshot or identical build. */
final class AndroidTurnProgress {
    private final Map<String,Object> calls=new HashMap<>();
    private String project;
    private String failure="";
    private int stagnant;
    private boolean compactionRequested;

    /** A project may already exist when a stream ends before an assistant message is saved. */
    static String continuedProject(List<Object> history, Map<String,Object> turn) {
        String own=Json.str(turn,"androidProjectBinding","");
        if(!own.isBlank())return own;
        String raw=Json.str(turn,"content","");
        String intent=raw.split("```",2)[0].toLowerCase(Locale.ROOT);
        if(intent.matches("(?s).*(separat|projektkopie|unabhängige kopie|eigenständige kopie|\\b(?:new|another|different) (?:android )?(?:app|project|copy)\\b|\\b(?:neue[snmr]?|andere[snmr]?) (?:android[ -]?)?(?:app|projekt|kopie)\\b).*"))return "";
        boolean followup=intent.matches("(?s).*\\b(?:reparier\\w*|korrigier\\w*|überarbeit\\w*|verbesser\\w*|fortsetz\\w*|weitermach\\w*|erneut|nochmal|noch mal|mach(?:e)? (?:jetzt |bitte )?weiter|selben (?:android[ -]?)?projekt|dieselbe app|continue|resume|retry|repair|fix|same (?:android )?(?:app|project)|rebuild)\\b.*");
        if(followup&&intent.matches("(?s).*(?:\\bwindows\\b|\\bexe\\b|\\bwebseite\\b|\\bwebsite\\b).*")&&!intent.matches("(?s).*(android|\\bapk\\b).*"))followup=false;
        for(int i=history.size()-2;i>=0;i--){
            var previous=Json.map(history.get(i));
            if(!"user".equals(previous.get("role")))continue;
            String binding=Json.str(previous,"androidProjectBinding","");
            boolean retry=raw.equals(Json.str(previous,"content",""))&&Objects.equals(previous.get("imageFiles"),turn.get("imageFiles"));
            return retry||followup?binding:"";
        }
        return "";
    }

    AndroidTurnProgress(String project){this.project=project;}
    boolean hasProject(){return !project.isBlank();}
    String project(){return project;}
    void bind(String id){project=id;advanced();}
    String failure(){return failure.isBlank()?"Der Projektstand hat sich nicht geändert.":failure;}
    boolean stalled(){return stagnant>=5;}
    boolean shouldCompact(){
        if(stagnant<2||compactionRequested)return false;
        compactionRequested=true;
        return true;
    }
    void repeated(){stagnant++;}
    void failed(String reason){failure=reason;stagnant++;}
    void advanced(){calls.clear();stagnant=0;failure="";compactionRequested=false;}

    Object previous(String name,Object args){
        Object result=calls.get(key(name,args));
        // Replaying a failed operation must take the same error path. In particular
        // a build diagnostic is never an approval, even when the model repeats it.
        if (result instanceof Map<?,?> m && m.containsKey("error"))
            throw new IllegalArgumentException(Json.str(Json.map(m),"error","Werkzeug fehlgeschlagen"));
        return result;
    }

    static boolean buildReady(Map<String,Object> approval){
        return !approval.containsKey("error") && "pending".equals(approval.get("status"))
                && !Json.str(approval,"id","").isBlank() && !Json.str(approval,"projectId","").isBlank()
                && !Json.str(approval,"script","").isBlank() && Json.bool(approval,"managedBuild",false);
    }
    void record(String name,Object args,Object result){calls.put(key(name,args),result);}
    private static String key(String name,Object args){return name+"\n"+Json.write(canonical(args));}
    private static Object canonical(Object value){
        if(value instanceof Map<?,?>){
            var sorted=new TreeMap<String,Object>();
            Json.map(value).forEach((key,entry)->sorted.put(key,canonical(entry)));
            return sorted;
        }
        if(value instanceof List<?> list)return list.stream().map(AndroidTurnProgress::canonical).toList();
        return value;
    }
}
