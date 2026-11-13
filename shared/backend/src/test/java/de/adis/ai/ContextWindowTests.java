package de.adis.ai;
import java.util.*;import java.nio.file.*;import java.nio.charset.StandardCharsets;import java.net.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;import com.sun.net.httpserver.HttpServer;

final class ContextWindowTests {
    static void run(Path root)throws Exception {threshold();largeScript();longAndroid(root);longWork(root);}
    static void threshold()throws Exception {
        var config=Json.obj("num_ctx",4096);var context=new ContextWindow(config);var events=new ArrayList<Map<String,Object>>();
        var messages=new ArrayList<Object>(List.of(Json.obj("role","system","content","SYSTEM_RULE_PRESERVE"),Json.obj("role","user","content","old requirement "+"a".repeat(11000)),Json.obj("role","assistant","content","confirmed progress "+"b".repeat(6000)),Json.obj("role","user","content","CURRENT_PROJECT_GOAL")));
        String original=Json.write(messages);context.prepare(messages,new ArrayList<>(),events::add);
        CoreTests.check(events.stream().anyMatch(e->"compacting".equals(Json.map(e.get("contextUsage")).get("phase"))),"90 percent context triggers an explicit automatic compaction event");
        CoreTests.check(Json.integer(context.snapshot(),"compactions",0)==1&&((Number)context.snapshot().get("percent")).doubleValue()<90,"compaction creates usable room without ending the task");
        CoreTests.check(Json.write(messages).contains("SYSTEM_RULE_PRESERVE")&&Json.write(messages).contains("CURRENT_PROJECT_GOAL"),"compaction keeps system instructions and the active user task");
        CoreTests.check(Json.write(context.read(Json.obj("query","old requirement","length",4000))).contains("old requirement")&&original.contains("old requirement"),"full earlier request remains available through scoped context_read");
        CoreTests.check(!context.checkpoint(messages).isBlank(),"compacted project progress can be persisted for the next user message");
        var below=new ContextWindow(config);var small=new ArrayList<Object>(List.of(Json.obj("role","user","content","short")));below.prepare(small,new ArrayList<>(),e->{});CoreTests.check(Json.integer(below.snapshot(),"compactions",-1)==0,"short conversations do not compress prematurely");
        below.observe(Json.obj("prompt_eval_count",1200,"eval_count",300,"contextCapacity",4096),small,List.of(),e->{});CoreTests.check(Json.integer(below.snapshot(),"usedTokens",0)==1500&&!Json.bool(below.snapshot(),"estimated",true),"real provider counts replace estimates and include generated tokens");
        var resumed=new ContextWindow(Json.obj("num_ctx",4096,"_contextUsage",context.snapshot()));CoreTests.check(Json.integer(resumed.snapshot(),"compactions",0)==1,"compression count survives a conversation reload");
        var approval=Json.obj("role","assistant","content","Build prepared","approvals",List.of(Json.obj("script","ORIGINAL_BUILD_SCRIPT","status","completed")));
        var restored=new ContextWindow(Json.obj("num_ctx",4096,"_contextHistory",List.of(approval)));
        CoreTests.check(Json.write(restored.read(Json.obj("query","ORIGINAL_BUILD_SCRIPT"))).contains("ORIGINAL_BUILD_SCRIPT"),"saved build approvals remain readable after reloading a compacted chat");
        var unicode=new ContextWindow(config);var latin=List.<Object>of(Json.obj("role","user","content","x".repeat(2000)));var chinese=List.<Object>of(Json.obj("role","user","content","图".repeat(2000)));
        CoreTests.check(unicode.estimate(chinese,List.of())>unicode.estimate(latin,List.of())*2,"context estimates account for multilingual UTF-8 text instead of undercounting non-Latin characters");
    }
    static void largeScript()throws Exception {
        String script="SCRIPT_START "+"x".repeat(19000)+" SCRIPT_END";
        var call=Json.obj("function",Json.obj("name","sandbox_prepare","arguments",Json.obj("script",script)));
        var history=new ArrayList<Object>(List.of(Json.obj("role","system","content","SYSTEM"),Json.obj("role","user","content","BUILD_GOAL"),Json.obj("role","assistant","content","","tool_calls",List.of(call)),Json.obj("role","tool","content","{\"status\":\"awaiting_user_approval\"}")));
        var context=new ContextWindow(Json.obj("num_ctx",4096));context.prepare(history,new ArrayList<>(),e->{});
        CoreTests.check(context.estimate(history,List.of())<4096*.9&&Json.write(history).contains("BUILD_GOAL"),"large historical script arguments cannot fill the next model context");
        var archived=context.read(Json.obj("query","SCRIPT_START","offset",18000,"length",4000));CoreTests.check(Json.write(archived).contains("SCRIPT_END"),"compacting historical arguments preserves full script text in the local archive");
        CoreTests.check(Json.str(Json.map(Json.map(call.get("function")).get("arguments")),"script","").equals(script),"context compaction never changes the originally executed command object");
    }
    static HttpServer fixture(AtomicInteger calls,int count)throws Exception {
        var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        mock.createContext("/api/chat",x->{try{
            x.getRequestBody().readAllBytes();int n=calls.incrementAndGet();Map<String,Object> message;
            if(n<=count){var fn=Json.obj("name","files_create","arguments",Json.obj("name","step-"+n+".txt","content","output-"+n+" "+"x".repeat(1400)));message=Json.obj("role","assistant","content","","tool_calls",List.of(Json.obj("function",fn)));}
            else message=Json.obj("role","assistant","content","Confirmed all "+count+" files.");
            byte[] b=Json.write(Json.obj("done",true,"message",message)).getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,b.length);x.getResponseBody().write(b);
        }finally{x.close();}});mock.start();return mock;
    }
    static void longAndroid(Path root)throws Exception {
        var calls=new AtomicInteger();var mock=fixture(calls,22);try(var store=new Store(root.resolve("unbounded-chat-store"))){var files=new FileService(root.resolve("unbounded-chat-files"));var chat=new ChatService(new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()),new ToolRegistry(files,store),files,new Sandbox(root.resolve("unbounded-chat-sandbox"),false));var events=new ArrayList<Map<String,Object>>();
            var reply=chat.reply("fixture",new ArrayList<>(List.of(Json.obj("role","system","content","system"),Json.obj("role","user","content","Create twenty two files"))),Json.obj("num_ctx",4096,"maxSteps",1),events::add,new AtomicBoolean());
            CoreTests.check(calls.get()==23&&files.list().size()==22&&"completed".equals(reply.get("status")),"Android chat executes twenty-two real file tools despite legacy maxSteps=1");
            CoreTests.check(events.stream().anyMatch(e->e.containsKey("contextUsage"))&&reply.containsKey("contextUsage"),"Android chat streams context usage and persists its final snapshot");
            CoreTests.check(Json.integer(Json.map(reply.get("contextUsage")),"compactions",0)>0,"long Android tool loop automatically compresses context while continuing all requested actions");
        }finally{mock.stop(0);}
    }
    static void longWork(Path root)throws Exception {
        var calls=new AtomicInteger();var mock=fixture(calls,20);try(var store=new Store(root.resolve("unbounded-work-store"))){var files=new FileService(root.resolve("unbounded-work-files"));try(var agent=new AgentService(store,new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()),new ToolRegistry(files,store))){var job=agent.start("Create twenty files","fixture",1);Map<String,Object> latest=job;long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);while(System.nanoTime()<end){latest=store.read(r->Store.find(Json.list(r.get("jobs")),job.get("id").toString()));if(!List.of("queued","running").contains(latest.get("status")))break;Thread.sleep(10);}
            CoreTests.check("completed".equals(latest.get("status"))&&calls.get()==21&&files.list().size()==20,"Work agent also continues beyond twelve steps and exposes actual file results");
            CoreTests.check(latest.containsKey("contextUsage"),"Work jobs expose the same context telemetry");
        }}finally{mock.stop(0);}
    }
}
