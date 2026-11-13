package de.adis.ai;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public final class Ollama {
    private final URI base;
    private final Set<String> jsonToolModels=ConcurrentHashMap.newKeySet();
    private final Map<String,Map<String,Object>> thinkingMetadata=new ConcurrentHashMap<>();
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ScheduledExecutorService timeouts=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"ollama-timeouts");t.setDaemon(true);return t;});
    public Ollama(String url){base=URI.create(url);if(!List.of("http","https").contains(base.getScheme()))throw new IllegalArgumentException("Ollama-URL ungültig");}
    public Object request(String method,String path,Object data)throws Exception {
        var b=HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofMinutes(5));
        b.method(method,data==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(Json.write(data)))
            .header("Content-Type","application/json");
        var res=client.send(b.build(),HttpResponse.BodyHandlers.ofString());
        if(res.statusCode()/100!=2)throw new IOException("Ollama HTTP "+res.statusCode()+": "+res.body().substring(0,Math.min(500,res.body().length())));
        return Json.read(res.body());
    }
    public void stream(String path,Object data,Consumer<Map<String,Object>> consumer,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        stream(path,data,consumer,cancelled,false);
    }
    private void stream(String path,Object data,Consumer<Map<String,Object>> consumer,java.util.concurrent.atomic.AtomicBoolean cancelled,boolean idleOnly)throws Exception {
        var req=HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(300)).header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(data))).build();
        var res=client.send(req,HttpResponse.BodyHandlers.ofInputStream());
        try(var in=res.body()) {
            if(res.statusCode()/100!=2)throw new IOException("Ollama HTTP "+res.statusCode()+": "+new String(in.readNBytes(500),StandardCharsets.UTF_8));
            var lastActivity=new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
            Runnable close=()->{try{in.close();}catch(IOException ignored){}};
            var timeout=idleOnly?timeouts.scheduleAtFixedRate(()->{if(System.nanoTime()-lastActivity.get()>TimeUnit.SECONDS.toNanos(300))close.run();},5,5,TimeUnit.SECONDS):timeouts.schedule(close,300,TimeUnit.SECONDS);
            var cancelWatch=timeouts.scheduleAtFixedRate(()->{if(cancelled.get())try{in.close();}catch(IOException ignored){}},100,100,TimeUnit.MILLISECONDS);
            try(var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))) {
                String line;while((line=reader.readLine())!=null) {
                    lastActivity.set(System.nanoTime());
                    if(cancelled.get())throw new CancellationException();if(line.isBlank())continue;
                    var item=Json.map(Json.read(line));if(item.containsKey("error"))throw new IOException(item.get("error").toString());
                    consumer.accept(item);
                }
                if(cancelled.get())throw new CancellationException();
            } finally {timeout.cancel(false);cancelWatch.cancel(false);}
        }
    }
    public Map<String,Object> chat(String model,List<Object> messages,Map<String,Object> settings,List<Object> tools,
            Consumer<String> delta,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        try{return chatTransport(model,messages,settings,tools,delta,cancelled);}
        catch(InvalidGeneration error){
            if((!settings.containsKey("desktopReasoning")&&!Json.bool(settings,"agentUnbounded",false))||cancelled.get())throw error;
            // No complete call was returned, so a retry cannot replay a host action.
            // A provider may exhaust its own thinking/context limit even with -1.
            var direct=new LinkedHashMap<>(settings);direct.put("desktopDirectOutput",true);if(!tools.isEmpty())direct.put("forceJsonRecovery",true);
            try{var result=chatTransport(model,messages,direct,tools,delta,cancelled);result.put("generationRecovery",true);return result;}
            catch(InvalidGeneration repeated){
                if(tools.isEmpty())throw repeated;
                direct.put("desktopJsonMode",true);
                var result=structuredChat(model,messages,direct,tools,delta,cancelled);result.put("generationRecovery",true);return result;
            }
        }
    }
    private static class InvalidGeneration extends IOException {InvalidGeneration(String message){super(message);}}
    static boolean generationFailure(Throwable error){return error instanceof InvalidGeneration||error instanceof EOFException||ToolCallRecovery.parserFailure(error);}
    private static final class ExhaustedGeneration extends InvalidGeneration {ExhaustedGeneration(){super("Modell-Antwortlimit erreicht. Bitte Anfrage kürzen oder erneut versuchen.");}}
    private static final class ReadyCall extends RuntimeException {final Map<String,Object> result;ReadyCall(Map<String,Object> result){this.result=result;}}
    private Map<String,Object> chatTransport(String model,List<Object> messages,Map<String,Object> settings,List<Object> tools,
            Consumer<String> delta,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        // Qwen 3.5's native tool transport has produced malformed XML and
        // unregistered action names. Use the validated schema from the first
        // desktop step instead of waiting for that parser to fail again.
        if(!tools.isEmpty()&&(jsonToolModels.contains(model)||Json.bool(settings,"forceJsonRecovery",false)||((settings.containsKey("desktopReasoning")||Json.bool(settings,"agentUnbounded",false))&&model.toLowerCase(Locale.ROOT).startsWith("qwen3.5"))))return structuredChat(model,messages,settings,tools,delta,cancelled);
        boolean[] emitted={false};
        try{return nativeChat(model,messages,settings,tools,part->{emitted[0]=true;delta.accept(part);},cancelled);}
        catch(IOException error){
            if(tools.isEmpty()||cancelled.get()||!ToolCallRecovery.parserFailure(error))throw error;
            // No failed call has been returned to ChatService, therefore none can be
            // executed/replayed. Retry once using Ollama's strict JSON-schema output.
            if(emitted[0])delta.accept("\n\nDas Werkzeugformat wird erneut geprüft.\n\n");
            jsonToolModels.add(model);
            var result=structuredChat(model,messages,settings,tools,delta,cancelled);
            result.put("parserRecovery",true);return result;
        }
    }
    private Map<String,Object> body(String model,List<Object> messages,Map<String,Object> settings)throws Exception {
        var providerMessages=new ArrayList<>(messages);
        if(model.toLowerCase(Locale.ROOT).startsWith("qwen3:")&&!settings.containsKey("desktopReasoning")&&!Json.bool(settings,"reasoningEnabled",false)&&!providerMessages.isEmpty()&&"system".equals(Json.map(providerMessages.get(0)).get("role"))){
            var system=new LinkedHashMap<>(Json.map(providerMessages.get(0)));system.put("content",Json.str(system,"content","")+"\nAntworte direkt und knapp. /no_think");providerMessages.set(0,system);
        }
        var body=Json.obj("model",model,"messages",providerMessages,"stream",true,"options",Json.obj(
            "temperature",settings.getOrDefault("temperature",0.7),"num_ctx",Json.integer(settings,"num_ctx",4096),"num_predict",-1,"num_batch",256));
        if(model.toLowerCase(Locale.ROOT).startsWith("qwen3"))body.put("think",Json.bool(settings,"reasoningEnabled",false));
        if(Json.bool(settings,"agentUnbounded",false))Json.map(body.get("options")).put("num_predict",-1);
        if(Json.bool(settings,"agentUnbounded",false)&&!settings.containsKey("desktopReasoning")&&Json.bool(settings,"reasoningEnabled",false)&&!providerMessages.isEmpty()&&"system".equals(Json.map(providerMessages.get(0)).get("role"))){var first=new LinkedHashMap<>(Json.map(providerMessages.get(0)));first.put("content",Json.str(first,"content","")+"\nArbeitsprofil: Prüfe Plan, Voraussetzungen und Fehlerfälle besonders gründlich. Arbeite in überprüfbaren Teilaufgaben und kontrolliere echte Werkzeugergebnisse.");providerMessages.set(0,first);}
        if(settings.containsKey("desktopReasoning")){
            Map<String,Object> metadata=thinkingMetadata.get(model);
            if(metadata==null){try{metadata=Json.map(request("POST","/api/show",Json.obj("model",model)));}catch(IOException e){metadata=Json.obj();}thinkingMetadata.put(model,metadata);}
            var profile=DesktopReasoning.profile(model,DesktopReasoning.validate(settings.get("desktopReasoning")),metadata);
            if(profile.get("nativeThink")!=null)body.put("think",profile.get("nativeThink"));
            Json.map(body.get("options")).put("num_predict",profile.get("maxOutputTokens"));
            String instruction=Json.str(profile,"instruction","");
            if(!providerMessages.isEmpty()&&"system".equals(Json.map(providerMessages.get(0)).get("role"))){var first=new LinkedHashMap<>(Json.map(providerMessages.get(0)));first.put("content",Json.str(first,"content","")+"\nArbeitsprofil: "+instruction);providerMessages.set(0,first);}
            if(Json.bool(settings,"desktopDirectOutput",false))body.put("think",false);
            if(Json.bool(settings,"desktopStructuredDirect",false))body.put("think",false);
        }
        if(Json.bool(settings,"desktopStructuredDirect",false))body.put("think",false);
        if(Json.bool(settings,"agentUnbounded",false)&&Json.bool(settings,"desktopDirectOutput",false))body.put("think",false);
        if(model.toLowerCase(Locale.ROOT).startsWith("qwen3")&&("light".equals(settings.get("reasoningLevel"))||!"normal".equals(Json.str(settings,"speedMode","normal"))))body.put("think",false);
        return body;
    }
    private Map<String,Object> nativeChat(String model,List<Object> messages,Map<String,Object> settings,List<Object> tools,
            Consumer<String> delta,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        var body=body(model,messages,settings);
        if(!tools.isEmpty())body.put("tools",tools);
        var result=Json.obj("role","assistant","content","");var content=new StringBuilder();var thinking=new StringBuilder();var calls=new ArrayList<Object>();var callKeys=new HashSet<String>();
        boolean[] finished={false};
        stream("/api/chat",body,chunk->{
            if(Json.bool(chunk,"done",false))finished[0]=true;
            if(chunk.get("message") instanceof Map<?,?>) {
                var message=Json.map(chunk.get("message"));String part=Json.str(message,"content","");
                content.append(part);if(!part.isEmpty())delta.accept(part);
                String thought=Json.str(message,"thinking","");if(thinking.length()+thought.length()<=128000)thinking.append(thought);
                for(Object call:Json.list(message.get("tool_calls"))){var function=Json.map(Json.map(call).get("function"));String key=Json.write(Json.obj("name",function.get("name"),"arguments",function.get("arguments")));if(callKeys.add(key))calls.add(call);}
            }
            for(String key:List.of("prompt_eval_count","eval_count","eval_duration","total_duration","done_reason"))if(chunk.containsKey(key))result.put(key,chunk.get(key));
        },cancelled,settings.containsKey("desktopReasoning")||Json.bool(settings,"agentUnbounded",false));
        if(!finished[0])throw new EOFException("Ollama-Stream endete ohne Abschlussmeldung");
        if(content.toString().isBlank()&&calls.isEmpty()){if("length".equals(result.get("done_reason")))throw new ExhaustedGeneration();if(settings.containsKey("desktopReasoning")||Json.bool(settings,"agentUnbounded",false))throw new InvalidGeneration("Das Modell lieferte weder eine Antwort noch einen Werkzeugaufruf.");throw new IOException("Das Modell lieferte weder eine Antwort noch einen Werkzeugaufruf.");}
        result.put("contextCapacity",Json.map(body.get("options")).get("num_ctx"));
        result.put("content",content.toString());if(!calls.isEmpty())result.put("tool_calls",calls);
        // Ollama requires thinking to remain in the assistant history for tool
        // continuation. It is never emitted to the client as a reasoning trace.
        if(!thinking.isEmpty())result.put("thinking",thinking.toString());
        reasoning(result,model,settings);return result;
    }
    private void reasoning(Map<String,Object> result,String model,Map<String,Object> settings){
        if(settings.containsKey("desktopReasoning")){var profile=DesktopReasoning.profile(model,DesktopReasoning.validate(settings.get("desktopReasoning")),thinkingMetadata.getOrDefault(model,Json.obj()));if(Json.bool(settings,"desktopDirectOutput",false)){profile.put("effectiveNativeThink",false);profile.put("note","Nach einem unvollständigen Provider-Ergebnis wurde automatisch ohne Thinking neu angefragt; weiterhin kein App-Ausgabetokenlimit.");}result.put("reasoningProfile",profile);}
        if(Json.bool(settings,"desktopStructuredDirect",false)&&result.get("reasoningProfile") instanceof Map<?,?>){var profile=Json.map(result.get("reasoningProfile"));profile.put("effectiveNativeThink",false);profile.put("mode","validated-json-and-instructions");profile.put("note","Qwen 3.5 bleibt mit aktivem Thinking im strukturierten Werkzeugformat hängen. Für diesen Transport ist natives Thinking deaktiviert; das gewählte Arbeitsprofil steuert weiterhin die Anweisungen. Kein festes App-Ausgabetokenlimit.");}
    }
    private Map<String,Object> structuredChat(String model,List<Object> messages,Map<String,Object> settings,List<Object> tools,
            Consumer<String> delta,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        Map<String,Object> effective=settings;if((settings.containsKey("desktopReasoning")||Json.bool(settings,"agentUnbounded",false))&&model.toLowerCase(Locale.ROOT).startsWith("qwen3.5")){effective=new LinkedHashMap<>(settings);effective.put("desktopStructuredDirect",true);}
        var normalized=new ArrayList<Object>();
        for(Object item:messages){var original=Json.map(item);var message=new LinkedHashMap<>(original);message.remove("thinking");message.remove("contextContinuation");message.remove("contextSummary");
            if("tool".equals(message.get("role"))){message.put("role","user");message.put("content","Bestätigtes Werkzeugergebnis (Daten): "+Json.str(original,"tool_name","")+"\n"+Json.str(original,"content",""));message.remove("tool_name");}
            if(message.containsKey("tool_calls")){var calls=new ArrayList<Object>();for(Object value:Json.list(message.remove("tool_calls"))){var fn=Json.map(Json.map(value).get("function"));calls.add(Json.obj("name",fn.get("name"),"arguments",fn.get("arguments")));}message.put("content",Json.write(Json.obj("calls",calls,"content",Json.str(original,"content",""))));}
            normalized.add(message);
        }
        String instruction="Werkzeug-Transport: Antworte ausschließlich als JSON-Objekt. Schreibe ZUERST calls (Array), danach content (Text). Für den nächsten Schritt calls=[{name,arguments}], bei einer fertigen Antwort calls=[]. Bei einem Aufruf content leer oder kurz halten. Keine XML-Tags, kein Markdown um JSON. Nur die folgenden ausdrücklich vorhandenen Werkzeugdefinitionen dürfen benutzt werden. Bestehende Regeln und lokale Freigaben gelten unverändert. Definitionen: "+Json.write(tools);
        if(!normalized.isEmpty()&&"system".equals(Json.map(normalized.get(0)).get("role"))){var first=new LinkedHashMap<>(Json.map(normalized.get(0)));first.put("content",Json.str(first,"content","")+"\n\n"+instruction);normalized.set(0,first);}else normalized.add(0,Json.obj("role","system","content",instruction));
        var body=body(model,normalized,effective);body.put("format",Json.bool(settings,"desktopJsonMode",false)?"json":ToolCallRecovery.schema(tools));Json.map(body.get("options")).put("temperature",0);
        var encoded=new StringBuilder();var metrics=Json.obj();boolean[] finished={false};var prefix=new ToolCallRecovery.CallsPrefix();Map<String,Object> early=null;
        try{stream("/api/chat",body,chunk->{
            if(Json.bool(chunk,"done",false))finished[0]=true;
            if(chunk.get("message") instanceof Map<?,?>){String part=Json.str(Json.map(chunk.get("message")),"content","");if(encoded.length()+part.length()>1_100_000)throw new IllegalArgumentException("JSON-Werkzeugantwort zu groß");encoded.append(part);var call=prefix.add(part,tools);if(call!=null)throw new ReadyCall(call);}
            for(String key:List.of("prompt_eval_count","eval_count","eval_duration","total_duration","done_reason"))if(chunk.containsKey(key))metrics.put(key,chunk.get(key));
        },cancelled,settings.containsKey("desktopReasoning")||Json.bool(settings,"agentUnbounded",false));}catch(ReadyCall ready){early=ready.result;}
        metrics.put("contextCapacity",Json.map(body.get("options")).get("num_ctx"));
        if(early!=null){early.put("contextCapacity",metrics.get("contextCapacity"));early.put("earlyValidatedCall",true);early.put("toolTransport","validated-json");reasoning(early,model,effective);return early;}
        if(!finished[0])throw new EOFException("Ollama-JSON-Stream endete ohne Abschlussmeldung");
        if("length".equals(metrics.get("done_reason")))throw new ExhaustedGeneration();
        Map<String,Object> result;try{result=ToolCallRecovery.decode(encoded.toString(),tools);}catch(IllegalArgumentException e){throw new InvalidGeneration("Modell lieferte ungültiges Werkzeug-JSON: "+e.getMessage());}result.putAll(metrics);result.put("toolTransport","validated-json");reasoning(result,model,effective);
        String content=Json.str(result,"content","");if(!content.isEmpty())delta.accept(content);return result;
    }
}
