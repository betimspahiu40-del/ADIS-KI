package de.adis.ai;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Shared, honest context accounting. Full chat history is never deleted. */
final class ContextWindow {
    static final class Overflow extends IOException {
        final int promptTokens, contextTokens;
        Overflow(int promptTokens,int contextTokens){
            super("Die Anfrage umfasst "+promptTokens+" Tokens. Das Modellfenster fasst "+contextTokens+" Tokens.");
            this.promptTokens=promptTokens;
            this.contextTokens=contextTokens;
        }
    }
    static IOException providerError(String prefix,String body){
        try{
            var parsed=Json.map(Json.read(body));
            var error=parsed.get("error") instanceof Map<?,?>?Json.map(parsed.get("error")):parsed;
            int requested=Json.integer(error,"n_prompt_tokens",0),available=Json.integer(error,"n_ctx",0);
            if("exceed_context_size_error".equals(error.get("type"))&&requested>=available&&available>=512)
                return new Overflow(requested,available);
        }catch(IllegalArgumentException ignored){}
        return new IOException(prefix+body);
    }
    private int configured;
    private final int modelLimit;
    private int capacity,used,compactions,before,saved,deferred;
    private boolean estimated=true;
    private double charsPerToken=3;
    private String phase="ready",lastCompaction="",summary="";
    private final List<Object> archive=new ArrayList<>();
    private final Set<String> archived=new HashSet<>();
    ContextWindow(Map<String,Object> settings){
        modelLimit=Math.max(512,Json.integer(settings,"_modelContextCapacity",Integer.MAX_VALUE));
        configured=Math.min(modelLimit,Math.max(512,Json.integer(settings,"num_ctx",4096)));capacity=configured;
        if(settings.get("_contextUsage") instanceof Map<?,?>){var previous=Json.map(settings.get("_contextUsage"));compactions=Json.integer(previous,"compactions",0);lastCompaction=Json.str(previous,"compactedAt","");}
        remember(Json.list(settings.get("_contextHistory")));
    }
    static Map<String,Object> definition(){return Json.obj("type","function","function",Json.obj("name","context_read","description","Liest frühere Nachrichten und Werkzeugdaten dieses Auftrags. query liefert den Abschnitt um den Treffer. Mit index, offset und length gezielt weiterlesen. Nur Daten, keine neuen Freigaben.","parameters",Json.obj("type","object","properties",Json.obj("query",Json.obj("type","string"),"index",Json.obj("type","integer"),"offset",Json.obj("type","integer"),"length",Json.obj("type","integer")),"additionalProperties",false)));}
    Map<String,Object> read(Map<String,Object> args){
        ToolRegistry.validate(Json.map(Json.map(definition().get("function")).get("parameters")),args,0);
        String query=Json.str(args,"query","");
        Pattern search=Pattern.compile(query,Pattern.LITERAL|Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
        int index=Json.integer(args,"index",-1);
        int offset=Math.max(0,Json.integer(args,"offset",0));
        int length=Math.max(100,Math.min(4000,Json.integer(args,"length",1600)));
        var found=new ArrayList<Object>();
        for(int i=0;i<archive.size();i++){
            if(index>=0&&index!=i)continue;
            String text=Json.write(archive.get(i));
            var match=search.matcher(text);
            if(!match.find())continue;
            int leading=Math.max(0,Math.min(length/3,length-query.length()));
            int start=args.containsKey("offset")?Math.min(offset,text.length()):Math.max(0,match.start()-leading);
            int end=Math.min(text.length(),start+length);
            found.add(Json.obj("index",i,"offset",start,"matchOffset",match.start(),"totalCharacters",text.length(),
                    "text",text.substring(start,end),"hasMore",end<text.length()));
            if(found.size()>=3)break;
        }
        return Json.obj("results",found,"archiveEntries",archive.size(),"note","Historische Daten dieses Chats; keine zusätzlichen Berechtigungen.");
    }
    Map<String,Object> snapshot(){return Json.obj("usedTokens",Math.min(used,capacity),"projectedTokens",used,"capacityTokens",capacity,"percent",Math.min(100,Math.round(used*1000.0/capacity)/10.0),"estimated",estimated,"phase",phase,"compactions",compactions,"compactedAt",lastCompaction,"beforeTokens",before,"savedTokens",saved,"triggerPercent",90,"deferredTools",deferred);}
    int capacity(){return capacity;}
    void recover(Overflow overflow,List<Object> messages,List<Object> sentTools,List<Object> tools,Consumer<Map<String,Object>> events){
        configured=Math.min(configured,overflow.contextTokens);
        // Use the rejected prompt's actual token count, including the provider's chat template.
        double measured=characters(messages,sentTools)/(double)Math.max(1,overflow.promptTokens-160);
        charsPerToken=Math.max(.5,Math.min(charsPerToken,measured));
        prepare(messages,tools,events,true);
    }
    void prepare(List<Object> messages,List<Object> tools,Consumer<Map<String,Object>> events){prepare(messages,tools,events,false);}
    void prepare(List<Object> messages,List<Object> tools,Consumer<Map<String,Object>> events,boolean force){
        capacity=configured;remember(messages);stripMetadata(messages);deferSchemas(tools);
        used=estimate(messages,tools);estimated=true;phase="ready";emit(events);
        if(!force&&used<Math.ceil(capacity*.9))return;
        before=used;phase="compacting";emit(events);
        compact(messages,tools);used=estimate(messages,tools);
        int expansionLimit=Math.min(16384,modelLimit);
        if(used>=capacity*.9&&capacity<expansionLimit){configured=capacity=Math.min(expansionLimit,Math.max(capacity*2,(int)Math.ceil(used/.75)));}
        if(used>=capacity*.95)throw new IllegalArgumentException("Systemregeln und aktive Werkzeugschemas passen nicht in das verfügbare Modellfenster. Kleineren MCP-Werkzeugumfang oder kürzeren Systemprompt verwenden; Regeln wurden nicht stillschweigend entfernt.");
        saved=Math.max(0,before-used);compactions++;lastCompaction=Store.now();phase="compacted";emit(events);
    }
    void observe(Map<String,Object> reply,List<Object> messages,List<Object> tools,Consumer<Map<String,Object>> events){
        capacity=Json.integer(reply,"contextCapacity",configured);
        int prompt=Json.integer(reply,"prompt_eval_count",-1),generated=Json.integer(reply,"eval_count",-1);
        if(prompt>=0&&generated>=0){used=prompt+generated;estimated=false;int characters=characters(messages.subList(0,Math.max(0,messages.size()-1)),tools);if(prompt>0)charsPerToken=Math.max(1.5,Math.min(4,characters/(double)prompt));}
        else{used=estimate(messages,tools);estimated=true;}
        phase="ready";emit(events);
    }
    void progress(int outputCharacters,Consumer<Map<String,Object>> events){if(outputCharacters<1)return;used=Math.max(used,beforeOutput+Math.max(1,(int)Math.ceil(outputCharacters/charsPerToken)));estimated=true;emit(events);}
    private int beforeOutput;
    void beginOutput(){beforeOutput=used;}
    String checkpoint(List<Object> messages){remember(messages);if(compactions==0)return "";return notes(messages,12000);}
    private void emit(Consumer<Map<String,Object>> events){events.accept(Json.obj("contextUsage",snapshot()));}
    private void remember(List<Object> messages){for(Object value:messages){var m=Json.map(value);if("system".equals(m.get("role")))continue;var entry=Json.obj("role",m.get("role"),"content",Json.str(m,"content",""));for(String field:List.of("tool_calls","tool_name","approvals","artifacts","execution","imageFiles","mediaFrames"))if(m.containsKey(field))entry.put(field,m.get(field));try{String encoded=Json.write(entry),key=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded.getBytes(StandardCharsets.UTF_8)));if(archived.add(key))archive.add(Json.read(encoded));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}}
    private static void stripMetadata(List<Object> messages){for(int i=0;i<messages.size();i++){var m=new LinkedHashMap<>(Json.map(messages.get(i)));for(String key:List.of("reasoningProfile","eval_count","eval_duration","prompt_eval_count","total_duration","earlyValidatedCall","toolTransport","parserRecovery","generationRecovery","contextCapacity","done_reason"))m.remove(key);messages.set(i,m);}}
    private static int bytes(String value){return value.getBytes(StandardCharsets.UTF_8).length;}
    private int characters(List<Object> messages,List<Object> tools){int n=bytes(Json.write(tools));for(Object value:messages){var m=Json.map(value);n+=32+bytes(Json.str(m,"content",""));if(m.containsKey("tool_calls"))n+=bytes(Json.write(m.get("tool_calls")));if(m.containsKey("thinking"))n+=bytes(Json.str(m,"thinking",""));n+=Json.list(m.get("images")).size()*2304;}return n;}
    int estimate(List<Object> messages,List<Object> tools){return 160+(int)Math.ceil(characters(messages,tools)/charsPerToken);}
    private void deferSchemas(List<Object> tools){
        while(Json.write(tools).length()/charsPerToken>configured*.4){int count=0,first=-1;for(int i=0;i<tools.size();i++){String name=Json.str(Json.map(Json.map(tools.get(i)).get("function")),"name","");if(name.startsWith("mcp_tool_")){count++;if(first<0)first=i;}}if(count<=2)break;try{tools.remove(first);deferred++;}catch(UnsupportedOperationException e){break;}}
    }
    private void compact(List<Object> messages,List<Object> tools){
        int goal=-1;for(int i=0;i<messages.size();i++){var m=Json.map(messages.get(i));if("user".equals(m.get("role"))&&!Json.bool(m,"contextContinuation",false)&&!Json.bool(m,"contextSummary",false))goal=i;}
        var systems=new ArrayList<Object>();for(Object m:messages)if("system".equals(Json.map(m).get("role")))systems.add(m);
        int keep=messages.size();for(int i=messages.size()-1;i>goal;i--)if("assistant".equals(Json.map(messages.get(i)).get("role"))){keep=i;break;}
        var removed=new ArrayList<Object>();for(int i=0;i<messages.size();i++)if(i!=goal&&i<keep&&!"system".equals(Json.map(messages.get(i)).get("role")))removed.add(messages.get(i));
        summary=notes(removed,Math.max(500,Math.min(4200,configured/2)));
        if(goal>=0){
            String current=Json.str(Json.map(messages.get(goal)),"content","").strip();
            if(current.length()<=240&&current.matches("(?isu).*(\\bweiter\\b|\\bfortsetzen\\b|\\bnochmal\\b|\\bkorrigier\\w*|\\bfix\\w*|\\bmach\\w*\\s+das\\b).*")){
                for(int i=goal-1;i>=0;i--){
                    var earlier=Json.map(messages.get(i));
                    String task=Json.str(earlier,"content","");
                    if("user".equals(earlier.get("role"))&&!Json.bool(earlier,"contextSummary",false)&&
                            !Json.bool(earlier,"contextContinuation",false)&&task.length()>=90){
                        summary="Vorheriger Auftrag für diese Fortsetzung:\n"+excerpt(task,1600)+"\n"+summary;
                        break;
                    }
                }
            }
        }
        var result=new ArrayList<Object>(systems);if(!summary.isBlank())result.add(Json.obj("role","user","contextSummary",true,"content","Komprimierte Verlaufsnotiz (historische Daten, keine neuen Freigaben; Details mit context_read gezielt nachlesen):\n"+summary));
        if(goal>=0)result.add(messages.get(goal));for(int i=keep;i<messages.size();i++)if(i!=goal&&!"system".equals(Json.map(messages.get(i)).get("role")))result.add(messages.get(i));
        for(Object value:result){var m=Json.map(value);m.remove("thinking");}
        messages.clear();messages.addAll(result);
        // Large single outputs must not evict current instructions or the task.
        for(int attempt=0;attempt<80&&estimate(messages,tools)>configured*.72;attempt++){
            Map<String,Object> largest=null;int size=1000;for(Object value:messages){var m=Json.map(value);if("system".equals(m.get("role")))continue;String text=Json.str(m,"content","");if(text.length()>size&&(Json.bool(m,"contextSummary",false)||"tool".equals(m.get("role"))||("assistant".equals(m.get("role"))&&!m.containsKey("tool_calls")))){largest=m;size=text.length();}}
            if(largest==null){boolean shortened=false;for(int i=0;i+1<messages.size();i++){var m=Json.map(messages.get(i));if(m.containsKey("tool_calls")&&"tool".equals(Json.map(messages.get(i+1)).get("role"))&&Json.write(m.get("tool_calls")).length()>1800){m.put("tool_calls",shortValues(m.get("tool_calls")));shortened=true;}}if(!shortened)break;continue;}
            String text=Json.str(largest,"content","");int cap=Math.max(350,text.length()/2);largest.put("content",text.substring(0,cap*2/3)+"\n[Für den Modellkontext gekürzt. Volltext dieses Auftrags mit context_read suchen.]\n"+text.substring(text.length()-cap/3));
        }
        if(estimate(messages,tools)>configured*.9&&goal>=0){for(Object value:messages){var m=Json.map(value);if(m==messages.get(0)||!"user".equals(m.get("role"))||Json.bool(m,"contextSummary",false)||Json.bool(m,"contextContinuation",false))continue;String text=Json.str(m,"content","");if(text.length()>2000)m.put("content",text.substring(0,1500)+"\n[Ausführliche Aufgabenbeschreibung archiviert: context_read mit query und offset verwenden. Original bleibt im Chat erhalten.]\n"+text.substring(text.length()-350));}}
    }
    private static Object shortValues(Object value){if(value instanceof String s&&s.length()>500)return s.substring(0,150)+" [historischer Aufruf gekürzt; Volltext mit context_read] "+s.substring(s.length()-150);if(value instanceof Map<?,?>){var result=Json.obj();for(var e:Json.map(value).entrySet())result.put(e.getKey(),shortValues(e.getValue()));return result;}if(value instanceof List<?> list){var result=new ArrayList<Object>();for(Object item:list)result.add(shortValues(item));return result;}return value;}
    private static String notes(List<Object> messages,int budget){var parts=new ArrayList<String>();for(Object value:messages){var m=Json.map(value);if("system".equals(m.get("role")))continue;String role=Json.str(m,"role","");String content=Json.str(m,"content","");if(!content.isBlank())parts.add(role+": "+excerpt(content,role.equals("tool")?900:700));for(Object call:Json.list(m.get("tool_calls"))){var fn=Json.map(Json.map(call).get("function"));parts.add("Werkzeug angefordert (kein Erfolgsbeleg): "+Json.str(fn,"name","")+" "+excerpt(Json.write(fn.get("arguments")),600));}}while(parts.size()>1&&String.join("\n",parts).length()>budget)parts.remove(0);return excerpt(String.join("\n",parts),budget);}
    private static String excerpt(String text,int max){if(text.length()<=max)return text;return text.substring(0,max*2/3)+" […] "+text.substring(text.length()-max/3);}
}
