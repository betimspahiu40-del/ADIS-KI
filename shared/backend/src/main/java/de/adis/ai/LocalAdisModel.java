package de.adis.ai;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Optional native provider. Never downloads weights or substitutes an Ollama model. */
final class LocalAdisModel {
    static final String ID="adis20-8b:ad1";
    static final int CONTEXT=16384;
    private static final Map<Path,LocalAdisModel> PROVIDERS=new java.util.concurrent.ConcurrentHashMap<>();
    private final Path project;
    private final HttpClient http=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final URI endpoint=URI.create("http://127.0.0.1:11435");
    private volatile String runtimeKey;
    private Process process;
    private boolean tunedGpuFit;
    private boolean standardGpuFit;
    private volatile boolean toolAdapterLoaded;
    private boolean adapterUnavailable;
    private Map<String,Object> verified;
    private String verifiedStamp="";

    LocalAdisModel(Path project){this.project=project;}
    static LocalAdisModel forProject(Path project){return project==null?new LocalAdisModel(null):PROVIDERS.computeIfAbsent(project.toAbsolutePath().normalize(),LocalAdisModel::new);}
    static boolean matches(String model){return ID.equals(model);}
    static int contextBudget(Map<String,Object> settings){return Math.max(512,Math.min(CONTEXT,Json.integer(settings,"num_ctx",8192)));}

    static void contextSettings(String model,Map<String,Object> settings){
        if(matches(model)){
            settings.put("num_ctx",contextBudget(settings));
            settings.put("_modelContextCapacity",CONTEXT);
        }
    }

