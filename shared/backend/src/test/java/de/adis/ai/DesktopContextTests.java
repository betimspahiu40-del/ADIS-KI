package de.adis.ai;

import com.sun.net.httpserver.HttpServer;
import java.net.*;import java.nio.charset.StandardCharsets;import java.util.*;import java.util.concurrent.atomic.*;

/** Regression coverage for real-world large MCP catalogs and streaming calls. */
final class DesktopContextTests {
    static void run()throws Exception {prefix();context();streaming();qwenTransport();mcpRouting();boundTools();fileWriting();fileRevisions();}
    static void fileRevisions()throws Exception {
        var revisions=new DesktopFileRevisions();
        String old="a".repeat(64),next="b".repeat(64);
        var read=DesktopBridge.readFileRequest(Json.obj("path","./one.js"));
        revisions.observe(read,Json.obj("ok",true,"output",Json.write(Json.obj("result",
                Json.obj("content","actual","sha256",old,"offset",0,"truncated",false)))));
        var batch=DesktopBridge.writeFilesRequest(Json.obj("files",List.of(
                Json.obj("path","one.js","content","changed","expectedHash","invented"),
                Json.obj("path","new.js","content","new","expectedHash",null))));
        var files=Json.list(Json.map(revisions.bind(batch).get("arguments")).get("files"));
        CoreTests.check(old.equals(Json.map(files.get(0)).get("expectedHash"))&&Json.map(files.get(1)).get("expectedHash")==null,
                "desktop batch uses the confirmed hash for the existing file and leaves the new file hash empty");
        revisions.observe(batch,Json.obj("ok",false,"output",Json.write(Json.obj("result",Json.obj("files",List.of(
                Json.obj("path","one.js","ok",true,"result",Json.obj("sha256",next)),
                Json.obj("path","new.js","ok",false,"error","conflict")))))));
        files=Json.list(Json.map(revisions.bind(batch).get("arguments")).get("files"));
        CoreTests.check(next.equals(Json.map(files.get(0)).get("expectedHash"))&&Json.map(files.get(1)).get("expectedHash")==null,
                "partial desktop batch remembers the written revision only for the confirmed file");
        revisions.observe(Json.obj("action","file.write","arguments",Json.obj("path","one.js")),Json.obj("ok",false,"output","conflict"));
        CoreTests.check(revisions.bind(batch).equals(batch)&&new DesktopFileRevisions().bind(batch).equals(batch),
                "a conflict clears the cached revision and revisions never cross turns");
        revisions.observe(read,Json.obj("ok",true,"output",Json.write(Json.obj("result",
                Json.obj("content","excerpt","sha256",old,"offset",100,"truncated",true)))));
        files=Json.list(Json.map(revisions.bind(batch).get("arguments")).get("files"));
        CoreTests.check(old.equals(Json.map(files.get(0)).get("expectedHash")),
                "a verified range read supplies the whole-file hash returned by the desktop runner");
    }
    static void fileWriting()throws Exception {
        CoreTests.check(DesktopBridge.fileTask("Erstelle eine Offline-App im Projekt")&&
                !DesktopBridge.fileTask("Was steht in dieser Datei?"),"desktop file transport is selected for building, not reading");
        CoreTests.check(DesktopUiVerification.forRequest("Korrigiere die App: Der Klick auf den Button funktioniert nicht. Bearbeite app.js.")==null,
                "describing a broken button in a source repair does not open a screen-sharing session");
        CoreTests.check(DesktopUiVerification.forRequest("Erstelle die App und klicke danach auf den Button im Testfenster.")!=null,
                "an explicit input request after app creation still requires actual desktop verification");
        var files=List.of(Json.obj("path","index.html","content","<h1>Werkstatt</h1>","expectedHash",null),
                Json.obj("path","app.js","content","const local = true;"));
        var args=Json.obj("files",files);
        var request=DesktopBridge.writeFilesRequest(args);
        CoreTests.check("file.writeBatch".equals(request.get("action"))&&args.equals(request.get("arguments")),
                "validated file writes use the original scoped desktop batch action");
        CoreTests.rejects(()->DesktopBridge.writeFilesRequest(Json.obj("files",List.of())),
                "desktop file write requires at least one complete file");
        CoreTests.rejects(()->DesktopBridge.writeFilesRequest(Json.obj("files",List.of(Json.obj("path","app.js")))),
                "desktop file write rejects missing content");
        CoreTests.rejects(()->DesktopBridge.writeFilesRequest(Json.obj("files",List.of(Json.obj(
                "path","app.js","content","actual","expectedHash",17)))),
                "desktop file write rejects an invalid concurrency hash before contacting the client");
        CoreTests.check(DesktopBridge.readFileRequest(Json.obj("path","app.js")).equals(
                Json.obj("action","file.read","arguments",Json.obj("path","app.js"))),
                "desktop file reads keep the existing scoped runner action and use one relative path");
        CoreTests.rejects(()->DesktopBridge.readFileRequest(Json.obj("path",List.of("index.html","app.js"))),
                "desktop file read schema rejects a list in the path argument");
        var workspace=java.nio.file.Path.of("workspace").toAbsolutePath();
        var absolute=DesktopBridge.readFileRequest(Json.obj("path",workspace.resolve("app.js").toString()));
        CoreTests.check(Json.map(DesktopBridge.scopeFileRequest(absolute,workspace.toString()).get("arguments")).get("path").equals("app.js"),
                "an absolute path inside the active project becomes a relative runner path");
        var outside=DesktopBridge.readFileRequest(Json.obj("path",workspace.resolve("../private.txt").toString()));
        CoreTests.rejects(()->DesktopBridge.scopeFileRequest(outside,workspace.toString()),
                "scope conversion does not accept a path outside the active project");
        var batch=DesktopBridge.writeFilesRequest(Json.obj("files",List.of(Json.obj(
                "path",workspace.resolve("index.html").toString(),"content","actual"),files.get(1))));
        var scoped=Json.list(Json.map(DesktopBridge.scopeFileRequest(batch,workspace.toString()).get("arguments")).get("files"));
        CoreTests.check(Json.map(scoped.get(0)).get("path").equals("index.html")&&scoped.get(1).equals(files.get(1)),
                "batch normalization preserves the companion file and the batch write action");
    }
    static void prefix()throws Exception {
        var defs=List.<Object>of(DesktopBridge.definition());
        String call=Json.write(Json.obj("calls",List.of(Json.obj("name","desktop_tool","arguments",Json.obj("action","shell.exec","arguments",Json.obj("script","literal ] } \\\" [ {", "shell","cmd"))))));
        // Deliberately no outer closing object or prose: only the calls array matters.
        String prefix=call.substring(0,call.length()-1);var scan=new ToolCallRecovery.CallsPrefix();Map<String,Object> ready=null;
        boolean partialSafe=true;for(int i=0;i<prefix.length();i++){var result=scan.add(prefix.substring(i,i+1),defs);if(i<prefix.length()-1)partialSafe&=result==null;else ready=result;}
        CoreTests.check(partialSafe,"partial calls never escape incremental validation at any chunk boundary");
        CoreTests.check(ready!=null&&Json.list(ready.get("tool_calls")).size()==1,"closed calls array preserves escaped delimiters in scripts");
        CoreTests.check(new ToolCallRecovery.CallsPrefix().add("{\"calls\":[]",defs)==null,"empty calls wait for the complete final answer");
        CoreTests.rejects(()->new ToolCallRecovery.CallsPrefix().add(prefix.replace("shell.exec","system.all"),defs),"early call enforces actual action enum");
        CoreTests.rejects(()->new ToolCallRecovery.CallsPrefix().add(prefix.replace("desktop_tool","unknown"),defs),"early call rejects unknown tools");
        CoreTests.rejects(()->new ToolCallRecovery.CallsPrefix().add(prefix.replace("\"name\":\"desktop_tool\"","\"extra\":1,\"name\":\"desktop_tool\""),defs),"early call rejects extra fields");
        CoreTests.check(new ArrayList<>(Json.map(ToolCallRecovery.schema(defs).get("properties")).keySet()).equals(List.of("calls","content")),"schema puts validated calls before optional commentary");
    }
    static void context()throws Exception {
        var args=Json.obj("action","mcp.connect","arguments",Json.obj("server","fixture"));var raw=Json.obj("ok",true,"output","x".repeat(18000));var small=DesktopModelContext.toolResult(args,raw);
        CoreTests.check(Json.write(small).length()<600&&Json.str(raw,"output","").length()==18000,"model gets compact connection facts while UI keeps original catalog");
        var tool=Json.obj("name","inspect","description","long description","inputSchema",Json.obj("type","object","properties",Json.obj("id",Json.obj("type","string","description","long")),"required",List.of("id"),"additionalProperties",false));
        var schema=DesktopModelContext.toolResult(Json.obj("action","mcp.describe","arguments",Json.obj("name","inspect")),Json.obj("ok",true,"output",Json.write(Json.obj("ok",true,"result",List.of(tool)))));
        String encoded=Json.write(schema);CoreTests.check(encoded.contains("required")&&encoded.contains("additionalProperties")&&!encoded.contains("description"),"targeted schema retains parameter constraints");
        Json.map(Json.map(tool.get("inputSchema")).get("properties")).put("description",Json.obj("type","string"));
        var named=DesktopModelContext.toolResult(Json.obj("action","mcp.describe","arguments",Json.obj("name","inspect")),Json.obj("ok",true,"output",Json.write(Json.obj("ok",true,"result",List.of(tool)))));
        var actualTool=Json.map(Json.list(Json.map(Json.read(Json.str(named,"output",""))).get("result")).get(0));
        CoreTests.check(Json.map(Json.map(actualTool.get("inputSchema")).get("properties")).containsKey("description"),"schema compaction preserves actual parameters named description");
        var history=new ArrayList<Object>(List.of(Json.obj("role","system","content","SYSTEM RULES"),Json.obj("role","user","content","USER GOAL")));
        for(int i=0;i<9;i++){history.add(Json.obj("role","assistant","thinking","t".repeat(3000),"tool_calls",List.of(Json.obj("function",Json.obj("name","desktop_tool","arguments",Json.obj("action","mcp.call","arguments",Json.obj("name","read"+i)))))));history.add(Json.obj("role","tool","content",Json.write(Json.obj("ok",i!=0,"output","confirmed"+i+"x".repeat(2000)))));}
        String before=Json.write(history),after=Json.write(DesktopModelContext.prepare(history,Json.obj("num_ctx",8192),List.of(DesktopBridge.definition())));
        CoreTests.check(after.length()<before.length()/2&&after.contains("SYSTEM RULES")&&after.contains("USER GOAL")&&after.contains("confirmed8"),"long loops retain system goal and recent real results within a compact context");
        CoreTests.check(Json.write(history).equals(before),"context preparation never mutates original history or audit data");
        var recent=new ArrayList<Object>(List.of(Json.obj("role","system","content","SYSTEM RULES"),Json.obj("role","user","content","USER GOAL"),Json.obj("role","assistant","content","read"),Json.obj("role","tool","content",Json.write(Json.obj("ok",true,"output","x".repeat(24000))))));
        String bounded=Json.write(DesktopModelContext.prepare(recent,Json.obj("num_ctx",8192),List.of(DesktopBridge.definition())));
        int budget=Math.max(6000,8192*3-Json.write(List.of(DesktopBridge.definition())).length()*3/2-2000);
        CoreTests.check(bounded.length()<=budget&&bounded.contains("SYSTEM RULES")&&bounded.contains("USER GOAL")&&bounded.contains("contextPreview"),"a single oversized newest MCP result cannot evict the system prompt or current goal");
    }
    static void streaming()throws Exception {
        var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);var stop=new AtomicBoolean();
        mock.createContext("/",x->{try{String body=new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);String response;
            if(x.getRequestURI().getPath().equals("/api/show"))response="{}";
            else if(body.contains("\"tools\":"))response=Json.write(Json.obj("error","XML syntax error on line 9: unexpected EOF"));
            else{response=Json.write(Json.obj("message",Json.obj("content",Json.write(Json.obj("calls",List.of(Json.obj("name","desktop_tool","arguments",Json.obj("action","doctor","arguments",Json.obj()))))).replaceFirst("}\\z",",\"content\":\""))));
                x.sendResponseHeaders(200,0);x.getResponseBody().write((response+"\n").getBytes(StandardCharsets.UTF_8));x.getResponseBody().flush();
                // Provider never closes the prose; client must close after valid calls.
                while(!stop.get())Thread.sleep(10);return;}
            byte[] bytes=response.getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
        }catch(Exception ignored){}finally{x.close();}});mock.start();
        long start=System.nanoTime();try{var result=new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()).chat("fixture",List.of(Json.obj("role","user","content","check")),Json.obj("desktopReasoning","medium"),List.of(DesktopBridge.definition()),s->{},new AtomicBoolean());
            CoreTests.check(Json.bool(result,"earlyValidatedCall",false)&&Json.list(result.get("tool_calls")).size()==1,"complete call dispatches even if provider never finishes optional commentary");
            CoreTests.check(System.nanoTime()-start<5_000_000_000L,"streaming call does not wait for an output limit or timeout");
        }finally{stop.set(true);mock.stop(0);}
    }
    static void qwenTransport()throws Exception {
        var requests=new ArrayList<Map<String,Object>>();var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        mock.createContext("/",x->{try{String response="{}";if(x.getRequestURI().getPath().equals("/api/chat")){var request=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));requests.add(request);int n=requests.size();response=Json.write(Json.obj("done",true,"done_reason",n<3?"length":"stop","message",Json.obj("content",n<3?"{\"calls\":[{\"name\":":"{\"calls\":[{\"name\":\"desktop_tool\",\"arguments\":{\"action\":\"mcp.list\",\"arguments\":{}}}],\"content\":\"\"}")));}byte[] bytes=response.getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);}finally{x.close();}});mock.start();
        try{var result=new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()).chat("qwen3.5:4b",List.of(Json.obj("role","user","content","read MCP")),Json.obj("desktopReasoning","ultra","num_ctx",8192),List.of(DesktopBridge.definition()),s->{},new AtomicBoolean());
            CoreTests.check(requests.size()==3&&requests.stream().noneMatch(r->r.containsKey("tools")),"Qwen desktop bypasses unreliable native XML from its first step");
            CoreTests.check(Boolean.FALSE.equals(requests.get(0).get("think"))&&Boolean.FALSE.equals(Json.map(result.get("reasoningProfile")).get("effectiveNativeThink")),"Qwen structured compatibility mode is reported honestly instead of claiming active native thinking");
            CoreTests.check(requests.get(0).get("format") instanceof Map<?,?>&&requests.get(2).get("format") instanceof Map<?,?>&&!requests.get(0).get("format").equals(requests.get(2).get("format")),"exhausted schema generation tries a distinct compact envelope while retaining runtime validation");
            CoreTests.check(Json.integer(Json.map(requests.get(1).get("options")),"num_ctx",0)==8192&&Boolean.FALSE.equals(requests.get(1).get("think")),"generation recovery preserves the reported context capacity and avoids exhausted thinking");
            CoreTests.check(Json.bool(result,"generationRecovery",false)&&Json.bool(result,"earlyValidatedCall",false),"recovery returns exactly one fully validated call without executing any failed prefix");
        }finally{mock.stop(0);}
    }
    static void mcpRouting()throws Exception {
        var defs=DesktopBridge.mcpDefinitions();String good=Json.write(Json.obj("calls",List.of(Json.obj("name","mcp_describe","arguments",Json.obj("server","verified-server","name","read"))),"content",""));
        CoreTests.check(Json.list(ToolCallRecovery.decode(good,defs).get("tool_calls")).size()==1,"focused MCP schema accepts the actual offered discovery contract");
        CoreTests.rejects(()->ToolCallRecovery.decode(good.replace("\"server\":\"verified-server\",",""),defs),"MCP transport rejects missing server IDs before execution");
        CoreTests.rejects(()->ToolCallRecovery.decode(good.replace("mcp_describe","app_open"),defs),"focused MCP transport rejects unrelated function names");
        var request=Json.obj("action","mcp.connect","arguments",Json.obj("server","verified-server"));var original=Json.obj("ok",true,"output","{}");
        var listing=Json.obj("ok",true,"output",Json.write(Json.obj("ok",true,"result",List.of(Json.obj("id","other","allowedTools",List.of("not_authorized_here")),Json.obj("id","verified-server","allowedTools",List.of("list_roblox_studios","search_game_tree"))))));
        String compact=Json.write(DesktopModelContext.connected(request,original,listing));
        CoreTests.check(compact.contains("search_game_tree")&&compact.contains("list_roblox_studios")&&!compact.contains("not_authorized_here"),"connection metadata uses only actual allowed tool names from the matching server");
        var missing=DesktopModelContext.toolResult(Json.obj("action","mcp.describe","arguments",Json.obj("name","imaginary")),Json.obj("ok",true,"output","{\"ok\":true,\"result\":[]}"));
        CoreTests.check(!Json.bool(missing,"ok",true),"empty schema cannot be mistaken for a verified MCP tool");
        var read=DesktopModelContext.toolResult(Json.obj("action","mcp.call","arguments",Json.obj("server","verified-server","name","read")),Json.obj("ok",true,"output",Json.write(Json.obj("ok",true,"result",Json.obj("content",List.of(Json.obj("type","text","text","[{\"name\":\"Baseplate\"}]")),"isError",false)))));
        CoreTests.check(read.get("result") instanceof List<?>&&Json.str(Json.map(Json.list(read.get("result")).get(0)),"name","").equals("Baseplate")&&!read.containsKey("output"),"MCP text JSON becomes actual structured model data rather than repeatedly escaped strings");
    }
    static void boundTools()throws Exception {
        var bridge=new DesktopMcpTools();var defs=new ArrayList<>(DesktopBridge.mcpDefinitions());var schema=ToolRegistry.schema("studio_id","string");
        var describe=Json.obj("action","mcp.describe","arguments",Json.obj("server","actual-server","name","actual_read"));
        var reply=Json.obj("ok",true,"output",Json.write(Json.obj("ok",true,"result",List.of(Json.obj("name","actual_read","description","Read actual state","inputSchema",schema)))));
        CoreTests.check(bridge.register(describe,reply,defs).isBlank()&&!bridge.prerequisite().isBlank(),"studio-dependent tool cannot be registered before real instance discovery");
        bridge.observe(Json.obj("action","mcp.call","arguments",Json.obj("server","actual-server","name","list_roblox_studios")),Json.obj("ok",true,"output","{\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"studios\\\":[{\\\"id\\\":\\\"actual-studio\\\"}]}\"}]}}"));
        String name=bridge.register(describe,reply,defs);CoreTests.check(!name.isBlank()&&bridge.get(name)!=null,"only an actually described MCP schema becomes a callable function");
        var request=bridge.request(name,Json.obj("studio_id","actual-studio"));var args=Json.map(Json.map(request.get("arguments")).get("arguments"));
        CoreTests.check("actual-server".equals(args.get("server"))&&"actual_read".equals(args.get("name")),"MCP function is bound to the verified server and real tool name");
        CoreTests.rejects(()->bridge.request(name,Json.obj()),"bound MCP function enforces actual required arguments");
        CoreTests.rejects(()->bridge.request(name,Json.obj("studio_id","actual-server")),"server ID cannot be passed as an unobserved Studio ID");
        CoreTests.rejects(()->bridge.request(name,Json.obj("studio_id","actual-studio","server","different")),"model cannot override a bound server through extra arguments");
        CoreTests.rejects(()->new DesktopMcpTools().request(name,Json.obj("studio_id","x")),"MCP bindings cannot leak into a different chat execution");
        String encoded=Json.write(defs);CoreTests.check(!encoded.contains("\"name\":\"mcp_call\"")&&encoded.contains(name),"schema-bound function replaces ambiguous generic nested MCP calls");
        var other=Json.obj("action","mcp.describe","arguments",Json.obj("server","other-server","name","actual_read"));
        bridge.observe(Json.obj("action","mcp.call","arguments",Json.obj("server","other-server","name","list_roblox_studios")),Json.obj("ok",true,"output","{\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"studios\\\":[{\\\"id\\\":\\\"actual-studio\\\"}]}\"}]}}"));String otherName=bridge.register(other,reply,defs);
        CoreTests.check(!name.equals(otherName),"identical tool names on different servers cannot collide");
        CoreTests.check(bridge.register(describe,Json.obj("ok",true,"output","{\"result\":[]}"),defs).isBlank(),"nonexistent MCP schemas never create executable bindings");
    }
}
