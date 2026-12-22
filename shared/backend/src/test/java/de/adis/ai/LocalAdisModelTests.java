package de.adis.ai;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Transport fixtures only; real native model inference is tested separately. */
final class LocalAdisModelTests {
    public static void main(String[] args)throws Exception{int count=run(java.nio.file.Files.createTempDirectory("adis-native-transport-"));System.out.println("Native transport checks: "+count);}
    static String event(Object delta,Object finish){return "data: "+Json.write(Json.obj("choices",List.of(Json.obj("delta",delta,"finish_reason",finish))))+"\n\n";}
    static List<Map<String,Object>> read(String text)throws Exception{var chunks=new ArrayList<Map<String,Object>>();LocalAdisModel.readSse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),chunks::add,new AtomicBoolean());return chunks;}
    static void toolAdapter(Path project)throws Exception {
        var root=project.resolve(".data/model-maintenance");
        var run="20261222-000000-12ab34cd";
        var adapter=java.nio.file.Files.createDirectories(root.resolve(run)).resolve("tool-adapter.gguf");
        var receipt=root.resolve("active-tool-adapter.json");
        var modelHash="d".repeat(64);
        java.nio.file.Files.writeString(adapter,"GGUF-test");
        String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(java.nio.file.Files.readAllBytes(adapter)));
        var record=Json.obj("approved",true,"run",run,"training","adapter-approved","recipe","adis-tool-projection-v1",
                "modelSha256",modelHash,"testCases",34,"candidateSmokeTests",6,"optimizerSteps",120,
                "decodedBefore",33,"decodedAfter",34,"trainedTensor","output.weight","heldOutPassed",true,"adapterSha256",hash);
        CoreTests.check(LocalAdisModel.approvedAdapter(project,modelHash).isEmpty(),"no optional adapter without approval");
        java.nio.file.Files.writeString(receipt,Json.write(record));
        CoreTests.check(LocalAdisModel.approvedAdapter(project,modelHash).orElseThrow().equals(adapter),"approved adapter belongs to this exact base");
        CoreTests.check(LocalAdisModel.approvedAdapter(project,"e".repeat(64)).isEmpty(),"stale adapter cannot load with a different model");
        for(var value:Json.obj("run","../other","approved",false,"heldOutPassed",false,"decodedAfter",32,
                "candidateSmokeTests",5,"recipe","unknown","optimizerSteps",0).entrySet()){
            var changed=new LinkedHashMap<>(record);
            changed.put(value.getKey(),value.getValue());
            java.nio.file.Files.writeString(receipt,Json.write(changed));
            CoreTests.check(LocalAdisModel.approvedAdapter(project,modelHash).isEmpty(),"reject invalid adapter "+value.getKey());
        }
        java.nio.file.Files.writeString(receipt,Json.write(record));
        java.nio.file.Files.writeString(adapter,"GGUF-changed");
        CoreTests.check(LocalAdisModel.approvedAdapter(project,modelHash).isEmpty(),"changed adapter is ignored");
        java.nio.file.Files.writeString(receipt,"{");
        CoreTests.check(LocalAdisModel.approvedAdapter(project,modelHash).isEmpty(),"damaged receipt never blocks model loading");
        var names=List.of("desktop_write_files","desktop_read_file","desktop_build_apk");
        var schema=Json.obj("properties",Json.obj("name",Json.obj("enum",names)));
        CoreTests.check(LocalAdisModel.selectsTool(Json.obj("format",schema)),"tool-selection step uses the matching adapter");
        CoreTests.check(!LocalAdisModel.selectsTool(Json.obj("tools",names))
                && !LocalAdisModel.selectsTool(Json.obj("format",NativeAppSource.schema()))
                && !LocalAdisModel.selectsTool(Json.obj("format",Json.obj("properties",Json.obj("name",Json.obj("enum",List.of("red","green")))))),
                "ordinary chat, application code and unrelated schemas remain unchanged");
    }
    static int run(Path root)throws Exception {
        int initial=CoreTests.checks;
        var env=new HashMap<>(Map.of("llama_arg_host","untrusted","LLAMA_API_KEY_FILE","inherited",
                "LLAMA_API_KEY","stale","PATH","kept"));
        String firstKey=LocalAdisModel.prepareRuntimeEnvironment(env);
        CoreTests.check(firstKey.matches("[a-f0-9]{64}") && env.equals(Map.of("LLAMA_API_KEY",firstKey,"PATH","kept")),
                "local model credentials are isolated from inherited launch options");
        CoreTests.check(!firstKey.equals(LocalAdisModel.prepareRuntimeEnvironment(env)),"session key rotates at restart");
        toolAdapter(root.resolve("tool-adapter-test"));
        CoreTests.check(new LocalAdisModel(root).tag().isEmpty(),"untrained or missing ADIS artifacts never appear as an installed model");
        CoreTests.rejects(()->new LocalAdisModel(root).info(),"missing native model cannot return fabricated model info");
        CoreTests.check(LocalAdisModel.gpuFitTarget(Json.obj("gpuFitTargetMiB",512))==512,"local ADIS accepts the tested GPU reserve");
        CoreTests.check(LocalAdisModel.gpuFitTarget(Json.obj())==0&&LocalAdisModel.gpuFitTarget(Json.obj("gpuFitTargetMiB",32))==0,"missing and overly small reserves keep the provider default");
        CoreTests.check(LocalAdisModel.gpuOptions(512).containsAll(List.of("q8_0","--flash-attn","--ubatch-size","256")),
                "the measured native 16k cache profile uses flash attention and the tested microbatch");
        CoreTests.check(LocalAdisModel.gpuOptions(0).isEmpty() && !LocalAdisModel.gpuOptions(768).contains("q8_0"),
                "ordinary models and startup fallback use default KV cache precision");
        var nativeSettings=Json.obj("num_ctx",65536);LocalAdisModel.contextSettings(LocalAdisModel.ID,nativeSettings);CoreTests.check(new ContextWindow(nativeSettings).capacity()==LocalAdisModel.CONTEXT,"own model context uses actual native runtime capacity");
        var selected=Json.obj("num_ctx",4096);LocalAdisModel.contextSettings(LocalAdisModel.ID,selected);
        CoreTests.check(new ContextWindow(selected).capacity()==4096&&LocalAdisModel.CONTEXT==16384,"native runtime supports 16k and retains smaller selected context budgets");
        String repeated="Hinweis. Ich erfülle es.\nIch erfülle es.\nIch erfülle es.";
        CoreTests.check(repeated.substring(0,Ollama.repeatedSentenceEnd(repeated)).equals("Hinweis. Ich erfülle es."),"repetition guard trims only the repeated suffix");
        CoreTests.check(Ollama.repeatedSentenceEnd("```text\n"+repeated)<0,"repetition guard leaves fenced content alone");
        CoreTests.check(Ollama.repeatedSentenceEnd(repeated+"\n ")==Ollama.repeatedSentenceEnd(repeated),"repetition guard handles newline chunks");
        CoreTests.check("MainActivity.java · styles.xml".equals(ChatService.receiptDetail("android_project_write_batch",Json.obj("written",List.of(Json.obj("path","MainActivity.java"),Json.obj("path","styles.xml"))))),"timeline displays only confirmed file paths");
        CoreTests.check("Ich habe MainActivity.java und styles.xml gespeichert.".equals(ChatService.receiptUpdate("android_project_write_batch","src/MainActivity.java · res/values/styles.xml",Json.obj("ok",true))),"progress reports confirmed files without absolute paths");
        CoreTests.check(ChatService.receiptUpdate("desktop_tool","app.js",Json.obj("ok",false)).isEmpty()&&ChatService.receiptUpdate("files_create","x",Json.obj("error","fail")).isEmpty(),"failed and partial writes cannot produce a success update");
        CoreTests.check(ChatService.receiptUpdate("android_project_prepare_build","",Json.obj("status","awaiting_user_approval")).contains("vorbereitet"),"an APK plan is not described as an installed app");
        var bounded=new ContextWindow(Json.obj("num_ctx",65536,"_modelContextCapacity",1024));
        CoreTests.rejects(()->bounded.prepare(new ArrayList<>(List.of(Json.obj("role","system","content","required rule ".repeat(2000)),Json.obj("role","user","content","current task"))),new ArrayList<>(),e->{}),"compaction cannot invent capacity beyond a fixed native context");
        CoreTests.check(bounded.capacity()==1024,"fixed model context remains accurate after an oversized prompt");
        var chunks=read(event(Json.obj("content","Hallo "),null)+event(Json.obj("content","Adis"),null)+event(Json.obj(),"stop")+"data: "+Json.write(Json.obj("choices",List.of(),"usage",Json.obj("prompt_tokens",12,"completion_tokens",3)))+"\n\ndata: [DONE]\n\n");
        CoreTests.check(chunks.size()==3&&"Hallo ".equals(Json.map(chunks.get(0).get("message")).get("content"))&&Json.bool(chunks.get(2),"done",false),"native text stream preserves deltas and completion once");
        CoreTests.check(Json.integer(chunks.get(2),"prompt_eval_count",0)==12&&Json.integer(chunks.get(2),"eval_count",0)==3,"native stream preserves context usage");
        String first=event(Json.obj("tool_calls",List.of(Json.obj("index",0,"function",Json.obj("name","files_create","arguments","{\"name\":\"a")))),null);
        String last=event(Json.obj("tool_calls",List.of(Json.obj("index",0,"function",Json.obj("arguments",".txt\",\"content\":\"hi\"}")))),"tool_calls");
        var toolChunks=read(first+last+"data: [DONE]\n\n");
        CoreTests.check(toolChunks.get(0).keySet().equals(Set.of("toolCharacters"))&&Json.integer(toolChunks.get(0),"toolCharacters",0)>0,"partial arguments expose a count only");
        var complete=toolChunks.stream().filter(c->c.containsKey("message")).toList();
        var calls=Json.list(Json.map(complete.get(0).get("message")).get("tool_calls"));
        CoreTests.check(complete.size()==1&&"a.txt".equals(Json.map(Json.map(Json.map(calls.get(0)).get("function")).get("arguments")).get("name")),"fragmented native tool arguments are emitted only after complete JSON");
        CoreTests.rejects(()->read(first),"interrupted tool stream never emits a usable call");
        String malformed=event(Json.obj("tool_calls",List.of(Json.obj("index",0,"function",Json.obj("name","files_create","arguments","[]")))),"tool_calls")+"data: [DONE]\n\n";
        CoreTests.rejects(()->read(malformed),"native array arguments rejected when an object is required");
        var limited=read(first+event(Json.obj(),"length")+"data: [DONE]\n\n");CoreTests.check(limited.stream().filter(c->c.containsKey("message")).noneMatch(c->Json.map(c.get("message")).containsKey("tool_calls")),"length cutoff never emits a partial native tool call");
        var previousCall=Json.obj("function",Json.obj("name","files_read","arguments",Json.obj("name","x.txt")));
        var source=List.<Object>of(Json.obj("role","assistant","content","","tool_calls",List.of(previousCall)),Json.obj("role","tool","content","actual result"),Json.obj("role","user","content","look","images",List.of("/9j/fixture")));
        var messages=LocalAdisModel.messages(source);
        CoreTests.check("adis_call_0".equals(Json.map(messages.get(1)).get("tool_call_id")),"native tool results match preceding assistant call ids");
        var image=Json.map(Json.list(Json.map(messages.get(2)).get("content")).get(1));CoreTests.check(Json.str(Json.map(image.get("image_url")),"url","").startsWith("data:image/jpeg;base64,"),"vision input is converted to an inline image without external upload");
        return CoreTests.checks-initial;
    }
}
