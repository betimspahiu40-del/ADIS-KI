package de.adis.ai;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;

/** No test framework downloads required. Assertions always execute (no -ea dependency). */
public final class CoreTests {
    static int checks;static final String TOKEN="test-token-with-at-least-32-characters-123";
    static void check(boolean yes,String label){if(!yes)throw new AssertionError(label);checks++;System.out.println("PASS "+label);}
    interface Throwing{void run()throws Exception;}
    static void rejects(Throwing action,String label)throws Exception{try{action.run();throw new AssertionError(label+" was accepted");}catch(IllegalArgumentException|SecurityException|IOException e){check(true,label);}}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("adis-tests-");System.out.println("FIXTURE_DATA="+root);
        json();storage(root);fileTests(root);mcp();outlook();sandbox(root);sandboxExports(root);api(root);FeatureTests.run(root);VoiceWebTests.run(root);DesktopUpgradeTests.run(root);ContextWindowTests.run(root);SpeedProfileTests.run(root);BuildRepairTests.run(root);ResponseRecoveryTests.run(root);AndroidProjectTests.run(root);
        checks+=GpuFallbackTests.run(root);checks+=MediaGenerationTests.run(root);MediaApiTests.run(root);MediaPreferencesTests.run(root);LocalAdisModelTests.run(root);PhoneConnectTests.run(root);DesktopIntentTests.run();
        NativeAppTests.main(new String[0]);
        ChatAgentTests.main(new String[0]);
        System.out.println("RESULT: "+checks+" checks passed; real Ollama/Windows/Android device tests not run.");
    }
    static void json()throws Exception{
        var value=Json.obj("text","ä\n\"\\\t","nested",List.of(1,true,Json.obj("x",2.5)));check(Json.write(Json.read(Json.write(value))).equals(Json.write(value)),"JSON roundtrip");
        for(String s:List.of("{} trailing","01","{\"x\":1,\"x\":2}","[1,]","\"\\z\"","1e","NaN","{unquoted:1}"))rejects(()->Json.read(s),"strict JSON rejects "+s);
    }
    static void storage(Path root)throws Exception{
        Path dir=root.resolve("store");try(var store=new Store(dir)){
            store.change(r->{r.put("extra","persisted");return null;});
            rejects(()->store.change(r->{r.put("extra","changed");throw new IllegalArgumentException("rollback");}),"transaction rolls back");
            check(store.read(r->r.get("extra")).equals("persisted"),"unchanged after failed transaction");
            store.change(r->{Json.list(r.get("jobs")).add(Json.obj("id","interrupted","status","running"));return null;});
        }
        try(var store=new Store(dir)){check(store.read(r->r.get("extra")).equals("persisted"),"persistence across restart");check(store.read(r->Store.find(Json.list(r.get("jobs")),"interrupted").get("status")).equals("interrupted"),"interrupted jobs recover honestly");}
        check(Files.exists(dir.resolve("database.backup.json")),"database backup exists");
    }
    static void fileTests(Path root)throws Exception{
        var files=new FileService(root.resolve("files"));
        for(String name:List.of("../secret","..","a/b.txt","a\\b.txt","CON.txt","LPT1","a..txt","bad\n.txt"))rejects(()->files.path(name),"reject unsafe path "+name);
        files.create("hello.txt","Hallo ä");check(new String(files.read("hello.txt"),StandardCharsets.UTF_8).equals("Hallo ä"),"UTF-8 file roundtrip");
        rejects(()->files.create("hello.txt","overwrite"),"no silent overwrite");
        files.create("hello.json","{\"x\":1}");rejects(()->files.create("invalid.json","not-json"),"JSON file validation");
        for(String ext:List.of("docx","xlsx","pptx")){files.create("hello."+ext,"Hallo ADIS\nZeile zwei");try(var zip=new ZipInputStream(new ByteArrayInputStream(files.read("hello."+ext)))){boolean found=false;ZipEntry entry;while((entry=zip.getNextEntry())!=null)if(entry.getName().equals("[Content_Types].xml"))found=true;check(found,"real OOXML package "+ext);}}
        files.create("hello.pdf","Hallo ADIS");check(new String(files.read("hello.pdf"),StandardCharsets.ISO_8859_1).startsWith("%PDF-1.4"),"real PDF header");
        files.zip("all.zip",List.of("hello.txt","hello.json"));check(files.list().size()==7,"ZIP created in workspace");
        var edited=files.edit("hello.txt","Bearbeitet ä");String editedName=Json.str(edited,"name","");
        check(editedName.equals("hello_v2.txt")&&new String(files.read(editedName),StandardCharsets.UTF_8).equals("Bearbeitet ä"),"file edit creates downloadable version");
        check(new String(files.read("hello.txt"),StandardCharsets.UTF_8).equals("Hallo ä"),"file edit preserves original");
        rejects(()->files.edit("missing.txt","bad"),"editing missing file rejected");
        var buildFiles=new FileService(root.resolve("build-format-files"));
        try(var store=new Store(root.resolve("build-format-store"))){
            var registry=new ToolRegistry(buildFiles,store);
            for(String name:List.of("gradle.properties","build.gradle.kts","settings.gradle","gradle-wrapper.properties","libs.versions.toml","pubspec.yaml","workflow.yml","Cargo.toml","main.rs","app.csproj","build.cmd","gradlew","Dockerfile")){
                String content="UTF-8 ä\nProjektkonfiguration: "+name;
                var created=Json.map(registry.execute("files_create",Json.obj("name",name,"content",content)));
                check(name.equals(created.get("name"))&&content.equals(registry.execute("files_read",Json.obj("name",name))),"real create/read supports build format "+name);
            }
            var revised=Json.map(registry.execute("files_edit",Json.obj("name","gradle.properties","content","android.useAndroidX=true")));
            check("gradle_v2.properties".equals(revised.get("name"))&&new String(buildFiles.read("gradle_v2.properties"),StandardCharsets.UTF_8).equals("android.useAndroidX=true"),"build config editing preserves original and exports version");
            buildFiles.zip("project-configs.zip",List.of("gradle.properties","build.gradle.kts","gradle_v2.properties"));
            try(var zip=new ZipInputStream(new ByteArrayInputStream(buildFiles.read("project-configs.zip")))){int entries=0;while(zip.getNextEntry()!=null)entries++;check(entries==3,"build configs can be bundled for real sandbox input");}
            rejects(()->registry.execute("files_create",Json.obj("name","app.apk","content","not a binary")),"binary artifacts still require real build output");
            rejects(()->registry.execute("files_create",Json.obj("name","gradle.properties","content","overwrite")),"build config create cannot overwrite existing data");
            rejects(()->registry.execute("files_create",Json.obj("name","../gradle.properties","content","escape")),"build formats do not bypass workspace isolation");
        }
        Path external=root.resolve("outside");Files.writeString(external,"private");try{Files.createSymbolicLink(root.resolve("files/link.txt"),external);rejects(()->files.read("link.txt"),"symlink rejected");}catch(UnsupportedOperationException e){System.out.println("SKIP symlink unavailable");}
    }
    static void mcp()throws Exception{
        String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        try(var client=new McpClient(Json.obj("id","fixture","transport","stdio","command",List.of(java,"-cp",System.getProperty("java.class.path"),"de.adis.ai.McpFixture"),"allowedTools",List.of("echo")))){
            client.connect();check(client.tools().size()==1,"MCP initialize and tool discovery");
            var result=Json.map(client.call("tools/call",Json.obj("name","echo","arguments",Json.obj("text","hello"))));check(Json.map(Json.list(result.get("content")).get(0)).get("text").equals("hello"),"MCP STDIO tool result");
        }
        rejects(()->ToolRegistry.validate(ToolRegistry.schema("name","string"),Json.obj("name",7),0),"tool type validation");
        rejects(()->ToolRegistry.validate(ToolRegistry.schema("name","string"),Json.obj("name","x","command","bad"),0),"tool rejects unknown parameters");
    }
    static void outlook()throws Exception{var outlook=new Outlook("");rejects(outlook::begin,"Outlook requires configured Entra client ID");rejects(()->outlook.send("unapproved"),"no email send without one-time approval");check(!Json.bool(outlook.status(),"connected",true),"Outlook begins disconnected");}
    static void sandbox(Path root)throws Exception{var disabled=new Sandbox(root.resolve("disabled"),false);rejects(()->disabled.prepare("echo test"),"sandbox disabled by default");var sandbox=new Sandbox(root.resolve("sandbox"),true);var a=sandbox.prepare("echo test");
        if(!System.getProperty("os.name").startsWith("Windows")){
            rejects(()->sandbox.execute(a.get("id").toString()),"no silent Linux container fallback");
            rejects(()->sandbox.execute(a.get("id").toString()),"sandbox approvals single use");
        } else rejects(()->sandbox.execute("invalid-id"),"sandbox rejects missing approval without invoking Docker");}
    static void sandboxExports(Path root)throws Exception{
        var files=new FileService(root.resolve("exports"));var runner=new Sandbox(root.resolve("export-jobs"),true,files);
        files.create("input.txt","Original");var approval=runner.prepare("Write-Output 'test'",List.of("input.txt"));
        check(Json.list(approval.get("inputFiles")).equals(List.of("input.txt")),"sandbox approval lists frozen workspace inputs");
        rejects(()->runner.prepare("test",List.of("../access.token")),"sandbox cannot import host paths");
        Path job=Files.createDirectories(root.resolve("export-job"));Path output=Files.createDirectory(job.resolve("output"));Files.writeString(output.resolve("result.txt"),"Container-Ergebnis ä");
        var result=runner.exportOutputs(job,Store.id());String name=Json.str(Json.map(result.get(0)),"name","");
        check(result.size()==1&&new String(files.read(name),StandardCharsets.UTF_8).equals("Container-Ergebnis ä"),"sandbox output becomes actual downloadable workspace file");
        Path androidJob=Files.createDirectories(root.resolve("apk-export-job"));
        Path androidOut=Files.createDirectory(androidJob.resolve("output"));
        Files.write(androidOut.resolve("Named.apk"),new byte[]{1});
        Files.write(androidOut.resolve("Named.apk.idsig"),new byte[]{2});
        Files.write(androidOut.resolve("Named.zip"),new byte[]{3});
        var published=runner.exportOutputs(androidJob,Store.id(),true);
        check(published.size()==2&&published.stream().noneMatch(f->Json.str(Json.map(f),"name","").endsWith("idsig")),"Managed builds return only APK and project, without transient APK signing metadata");
        check(runner.exportOutputs(androidJob,Store.id()).size()==3,"Explicit generic sandbox exports keep their own sidecar files");
        Path nested=Files.createDirectory(output.resolve("nested"));rejects(()->runner.exportOutputs(job,Store.id()),"sandbox output directories rejected");Files.delete(nested);
        try(var large=new java.io.RandomAccessFile(output.resolve("large.bin").toFile(),"rw")){large.setLength((long)FileService.LIMIT+1);}rejects(()->runner.exportOutputs(job,Store.id()),"oversize sandbox export rejected");Files.delete(output.resolve("large.bin"));
    }
    static void api(Path root)throws Exception{
        var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),16);var executor=Executors.newCachedThreadPool();mock.setExecutor(executor);AtomicInteger chats=new AtomicInteger();
        mock.createContext("/",x->{try{String path=x.getRequestURI().getPath();String data;
            if(path.equals("/api/chat")){
                chats.incrementAndGet();var b=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));var messages=Json.list(b.get("messages"));
                boolean toolDone=messages.stream().map(Json::map).anyMatch(m->"tool".equals(m.get("role")));
                String task=messages.stream().map(Json::map).filter(m->"user".equals(m.get("role"))).map(m->Json.str(m,"content","")).reduce((a,b2)->b2).orElse("");
                boolean edited=messages.stream().map(Json::map).anyMatch(m->"tool".equals(m.get("role"))&&"files_edit".equals(m.get("tool_name")));
                boolean toolRequest=messages.stream().map(Json::map).anyMatch(m->Json.str(m,"content","").contains("use-tools"));
                boolean slow=messages.stream().map(Json::map).anyMatch(m->Json.str(m,"content","").contains("slow-stream"));
                x.getResponseHeaders().set("Content-Type","application/x-ndjson");x.sendResponseHeaders(200,0);
                if(task.contains("chat-unlisted")&&!toolDone)data=Json.write(Json.obj("message",Json.obj("role","assistant","tool_calls",List.of(Json.obj("function",Json.obj("name","outside_chat","arguments",Json.obj())))),"done",true));
                else if(task.contains("empty-reply"))data=Json.write(Json.obj("message",Json.obj("thinking","only thinking"),"done",true,"done_reason","length"));
                else if(task.contains("sandbox-json"))data=Json.write(Json.obj("message",Json.obj("role","assistant","content",Json.write(Json.obj("name","sandbox_prepare","arguments",Json.obj("script","Write-Output 'test'","inputFiles",List.of())))),"done",true));
                else if(b.containsKey("tools")&&((task.contains("chat-files")&&!toolDone)||(task.contains("chat-edit")&&!edited)||(task.contains("sandbox-chat")&&!toolDone))){
                    String name=task.contains("sandbox-chat")?"sandbox_prepare":task.contains("chat-edit")?(toolDone?"files_edit":"files_read"):"files_create";
                    Object args=name.equals("sandbox_prepare")?Json.obj("script","Write-Output 'fixture'","inputFiles",List.of()):name.equals("files_read")?Json.obj("name","chat-output.txt"):Json.obj("name","chat-output.txt","content",name.equals("files_edit")?"Changed by chat":"Created by chat");
                    data=Json.write(Json.obj("message",Json.obj("role","assistant","content","","tool_calls",List.of(Json.obj("function",Json.obj("name",name,"arguments",args)))),"done",true));
                    data=data+"\n"+data;
                }
                else if(toolRequest&&!toolDone&&b.containsKey("tools")) {
                    var function=Json.obj("name","files_create","arguments",Json.obj("name","agent-output.txt","content","Tool worked"));
                    var message=Json.obj("role","assistant","content","","tool_calls",List.of(Json.obj("function",function)));
                    data=Json.write(Json.obj("message",message,"done",true));
                }
                else data=Json.write(Json.obj("message",Json.obj("role","assistant","content",toolDone?"Datei wurde laut Tool-Ergebnis erstellt.":"Hallo ADIS"),"done",false))+"\n";
                x.getResponseBody().write((data+"\n").getBytes(StandardCharsets.UTF_8));x.getResponseBody().flush();
                if(slow)try{Thread.sleep(800);}catch(InterruptedException ignored){}
                x.getResponseBody().write((Json.write(Json.obj("message",Json.obj("role","assistant","content",""),"done",true,"eval_count",3))+"\n").getBytes(StandardCharsets.UTF_8));return;
            }
            data=Json.write(path.equals("/api/tags")?Json.obj("models",List.of(Json.obj("name","fixture-model","size",100))):Json.obj("version","fixture"));
            byte[] bytes=data.getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
        }catch(Exception ignored){}finally{x.close();}});mock.start();
        var config=Json.obj("port",0,"ollamaUrl","http://127.0.0.1:"+mock.getAddress().getPort(),"sandboxEnabled",true);
        try(var server=new Server(config,root.resolve("api"),TOKEN)){
            var outsideCalls=new AtomicInteger();server.tools.add("outside_chat","Outside chat scope",ToolRegistry.schema(),a->{outsideCalls.incrementAndGet();return Json.obj("ok",true);});
            server.start();String base="http://127.0.0.1:"+server.port()+"/api/v1";var http=HttpClient.newHttpClient();
            check(http.send(HttpRequest.newBuilder(URI.create(base+"/health")).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode()==401,"API rejects missing token");
            check(req(http,base,"GET","/health",null).statusCode()==200,"authenticated health check");
            check(req(http,base,"PUT","/settings",Json.obj("num_ctx",999999)).statusCode()==400,"settings range validation");
            check(req(http,base,"PUT","/settings",Json.obj("model","fixture-model","num_ctx",4096,"temperature",.5)).statusCode()==200,"settings persist");
            String id=Json.str(Json.map(Json.read(req(http,base,"POST","/chats",Json.obj()).body())),"id","");
            String answer=req(http,base,"POST","/chats/"+id+"/message",Json.obj("content","Hallo","model","fixture-model")).body();
            check(answer.contains("delta")&&answer.contains("\"done\":true"),"chat NDJSON streaming");
            var chat=Json.map(Json.read(req(http,base,"GET","/chats/"+id,null).body()));check(Json.list(chat.get("messages")).size()==2,"user and assistant messages persisted");
            req(http,base,"POST","/chats/"+id+"/message",Json.obj("regenerate",true,"model","fixture-model"));chat=Json.map(Json.read(req(http,base,"GET","/chats/"+id,null).body()));check(Json.list(chat.get("messages")).size()==2,"regenerate replaces answer");
            req(http,base,"POST","/chats/"+id+"/message",Json.obj("content","Bearbeitet","editIndex",0,"model","fixture-model"));chat=Json.map(Json.read(req(http,base,"GET","/chats/"+id,null).body()));check(Json.map(Json.list(chat.get("messages")).get(0)).get("content").equals("Bearbeitet"),"message edit replaces later branch");
            check(req(http,base,"POST","/files",Json.obj("name","../escape.txt","content","bad")).statusCode()==400,"API blocks path traversal");
            check(req(http,base,"POST","/files",Json.obj("name","api.txt","content","real")).statusCode()==201,"file create API");check(req(http,base,"GET","/files/api.txt",null).body().equals("real"),"file download API");
            check(req(http,base,"POST","/sandbox/execute",Json.obj("approvalId","bad")).statusCode()==403,"API sandbox approval enforcement");
            String filesChat=Json.str(Json.map(Json.read(req(http,base,"POST","/chats",Json.obj()).body())),"id","");
            String fileStream=req(http,base,"POST","/chats/"+filesChat+"/message",Json.obj("content","chat-files","model","fixture-model")).body();
            var fileChat=Json.map(Json.read(req(http,base,"GET","/chats/"+filesChat,null).body()));var fileReply=Json.map(Json.list(fileChat.get("messages")).get(1));
            check(fileStream.contains("activity")&&fileStream.contains("\"done\":true")&&Json.list(fileReply.get("artifacts")).size()==1,"chat invokes file tools and persists downloadable attachment");
            check(req(http,base,"GET","/files/chat-output.txt",null).body().equals("Created by chat"),"chat attachment downloads real bytes");
            req(http,base,"POST","/chats/"+filesChat+"/message",Json.obj("content","chat-edit","model","fixture-model"));
            check(req(http,base,"GET","/files/chat-output_v2.txt",null).body().equals("Changed by chat")&&req(http,base,"GET","/files/chat-output.txt",null).body().equals("Created by chat"),"chat reads and edits file while preserving original");
            check(!Files.exists(root.resolve("api/files/chat-output_v3.txt")),"repeated streaming tool calls do not duplicate file edits");
            String sandboxChat=Json.str(Json.map(Json.read(req(http,base,"POST","/chats",Json.obj()).body())),"id","");
            req(http,base,"POST","/chats/"+sandboxChat+"/message",Json.obj("content","sandbox-chat","model","fixture-model"));
            var pendingChat=Json.map(Json.read(req(http,base,"GET","/chats/"+sandboxChat,null).body()));var pendingReply=Json.map(Json.list(pendingChat.get("messages")).get(1));var pending=Json.map(Json.list(pendingReply.get("approvals")).get(0));
            check("pending".equals(pending.get("status")),"model prepares script and stores pending user approval");
            try(var paths=Files.list(root.resolve("api/sandbox"))){check(paths.allMatch(p->p.getFileName().toString().startsWith("prepared-")),"preparing script only freezes inputs and does not create an execution job");}
            check(req(http,base,"POST","/chats/"+filesChat+"/sandbox",Json.obj("approvalId",pending.get("id"))).statusCode()==403,"sandbox approval is bound to its chat");
            rejects(()->server.tools.execute("sandbox_execute",Json.obj()),"model has no sandbox execution tool");
            String jsonChat=Json.str(Json.map(Json.read(req(http,base,"POST","/chats",Json.obj()).body())),"id","");
            req(http,base,"POST","/chats/"+jsonChat+"/message",Json.obj("content","sandbox-json","model","fixture-model"));
            var jsonReply=Json.map(Json.list(Json.map(Json.read(req(http,base,"GET","/chats/"+jsonChat,null).body())).get("messages")).get(1));
            check(Json.list(jsonReply.get("approvals")).size()==1&&"pending".equals(Json.map(Json.list(jsonReply.get("approvals")).get(0)).get("status")),"structured sandbox proposal still requires explicit user approval");
            String emptyChat=Json.str(Json.map(Json.read(req(http,base,"POST","/chats",Json.obj()).body())),"id","");
            String emptyStream=req(http,base,"POST","/chats/"+emptyChat+"/message",Json.obj("content","empty-reply","model","fixture-model")).body();
            check(emptyStream.contains("Modell-Antwortlimit")&&!emptyStream.contains("\"done\":true"),"thinking-only exhausted response reports failure instead of false success");
            String scopedChat=Json.str(Json.map(Json.read(req(http,base,"POST","/chats",Json.obj()).body())),"id","");
            req(http,base,"POST","/chats/"+scopedChat+"/message",Json.obj("content","chat-unlisted","model","fixture-model"));
            check(outsideCalls.get()==0,"chat cannot invoke other registered agent or integration tools");
            var job=Json.map(Json.read(req(http,base,"POST","/jobs",Json.obj("task","use-tools","model","fixture-model")).body()));String jobId=job.get("id").toString();Map<String,Object> finished=null;
            for(int n=0;n<100;n++){finished=server.store.read(r->Store.find(Json.list(r.get("jobs")),jobId));if(!List.of("queued","running").contains(finished.get("status")))break;Thread.sleep(50);}
            check("completed".equals(finished.get("status")),"bounded agent loop completes");check(new String(server.files.read("agent-output.txt"),StandardCharsets.UTF_8).equals("Tool worked"),"agent creates real file through validated tool");
            String slowId=Json.map(Json.read(req(http,base,"POST","/chats",Json.obj()).body())).get("id").toString();
            var slow=http.send(build(base,"POST","/chats/"+slowId+"/message",Json.obj("content","slow-stream","model","fixture-model")),HttpResponse.BodyHandlers.ofInputStream());
            req(http,base,"POST","/chats/"+slowId+"/cancel",Json.obj());String cancelled=new String(slow.body().readAllBytes(),StandardCharsets.UTF_8);slow.body().close();check(cancelled.contains("abgebrochen"),"stream cancellation reaches provider");
            check(chats.get()>=6,"provider adapter exercised over actual HTTP fixture");
            rejects(()->server.tools.execute("unregistered",Json.obj()),"unknown tool rejected");
            check(!server.store.read(r->Json.list(r.get("audit"))).isEmpty(),"tool actions audited");
        }finally{mock.stop(0);executor.shutdownNow();}
    }
    static HttpRequest build(String base,String method,String path,Object data){return HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(15)).header("Authorization","Bearer "+TOKEN).header("Content-Type","application/json").method(method,data==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(Json.write(data))).build();}
    static HttpResponse<String> req(HttpClient client,String base,String method,String path,Object data)throws Exception{return client.send(build(base,method,path,data),HttpResponse.BodyHandlers.ofString());}
}
