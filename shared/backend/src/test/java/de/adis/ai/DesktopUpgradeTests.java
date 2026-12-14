package de.adis.ai;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.IntFunction;

/** Deterministic provider/desktop fixtures; no host commands are executed here. */
public final class DesktopUpgradeTests {
    public static void run(Path root)throws Exception {profiles();strictRecovery();providerRecovery();generationRecovery();repetitionRecovery();argumentRepair(root);partialContinuation(root);desktopLoop(root,false);desktopLoop(root,true);DesktopContextTests.run();}
    static void argumentRepair(Path root)throws Exception {
        for(boolean early:List.of(true,false)){
            var requests=Collections.synchronizedList(new ArrayList<Map<String,Object>>());var counter=new AtomicInteger();
            var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);mock.createContext("/",x->{try{
                var request=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));requests.add(request);int n=counter.incrementAndGet();
                var args=n==1?Json.obj("files",List.of("wrong-object-type")):Json.obj("files",List.of(Json.obj("name","one.txt","content","one"),Json.obj("name","two.txt","content","two")));
                var calls=n>2?List.of():List.of(Json.obj("name","files_create_batch","arguments",args));
                String encoded=early?Json.write(Json.obj("calls",calls,"content",n>2?"done":"")):Json.write(Json.obj("content",n>2?"done":"","calls",calls));
                if(n>1){var properties=Json.map(Json.map(request.get("format")).get("properties"));encoded=properties.containsKey("files")?Json.write(args):Json.write(Json.obj("name",n==2?"files_create_batch":"__answer__","content",n==2?"":"done"));}
                if(early&&n==1)encoded=encoded.substring(0,encoded.lastIndexOf(",\"content\""));
                byte[] bytes=Json.write(Json.obj("done",!early||n!=1,"message",Json.obj("content",encoded))).getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
            }finally{x.close();}});mock.start();
            try(var store=new Store(root.resolve("typed-store-"+early))){
                var files=new FileService(root.resolve("typed-files-"+early));var registry=new ToolRegistry(files,store);var chat=new ChatService(new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()),registry,files,new Sandbox(root.resolve("typed-disabled-"+early),false));
                var result=chat.reply("qwen3.5:4b",new ArrayList<>(List.of(Json.obj("role","system","content","fixture"),Json.obj("role","user","content","create two files"))),Json.obj("num_ctx",8192),e->{},new AtomicBoolean());
                CoreTests.check("completed".equals(result.get("status"))&&requests.size()==4,"invalid "+(early?"early":"complete")+" tool arguments repair without terminating the task");
                CoreTests.check(Json.map(Json.map(requests.get(1).get("format")).get("properties")).keySet().equals(Set.of("name","content"))&&Json.map(Json.map(requests.get(2).get("format")).get("properties")).containsKey("files"),"tool selection and exact real argument schema are generated separately");
                CoreTests.check(Json.write(requests.get(1).get("messages")).contains("$.files[0]")&&Json.write(requests.get(1).get("messages")).contains("files_create_batch"),"repair receives exact real tool and parameter path");
                CoreTests.check(Files.readString(files.path("one.txt")).equals("one")&&Files.readString(files.path("two.txt")).equals("two")&&files.list().size()==2,"only the corrected real batch creates exactly the two requested files");
                long executions=store.read(r->Json.list(r.get("audit")).stream().map(Json::map).filter(a->"tool.start".equals(a.get("action"))&&"files_create_batch".equals(a.get("id"))).count());
                CoreTests.check(executions==1,"invalid generation never executes or duplicates a file action");
            }finally{mock.stop(0);}
        }
    }
    static void repetitionRecovery()throws Exception {
        CoreTests.check(Ollama.generationFailure(new IOException("prediction aborted, token repeat limit reached"))&&!Ollama.repetitionFailure(new IOException("connection reset")),"identified provider repetition error is recoverable without treating network failures as model loops");
        for(boolean persistent:List.of(false,true)){
            var requests=Collections.synchronizedList(new ArrayList<Map<String,Object>>());var count=new AtomicInteger();
            var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);mock.createContext("/",x->{try{
                var request=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));requests.add(request);
                String response=persistent||count.incrementAndGet()==1?Json.write(Json.obj("error","prediction aborted, token repeat limit reached")):Json.write(Json.obj("done",true,"message",Json.obj("content",Json.write(Json.obj("calls",List.of(Json.obj("name","desktop_tool","arguments",Json.obj("action","doctor","arguments",Json.obj()))),"content","")))));
                byte[] bytes=response.getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
            }finally{x.close();}});mock.start();
            try{
                var ollama=new Ollama("http://127.0.0.1:"+mock.getAddress().getPort());Map<String,Object> result=null;boolean rejected=false;
                try{result=ollama.chat("qwen3.5:4b",List.of(Json.obj("role","system","content","fixture"),Json.obj("role","user","content","doctor")),Json.obj("agentUnbounded",true),List.of(DesktopBridge.definition()),s->{},new AtomicBoolean());}catch(IOException error){if(!Ollama.repetitionFailure(error))throw error;rejected=true;}
                CoreTests.check(requests.size()==2&&requests.get(0).get("format") instanceof Map<?,?>&&!Json.map(Json.map(Json.map(Json.map(requests.get(1).get("format")).get("properties")).get("calls")).get("items")).containsKey("anyOf"),"repetition retry uses compact envelope grammar with local argument validation");
                CoreTests.check(Boolean.FALSE.equals(requests.get(1).get("think"))&&Json.integer(Json.map(requests.get(1).get("options")),"num_predict",0)==-1,"repetition repair uses direct output without inventing a new output limit");
                CoreTests.check(persistent?rejected:Json.bool(result,"generationRecovery",false)&&Json.list(result.get("tool_calls")).size()==1,"repetition recovery returns only a complete validated call and does not repeat failed transport forever");
                if(!persistent){ollama.chat("qwen3.5:4b",List.of(Json.obj("role","user","content","doctor again")),Json.obj("agentUnbounded",true),List.of(DesktopBridge.definition()),s->{},new AtomicBoolean());CoreTests.check(requests.size()==3&&requests.get(1).get("format").equals(requests.get(2).get("format")),"subsequent model calls retain the working validated transport instead of repeating the failing grammar");}
            }finally{mock.stop(0);}
        }
    }
    public static void main(String[] args)throws Exception {run(Files.createTempDirectory("adis-desktop-upgrade-"));System.out.println("Desktop upgrade checks passed: "+CoreTests.checks);}
    static void profiles()throws Exception {
        var toggle=Json.obj("thinking",Json.obj("values",List.of(false,true)));
        var medium=DesktopReasoning.profile("qwen3.5:4b","medium",toggle);var ultra=DesktopReasoning.profile("qwen3.5:4b","ultra",toggle);
        CoreTests.check(Boolean.TRUE.equals(ultra.get("nativeThink"))&&"toggle-and-instructions".equals(ultra.get("mode")),"Qwen effort uses its real boolean think control");
        CoreTests.check(Json.integer(ultra,"maxOutputTokens",0)==-1&&Json.integer(medium,"maxOutputTokens",0)==-1&&Json.integer(DesktopReasoning.profile("qwen3.5:4b","high",toggle),"maxOutputTokens",0)==-1,"all desktop effort levels remove the fixed output token cap");
        CoreTests.check(!ultra.get("instruction").equals(medium.get("instruction")),"effort instructions remain distinct without truncating answers");
        var named=DesktopReasoning.profile("gpt-oss","ultra",Json.obj("thinking",Json.obj("values",List.of("low","medium","high"))));
        CoreTests.check("high".equals(named.get("nativeThink")),"ultra maps to highest supported named level rather than inventing a native value");
        CoreTests.check(Boolean.FALSE.equals(DesktopReasoning.profile("fixture","high",Json.obj("thinking",Json.obj("values",List.of(false)))).get("nativeThink")),"model without thinking is not falsely enabled");
        CoreTests.rejects(()->DesktopReasoning.validate("infinite"),"unknown reasoning profile rejected");
    }
    static void strictRecovery()throws Exception {
        var definitions=List.<Object>of(DesktopBridge.definition());
        String good=Json.write(Json.obj("content","","calls",List.of(Json.obj("name","desktop_tool","arguments",Json.obj("action","shell.exec","arguments",Json.obj("shell","cmd","script","echo <xml>"))))));
        var result=ToolCallRecovery.decode(good,definitions);
        CoreTests.check(Json.list(result.get("tool_calls")).size()==1,"strict JSON recovery preserves allowed tool and literal XML inside an argument");
        CoreTests.rejects(()->ToolCallRecovery.decode("<tool_call><function>broken",definitions),"raw malformed XML is never executed as a tool");
        CoreTests.rejects(()->ToolCallRecovery.decode(good.replace("desktop_tool","unregistered"),definitions),"recovery rejects unregistered function");
        CoreTests.rejects(()->ToolCallRecovery.decode(good.replace("shell.exec","system.all"),definitions),"recovery validates the real action enum");
        CoreTests.rejects(()->ToolCallRecovery.decode("{\"content\":\"x\",\"calls\":[],\"execute\":\"bad\"}",definitions),"recovery rejects unknown envelope fields");
        CoreTests.check(ToolCallRecovery.parserFailure(new IOException("XML syntax error on line 9: unexpected EOF"))&&!ToolCallRecovery.parserFailure(new IOException("connection reset")),"parser recovery is limited to the identified upstream parser error");
        CoreTests.check(DesktopBridge.TOOLS.containsAll(Set.of("app.list","app.open","mcp.discover","mcp.import","mcp.connect","mcp.describe","computer.start")),"desktop exposes the implemented app MCP and computer action contract");
    }
    static void providerRecovery()throws Exception {
        var requests=Collections.synchronizedList(new ArrayList<Map<String,Object>>());
        var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        mock.createContext("/",x->{try{String response;
            if(x.getRequestURI().getPath().equals("/api/show"))response=Json.write(Json.obj("thinking",Json.obj("values",List.of(false,true))));
            else{var request=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));requests.add(request);
                if(request.containsKey("tools"))response=Json.write(Json.obj("error","XML syntax error on line 9: unexpected EOF"));
                else response=Json.write(Json.obj("done",true,"message",Json.obj("content",Json.write(Json.obj("content","","calls",List.of(Json.obj("name","desktop_tool","arguments",Json.obj("action","doctor","arguments",Json.obj()))))))));
            }byte[] bytes=response.getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
        }finally{x.close();}});mock.start();
        try{var ollama=new Ollama("http://127.0.0.1:"+mock.getAddress().getPort());var messages=List.<Object>of(Json.obj("role","system","content","test"),Json.obj("role","user","content","doctor"));var settings=Json.obj("desktopReasoning","ultra");var definitions=List.<Object>of(DesktopBridge.definition());
            var result=ollama.chat("fixture-parser",messages,settings,definitions,s->{},new AtomicBoolean());
            CoreTests.check(Json.bool(result,"parserRecovery",false)&&Json.list(result.get("tool_calls")).size()==1,"upstream XML failure recovers to one validated call over actual HTTP fixture");
            CoreTests.check(requests.size()==2&&requests.get(0).containsKey("tools")&&!requests.get(1).containsKey("tools")&&requests.get(1).get("format") instanceof Map<?,?>,"fallback bypasses native XML parser using real JSON-schema format");
            CoreTests.check(Boolean.TRUE.equals(requests.get(1).get("think"))&&requests.stream().allMatch(r->Json.integer(Json.map(r.get("options")),"num_predict",0)==-1),"native and JSON recovery requests use unlimited num_predict while preserving reasoning");
            ollama.chat("fixture-parser",messages,settings,definitions,s->{},new AtomicBoolean());
            CoreTests.check(requests.size()==3&&!requests.get(2).containsKey("tools"),"recovered model uses validated transport on subsequent calls without repeated parser failures");
        }finally{mock.stop(0);}
    }
    static void generationRecovery()throws Exception {
        for(boolean structured:List.of(false,true)){
            var requests=Collections.synchronizedList(new ArrayList<Map<String,Object>>());var output=new StringBuilder();var generation=new AtomicInteger();
            var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);mock.createContext("/",x->{try{
                String response;
                if(x.getRequestURI().getPath().equals("/api/show"))response=Json.write(Json.obj("thinking",Json.obj("values",List.of(false,true))));
                else{var request=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));requests.add(request);
                    if(structured&&request.containsKey("tools"))response=Json.write(Json.obj("error","XML syntax error on line 9: unexpected EOF"));
                    else if(generation.incrementAndGet()==1)response=Json.write(Json.obj("done",true,"done_reason","length","message",structured?Json.obj("content","{\"calls\":[{\"name\":\"desktop_tool\""):Json.obj("thinking","private fixture reasoning","content","")));
                    else response=Json.write(Json.obj("done",true,"done_reason","stop","message",Json.obj("content",structured?Json.write(Json.obj("content","","calls",List.of(Json.obj("name","desktop_tool","arguments",Json.obj("action","doctor","arguments",Json.obj()))))):"Antwort vollständig.")));
                }byte[] bytes=response.getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
            }finally{x.close();}});mock.start();
            try{
                var ollama=new Ollama("http://127.0.0.1:"+mock.getAddress().getPort());var result=ollama.chat("qwen3.5:4b",List.of(Json.obj("role","system","content","fixture"),Json.obj("role","user","content","complete task")),Json.obj("desktopReasoning","ultra"),structured?List.of(DesktopBridge.definition()):List.of(),output::append,new AtomicBoolean());
                CoreTests.check(Json.bool(result,"generationRecovery",false)&&generation.get()==2,"incomplete "+(structured?"JSON":"thinking-only")+" generation recovers automatically once");
                CoreTests.check(requests.stream().allMatch(r->Json.integer(Json.map(r.get("options")),"num_predict",0)==-1)&&Boolean.FALSE.equals(requests.get(requests.size()-1).get("think")),"recovery keeps unlimited output and exits exhausted thinking instead of repeating the cap");
                CoreTests.check(structured?Json.list(result.get("tool_calls")).size()==1:"Antwort vollständig.".equals(result.get("content")),"only complete validated output is returned after generation recovery");
                CoreTests.check(!output.toString().contains("private fixture")&&!output.toString().contains("{\"calls\""),"private thoughts and partial tool JSON are never displayed or dispatched");
            }finally{mock.stop(0);}
        }
    }
    static void partialContinuation(Path root)throws Exception {
        var requests=Collections.synchronizedList(new ArrayList<String>());var count=new AtomicInteger();
        var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);mock.createContext("/",x->{try{requests.add(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));int n=count.incrementAndGet();byte[] bytes=Json.write(Json.obj("done",true,"done_reason",n==1?"length":"stop","message",Json.obj("role","assistant","content",n==1?"Teil eins. ":"Teil zwei."))).getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);}finally{x.close();}});mock.start();
        var bridge=new DesktopBridge();String id=Store.id();bridge.open(id,"continuation");
        try(var store=new Store(root.resolve("continuation-store"))){var files=new FileService(root.resolve("continuation-files"));var chat=new ChatService(new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()),new ToolRegistry(files,store),files,new Sandbox(root.resolve("continuation-disabled"),false));
            var result=chat.reply("fixture",new ArrayList<>(List.of(Json.obj("role","system","content","fixture"),Json.obj("role","user","content","task"))),Json.obj("maxSteps",1),e->{},new AtomicBoolean(),null,"","continuation",bridge,id);
            CoreTests.check(count.get()==2&&"Teil eins. Teil zwei.".equals(result.get("content")),"provider-truncated desktop text is automatically continued without losing the first part");
            CoreTests.check(requests.get(1).contains("Setze die gerade unterbrochene Antwort"),"continuation keeps explicit history and does not pretend the truncated first segment was complete");
        }finally{mock.stop(0);bridge.close(id,"continuation");}
    }
    static void desktopLoop(Path root,boolean failures)throws Exception {
        var count=new AtomicInteger();var requests=Collections.synchronizedList(new ArrayList<String>());
        IntFunction<Map<String,Object>> response=n->{
            String action;Map<String,Object> args;
            if(!failures){if(n>13)return Json.obj("role","assistant","content","Fertig nach dreizehn Werkzeugschritten.");action="doctor";args=Json.obj();}
            else{if(n>5)return Json.obj("role","assistant","content","Korrigiert und geprüft.");action=n==4?"doctor":"shell.exec";args=action.equals("doctor")?Json.obj():Json.obj("shell","powershell","script",n<=2?"exit 1":n==3?"exit 2":"Write-Output success");}
            return Json.obj("role","assistant","content","","tool_calls",List.of(Json.obj("function",Json.obj("name","desktop_tool","arguments",Json.obj("action",action,"arguments",args)))));
        };
        var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);mock.createContext("/",x->{try{requests.add(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));byte[] bytes=Json.write(Json.obj("done",true,"message",response.apply(count.incrementAndGet()))).getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);}finally{x.close();}});mock.start();
        var bridge=new DesktopBridge();String session=Store.id();bridge.open(session,"fixture");var done=new AtomicBoolean();var localCalls=new AtomicInteger();var worker=Executors.newSingleThreadExecutor();
        var pump=worker.submit(()->{String handled="";while(!done.get()){var poll=bridge.poll(session,"fixture");if(poll.get("command") instanceof Map<?,?>){var c=Json.map(poll.get("command"));String id=c.get("id").toString();if(!id.equals(handled)){handled=id;localCalls.incrementAndGet();var request=Json.map(c.get("arguments"));var a=Json.map(request.get("arguments"));boolean ok=!Json.str(a,"script","").startsWith("exit");bridge.complete(session,"fixture",id,Json.obj("ok",ok,"output",ok?"confirmed success":"exitCode 1: fixture dependency missing"));}}Thread.sleep(2);}return null;});
        try(var store=new Store(root.resolve(failures?"repair-loop":"long-loop"))){var files=new FileService(root.resolve(failures?"repair-files":"long-files"));var chat=new ChatService(new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()),new ToolRegistry(files,store),files,new Sandbox(root.resolve("disabled"),false));
            var result=chat.reply("fixture",new ArrayList<>(List.of(Json.obj("role","system","content",DesktopBridge.instructions()),Json.obj("role","user","content","Führe die Prüfaufgabe aus"))),Json.obj("maxSteps",1),e->{},new AtomicBoolean(),null,"","fixture",bridge,session);
            CoreTests.check("completed".equals(result.get("status")),failures?"repair loop reaches confirmed completion":"desktop loop completes beyond old step cap");
            if(!failures)CoreTests.check(localCalls.get()==13&&count.get()==14,"desktop performs thirteen real client exchanges despite maxSteps=1");
            else{
                CoreTests.check(localCalls.get()==4&&count.get()==6,"unchanged failed script is not blindly executed again");
                CoreTests.check(requests.get(1).contains("correct-cause")&&requests.get(3).contains("targeted-diagnosis"),"actual failure results request correction then targeted diagnosis");
                CoreTests.check(requests.get(2).contains("nicht blind wiederholt"),"model receives explicit feedback when a replay is skipped");
            }
        }finally{done.set(true);try{pump.get(2,TimeUnit.SECONDS);}finally{worker.shutdownNow();mock.stop(0);bridge.close(session,"fixture");}}
    }
}