    private static String sha(Path path)throws IOException,java.security.NoSuchAlgorithmException {
        var digest=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(path)){byte[] block=new byte[4*1024*1024];int count;while((count=in.read(block))!=-1)digest.update(block,0,count);}
        return HexFormat.of().formatHex(digest.digest());
    }
    private static Path child(Path parent,String relative)throws IOException {
        Path supplied=Path.of(relative),path=parent.resolve(supplied).normalize();
        if(supplied.isAbsolute()||!path.startsWith(parent)||path.equals(parent)||!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("ADIS-Modellartefakt fehlt oder liegt außerhalb des Modellordners");
        for(Path current=path;!current.equals(parent);current=current.getParent())if(Files.isSymbolicLink(current))throw new IOException("Modellartefakte dürfen keine Verknüpfungen sein");
        return path;
    }
    // An optional, locally trained tool adapter must never prevent the verified
    // base model from working. Neither a request nor a prompt can supply a path.
    static Optional<Path> approvedAdapter(Path project,String modelHash) {
        try {
            if (project==null || !modelHash.matches("(?i)[0-9a-f]{64}")) return Optional.empty();
            Path root=project.toAbsolutePath().normalize();
            String folder=".data/model-maintenance/";
            Path receipt=child(root,folder+"active-tool-adapter.json");
            if (Files.size(receipt)>16384) return Optional.empty();
            var record=Json.map(Json.read(Files.readString(receipt)));
            String run=Json.str(record,"run","");
            int count=Json.integer(record,"testCases",0);
            int correct=Json.integer(record,"decodedAfter",-1);
            int before=Json.integer(record,"decodedBefore",-1);
            if (!run.matches("[0-9]{8}-[0-9]{6}-[a-f0-9]{8}") || !Boolean.TRUE.equals(record.get("approved"))
                    || !"adapter-approved".equals(record.get("training")) || !"adis-tool-projection-v1".equals(record.get("recipe"))
                    || !"output.weight".equals(record.get("trainedTensor"))
                    || !Boolean.TRUE.equals(record.get("heldOutPassed"))
                    || !modelHash.equalsIgnoreCase(Json.str(record,"modelSha256",""))
                    || Json.integer(record,"candidateSmokeTests",0)!=6 || Json.integer(record,"optimizerSteps",0)<1
                    || count<34 || before<0 || correct<before || correct>count || correct<count*0.9) return Optional.empty();
            Path adapter=child(root,folder+run+"/tool-adapter.gguf");
            if (Files.size(adapter)>32*1024*1024 || Files.size(adapter)<4 ||
                    !sha(adapter).equals(Json.str(record,"adapterSha256",""))) return Optional.empty();
            try(var in=Files.newInputStream(adapter)) {
                if (!Arrays.equals(in.readNBytes(4),new byte[]{'G','G','U','F'})) return Optional.empty();
            }
            return Optional.of(adapter);
        } catch (IOException|java.security.NoSuchAlgorithmException|RuntimeException invalid) {
            return Optional.empty();
        }
    }

    // Apply the additional weights only to the constrained tool-name decision.
    // Argument generation, text answers, images and tool permissions are untouched.
    static boolean selectsTool(Map<String,Object> request) {
        if (!(request.get("format") instanceof Map<?,?> raw)) return false;
        var format=Json.map(raw);
        if (!(format.get("properties") instanceof Map<?,?> props)
                || !(props.get("name") instanceof Map<?,?> field)
                || !(field.get("enum") instanceof List<?> names)) return false;
        return names.size()>=2 && names.stream().anyMatch(value->value instanceof String s &&
                (s.startsWith("desktop_") || s.startsWith("android_project_") || s.startsWith("computer_")
                || Set.of("spawn_agent","wait_agent","resume_agent","close_agent","list_agents").contains(s)));
    }
    synchronized Map<String,Object> artifacts()throws Exception {
        if(project==null)throw new IOException("Kein lokales ADIS-Modell konfiguriert");
        Path root=project.toAbsolutePath().normalize().resolve("models/adis20_8b/artifacts/qwen-adapter-20261120");
        Path registry=child(root,"local-runtime.json"),manifest=child(root,"training_manifest.json");
        if(Files.size(registry)>65536||Files.size(manifest)>65536)throw new IOException("Ungültiges Modellmanifest");
        var registration=Json.map(Json.read(Files.readString(registry).replaceFirst("^\\uFEFF","")));
        var training=Json.map(Json.read(Files.readString(manifest).replaceFirst("^\\uFEFF","")));
        if(!Json.bool(registration,"inferenceVerified",false)||!Json.bool(registration,"visionVerified",false)||!Json.bool(registration,"toolsVerified",false)
                ||!"trained-adapter".equals(training.get("status"))||Json.bool(training,"fromScratch",true)
                ||!Json.bool(training,"domainQualityGatePassed",false)||Json.integer(training,"optimizerSteps",0)<256
                ||!"Qwen/Qwen3-VL-8B-Instruct".equals(training.get("upstreamModel"))
                ||Objects.equals(training.get("beforeTensorSha256"),training.get("afterTensorSha256")))throw new IOException("ADIS-Gewichte sind nicht als trainiert und lokal geprüft freigegeben");
        Path model=child(root,Json.str(registration,"model","")),projector=child(root,Json.str(registration,"projector",""));
        Path executable=Path.of(Json.str(registration,"server","")).toAbsolutePath().normalize();
        String local=System.getenv("LOCALAPPDATA");
        if(local==null||!executable.startsWith(Path.of(local).toAbsolutePath().normalize().resolve("AdisKiModels"))||!executable.getFileName().toString().equals("llama-server.exe")||!Files.isRegularFile(executable,LinkOption.NOFOLLOW_LINKS))throw new IOException("Geprüfte native Modelllaufzeit fehlt");
        Path adapter=child(root,"adapter/adapter_model.safetensors");
        String stamp=Files.getLastModifiedTime(registry)+":"+Files.getLastModifiedTime(manifest)+":"+Files.getLastModifiedTime(model)+":"+Files.size(model)+":"+Files.getLastModifiedTime(projector)+":"+Files.size(projector)+":"+Files.getLastModifiedTime(executable)+":"+Files.getLastModifiedTime(adapter)+":"+Files.size(adapter);
        if(verified!=null&&stamp.equals(verifiedStamp))return verified;
        for(var entry:List.of(Map.entry(model,"modelSha256"),Map.entry(projector,"projectorSha256"),Map.entry(executable,"serverSha256")))
            if(!sha(entry.getKey()).equalsIgnoreCase(Json.str(registration,entry.getValue(),"")))throw new IOException("ADIS-Modell- oder Laufzeitdatei wurde verändert");
        if(!sha(adapter).equalsIgnoreCase(Json.str(training,"adapterSha256","")))throw new IOException("Trainierte ADIS-Anpassungsgewichte wurden verändert");
        var result=new LinkedHashMap<>(registration);result.put("modelPath",model);result.put("projectorPath",projector);result.put("training",training);
        verified=result;verifiedStamp=stamp;return result;
    }
    Optional<Map<String,Object>> tag(){
        try{var r=artifacts();return Optional.of(Json.obj("name",ID,"model",ID,"size",Files.size((Path)r.get("modelPath"))+Files.size((Path)r.get("projectorPath")),"digest",r.get("modelSha256"),"details",Json.obj("family","qwen3vl","parameter_size","8B","quantization_level","Q4_K_M","format","gguf")));}
        catch(Exception unavailable){return Optional.empty();}
    }
    Map<String,Object> info()throws Exception {
        var r=artifacts();return Json.obj("details",Json.obj("family","qwen3vl","parameter_size","8B","quantization_level","Q4_K_M"),"capabilities",List.of("completion","vision","tools"),"model_info",Json.obj("qwen3vl.context_length",CONTEXT),"adisTraining",r.get("training"),"provider","local-llama.cpp");
    }
    synchronized void ensureStarted(AtomicBoolean cancelled)throws Exception {
        var r=artifacts();
        if(cancelled.get())throw new java.util.concurrent.CancellationException();
        if(process!=null&&!process.isAlive()&&toolAdapterLoaded)adapterUnavailable=true;
        if(process!=null&&!process.isAlive()&&tunedGpuFit)standardGpuFit=true;
        Path log=project.resolve(".data/local-adis-runtime.log");
        int fitTarget=standardGpuFit?0:gpuFitTarget(r);
        try {
            if(process==null||!process.isAlive())startRuntime(r,log,fitTarget);
            awaitRuntime(cancelled);
        } catch(IOException failure) {
            if(!tunedGpuFit&&!toolAdapterLoaded)throw failure;
            if(cancelled.get())throw new java.util.concurrent.CancellationException();
            if(toolAdapterLoaded)adapterUnavailable=true;
            standardGpuFit=true;
            if(process!=null&&process.isAlive()){
                process.destroy();
                if(!process.waitFor(3,java.util.concurrent.TimeUnit.SECONDS)){
                    process.destroyForcibly();
                    if(!process.waitFor(3,java.util.concurrent.TimeUnit.SECONDS))throw failure;
                }
            }
            Files.writeString(log,"ADIS: Starte ohne optionale Anpassungen mit Standardreserve.\n",
                    StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            startRuntime(r,log,0);
            awaitRuntime(cancelled);
        }
    }
    static int gpuFitTarget(Map<String,Object> registration){
        int reserve=Json.integer(registration,"gpuFitTargetMiB",0);
        return reserve>=256&&reserve<=1024?reserve:0;
    }
    // The local 6 GiB GPU was measured with this 16k cache and microbatch.
    // Other installations and the ordinary startup fallback retain provider defaults.
    static List<String> gpuOptions(int fitTarget) {
        if(fitTarget<=0)return List.of();
        var options=new ArrayList<>(List.of("--fit-target",Integer.toString(fitTarget)));
        if(fitTarget==512)options.addAll(List.of("--flash-attn","on","--cache-type-k","q8_0",
                "--cache-type-v","q8_0","--ubatch-size","256","--batch-size","1024"));
        return options;
    }
    // Only the owning backend receives the per-process credential. Never put it in
    // command-line arguments, model metadata, client packages or preferences.
    static String prepareRuntimeEnvironment(Map<String,String> environment) {
        environment.keySet().removeIf(key -> {
            String name=key.toUpperCase(Locale.ROOT);
            return name.startsWith("LLAMA_ARG_") || name.startsWith("LLAMA_API_KEY");
        });
        byte[] key=new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        String value=HexFormat.of().formatHex(key);
        environment.put("LLAMA_API_KEY",value);
        return value;
    }
    private HttpRequest.Builder runtimeRequest(String path) {
        return HttpRequest.newBuilder(endpoint.resolve(path)).header("Authorization","Bearer "+runtimeKey);
    }
    private void startRuntime(Map<String,Object> model,Path log,int fitTarget)throws IOException {
        try(var socket=new Socket()){
            socket.connect(new InetSocketAddress("127.0.0.1",11435),200);
            throw new IOException("Lokaler Modellport 11435 ist bereits belegt");
        }catch(ConnectException free){/* Only this process owns the server it starts. */}
        Files.createDirectories(log.getParent());
        var args=new ArrayList<>(List.of(Json.str(model,"server",""),"--model",model.get("modelPath").toString(),
                "--mmproj",model.get("projectorPath").toString(),"--host","127.0.0.1","--port","11435",
                "--alias",ID,"--ctx-size",Integer.toString(CONTEXT),"--fit-ctx",Integer.toString(CONTEXT),"--parallel","1","--gpu-layers","auto",
                "--no-mmproj-offload","--image-min-tokens","1024","--image-max-tokens","1024","--jinja","--sleep-idle-seconds","60"));
        tunedGpuFit=fitTarget>0;
        args.addAll(gpuOptions(fitTarget));
        var adapter=adapterUnavailable?Optional.<Path>empty():approvedAdapter(project,Json.str(model,"modelSha256",""));
        toolAdapterLoaded=adapter.isPresent();
        if(toolAdapterLoaded) {
            args.addAll(List.of("--lora",adapter.get().toString(),"--lora-init-without-apply"));
            Files.writeString(log,"ADIS: Geprüfter Adapter für die Werkzeugwahl wird geladen.\n",
                    StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        }
        var builder=new ProcessBuilder(args).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        runtimeKey=prepareRuntimeEnvironment(builder.environment());
        process=builder.start();
        Process owned=process;
        Runtime.getRuntime().addShutdownHook(new Thread(owned::destroy,"adis-native-shutdown"));
    }
    private void awaitRuntime(AtomicBoolean cancelled)throws IOException,InterruptedException {
        long deadline=System.nanoTime()+Duration.ofMinutes(3).toNanos();
        while(System.nanoTime()<deadline){
            if(cancelled.get())throw new java.util.concurrent.CancellationException();
            if(!process.isAlive())throw new IOException("Native ADIS-Laufzeit beendet; lokales Laufzeitprotokoll prüfen");
            try{var response=http.send(runtimeRequest("/health").timeout(Duration.ofSeconds(3)).GET().build(),HttpResponse.BodyHandlers.discarding());if(response.statusCode()==200)return;}catch(IOException waiting){}
            Thread.sleep(250);
        }
        throw new IOException("Native ADIS-Laufzeit wurde nicht rechtzeitig bereit");
    }
    static List<Object> messages(List<Object> source){
        var result=new ArrayList<Object>();var pending=new ArrayDeque<String>();int counter=0;
        for(Object item:source){
            var original=Json.map(item);var m=Json.obj("role",original.get("role"),"content",Json.str(original,"content",""));
            var images=Json.list(original.get("images"));
            if(!images.isEmpty()){
                var blocks=new ArrayList<Object>();blocks.add(Json.obj("type","text","text",m.get("content")));
                for(Object image:images){String encoded=image.toString();String mime=encoded.startsWith("/9j/")?"image/jpeg":encoded.startsWith("UklGR")?"image/webp":"image/png";blocks.add(Json.obj("type","image_url","image_url",Json.obj("url","data:"+mime+";base64,"+encoded)));}
                m.put("content",blocks);
            }
            if(original.containsKey("tool_calls")){
                var calls=new ArrayList<Object>();for(Object call:Json.list(original.get("tool_calls"))){var f=Json.map(Json.map(call).get("function"));String id="adis_call_"+(counter++);pending.add(id);calls.add(Json.obj("id",id,"type","function","function",Json.obj("name",f.get("name"),"arguments",Json.write(f.get("arguments")))));}
                m.put("tool_calls",calls);
            }
            if("tool".equals(m.get("role"))){if(pending.isEmpty()){m.put("role","user");m.put("content","Bestätigtes Werkzeugergebnis (Daten): "+m.get("content"));}else m.put("tool_call_id",pending.remove());}
            result.add(m);
        }
        return result;
    }
    void stream(Map<String,Object> source,Consumer<Map<String,Object>> consumer,AtomicBoolean cancelled)throws Exception {
        ensureStarted(cancelled);
        var options=source.get("options") instanceof Map<?,?>?Json.map(source.get("options")):Json.obj();
        var body=Json.obj("model",ID,"messages",messages(Json.list(source.get("messages"))),"stream",true,"stream_options",Json.obj("include_usage",true),"temperature",options.getOrDefault("temperature",0.7));
        int predict=Json.integer(options,"num_predict",-1);if(predict>0)body.put("max_tokens",predict);
        if(source.containsKey("tools"))body.put("tools",source.get("tools"));
        if(toolAdapterLoaded && selectsTool(source))
            body.put("lora",List.of(Json.obj("id",0,"scale",1.0)));
        if(source.get("format") instanceof Map<?,?>)body.put("response_format",Json.obj("type","json_schema","json_schema",Json.obj("name","adis_response","schema",source.get("format"))));
        var request=runtimeRequest("/v1/chat/completions").timeout(Duration.ofMinutes(30)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(Json.write(body))).build();
        var response=http.send(request,HttpResponse.BodyHandlers.ofInputStream());
        try(var input=response.body()){
            if(response.statusCode()/100!=2)throw ContextWindow.providerError("Native ADIS HTTP "+response.statusCode()+": ",new String(input.readNBytes(1500),StandardCharsets.UTF_8));
            readSse(input,consumer,cancelled);
        }
    }
    static void readSse(InputStream input,Consumer<Map<String,Object>> consumer,AtomicBoolean cancelled)throws Exception {
            var calls=new TreeMap<Integer,Map<String,StringBuilder>>();var usage=Json.obj();String finish="";boolean complete=false;
            var lastActivity=new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
            long nextProgress=0;
            int argumentChars=0;
            // Closing the input on cancellation also interrupts a stalled SSE read.
            var watcher=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{var t=new Thread(r,"adis-native-cancel");t.setDaemon(true);return t;});
            watcher.scheduleAtFixedRate(()->{if(cancelled.get()||System.nanoTime()-lastActivity.get()>Duration.ofMinutes(5).toNanos())try{input.close();}catch(IOException ignored){}},100,100,java.util.concurrent.TimeUnit.MILLISECONDS);
            try(var reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
                String line;while((line=reader.readLine())!=null){
                    if(cancelled.get())throw new java.util.concurrent.CancellationException();
                    if(!line.startsWith("data: "))continue;String data=line.substring(6);
                    if(data.equals("[DONE]")){complete=true;break;}
                    var event=Json.map(Json.read(data));if(event.containsKey("error"))throw ContextWindow.providerError("Native Modellantwort fehlgeschlagen: ",Json.write(event.get("error")));
                    if(event.get("usage") instanceof Map<?,?>)usage.putAll(Json.map(event.get("usage")));
                    for(Object choice:Json.list(event.get("choices"))){var c=Json.map(choice);if(c.get("finish_reason")!=null)finish=c.get("finish_reason").toString();var delta=c.get("delta") instanceof Map<?,?>?Json.map(c.get("delta")):Json.obj();String text=Json.str(delta,"content","");if(!text.isEmpty())consumer.accept(Json.obj("message",Json.obj("role","assistant","content",text),"done",false));
                        if(!delta.isEmpty()||!finish.isBlank())lastActivity.set(System.nanoTime());
                        for(Object part:Json.list(delta.get("tool_calls"))){
                            var p=Json.map(part);
                            int index=Json.integer(p,"index",0);
                            if(index<0||index>7)throw new IOException("Ungültiger Werkzeugindex");
                            var f=p.get("function") instanceof Map<?,?>?Json.map(p.get("function")):Json.obj();
                            var target=calls.computeIfAbsent(index,k->Map.of("name",new StringBuilder(),"arguments",new StringBuilder()));
                            for(String key:List.of("name","arguments")){
                                String value=Json.str(f,key,"");
                                if(target.get(key).length()+value.length()>1_100_000)throw new IOException("Werkzeugantwort zu groß");
                                target.get(key).append(value);
                                if(key.equals("arguments"))argumentChars+=value.length();
                            }
                            // Never expose or execute incomplete arguments. Only report their size.
                            long now=System.nanoTime();
                            if(argumentChars>0&&(nextProgress==0||now-nextProgress>=0)){
                                consumer.accept(Json.obj("toolCharacters",argumentChars));
                                nextProgress=now+1_000_000_000L;
                            }
                        }
                    }
                }
            }finally{watcher.shutdownNow();}
            if(!complete||finish.isBlank())throw new EOFException("Native Modellantwort wurde unterbrochen; unvollständige Werkzeuge werden nicht ausgeführt");
            var completed=new ArrayList<Object>();
            if(!finish.equals("length"))for(var call:calls.values()){Object args=Json.read(call.get("arguments").toString());if(!(args instanceof Map<?,?>))throw new IOException("Tool-Parameter: Typ object erwartet");completed.add(Json.obj("function",Json.obj("name",call.get("name").toString(),"arguments",args)));}
            var message=Json.obj("role","assistant","content","");if(!completed.isEmpty())message.put("tool_calls",completed);
            consumer.accept(Json.obj("message",message,"done",true,"done_reason",finish,"prompt_eval_count",usage.getOrDefault("prompt_tokens",0),"eval_count",usage.getOrDefault("completion_tokens",0)));
    }
}
