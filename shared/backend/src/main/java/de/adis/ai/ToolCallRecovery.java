package de.adis.ai;

import java.util.*;

/** Strict JSON transport fallback for an upstream native XML tool-parser failure. */
final class ToolCallRecovery {
    private ToolCallRecovery(){}
    static boolean parserFailure(Throwable error){
        for(Throwable e=error;e!=null;e=e.getCause()){
            String message=Objects.toString(e.getMessage(),"").toLowerCase(Locale.ROOT);
            if(message.contains("xml syntax error")||message.contains("qwen tool call parsing failed"))return true;
        }
        return false;
    }
    static Map<String,Object> schema(List<Object> definitions){
        var variants=new ArrayList<Object>();for(Object d:definitions){var fn=Json.map(Json.map(d).get("function"));variants.add(Json.obj("type","object","properties",Json.obj("name",Json.obj("type","string","enum",List.of(fn.get("name"))),"arguments",fn.get("parameters")),"required",List.of("name","arguments"),"additionalProperties",false));}
        return Json.obj("type","object","properties",Json.obj("calls",Json.obj("type","array","maxItems",8,"items",Json.obj("anyOf",variants)),"content",Json.obj("type","string")),"required",List.of("calls","content"),"additionalProperties",false);
    }
    static Map<String,Object> envelopeSchema(List<Object> definitions){
        var names=definitions.stream().map(d->Json.map(Json.map(d).get("function")).get("name")).toList();
        var call=Json.obj("type","object","properties",Json.obj("name",Json.obj("type","string","enum",names),"arguments",Json.obj("type","object","additionalProperties",true)),"required",List.of("name","arguments"),"additionalProperties",false);
        return Json.obj("type","object","properties",Json.obj("calls",Json.obj("type","array","maxItems",8,"items",call),"content",Json.obj("type","string")),"required",List.of("calls","content"),"additionalProperties",false);
    }
    static Map<String,Object> decode(String source,List<Object> definitions){
        if(source.length()>1_100_000)throw new IllegalArgumentException("Wiederhergestellte Werkzeugantwort zu groß");
        var value=Json.map(Json.read(source));ToolRegistry.validate(schema(definitions),value,0);
        var calls=Json.list(value.get("calls"));if(calls.size()>8)throw new IllegalArgumentException("Zu viele wiederhergestellte Aufrufe");
        var validated=new ArrayList<Object>();
        for(Object item:calls){var call=Json.map(item);String name=Json.str(call,"name","");Map<String,Object> definition=null;
            if(!call.keySet().equals(Set.of("name","arguments")))throw new IllegalArgumentException("Unbekannte Felder im Werkzeugaufruf");
            for(Object candidate:definitions){var fn=Json.map(Json.map(candidate).get("function"));if(name.equals(fn.get("name"))){definition=fn;break;}}
            if(definition==null)throw new SecurityException("Wiederhergestelltes Werkzeug ist nicht freigegeben");
            try{ToolRegistry.validate(Json.map(definition.get("parameters")),call.get("arguments"),0);}catch(IllegalArgumentException error){throw new IllegalArgumentException("Werkzeug "+name+": "+error.getMessage());}
            var arguments=Json.map(call.get("arguments"));
            validated.add(Json.obj("function",Json.obj("name",name,"arguments",arguments)));
        }
        var result=Json.obj("role","assistant","content",Json.str(value,"content",""));if(!validated.isEmpty())result.put("tool_calls",validated);return result;
    }
    /** Incremental syntax scan. Only an entirely closed, validated calls ARRAY
     * can be dispatched early; partial arguments never leave this parser. */
    static final class CallsPrefix {
        private final StringBuilder text=new StringBuilder();private final Deque<Character> closes=new ArrayDeque<>();
        private int scanned,start=-1;private boolean quoted,escaped,disabled;
        Map<String,Object> add(String part,List<Object> definitions){
            text.append(part);if(disabled)return null;
            if(start<0){var match=java.util.regex.Pattern.compile("\\A\\s*\\{\\s*\"calls\"\\s*:\\s*\\[").matcher(text);
                if(!match.find()){if(text.length()>128)disabled=true;return null;}start=match.end()-1;scanned=start;
            }
            while(scanned<text.length()){
                char c=text.charAt(scanned++);
                if(quoted){if(escaped)escaped=false;else if(c=='\\')escaped=true;else if(c=='"')quoted=false;continue;}
                if(c=='"'){quoted=true;continue;}if(c=='[')closes.push(']');else if(c=='{')closes.push('}');
                else if(c==']'||c=='}'){
                    if(closes.isEmpty()||closes.pop()!=c){disabled=true;return null;}
                    if(closes.isEmpty()){
                        disabled=true;Object calls=Json.read(text.substring(start,scanned));if(Json.list(calls).isEmpty())return null;
                        return decode(Json.write(Json.obj("calls",calls,"content","")),definitions);
                    }
                }
            }
            return null;
        }
    }
}
