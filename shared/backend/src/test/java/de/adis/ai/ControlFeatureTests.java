package de.adis.ai;
import java.nio.file.*;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.AtomicBoolean;import java.io.*;

final class ControlFeatureTests {
    static void run(Path root)throws Exception {
        Path ownProfile=root.resolve("own-job.wsb");
        CoreTests.check(WindowsSandboxRunner.clientForProfile("WindowsSandboxRemoteSession.exe",new String[]{ownProfile.toAbsolutePath().toString()},ownProfile),"packaged Sandbox client is identified by its exact owned job profile");
        CoreTests.check(!WindowsSandboxRunner.clientForProfile("WindowsSandboxRemoteSession.exe",new String[]{root.resolve("foreign.wsb").toString()},ownProfile)&&!WindowsSandboxRunner.clientForProfile("other.exe",new String[]{ownProfile.toString()},ownProfile),"Sandbox cleanup rejects foreign profiles and unrelated processes");
        phoneSummaryFailure(root);
        var bridge=new DeviceBridge();String id=UUID.randomUUID().toString();bridge.open(id,"owner-a");
        CoreTests.rejects(()->bridge.poll(id,"owner-b"),"phone session is bound to its authenticated owner");
        CoreTests.rejects(()->bridge.open(id,"owner-a"),"phone sessions cannot be silently replaced");
        CoreTests.check(bridge.ownSessions("owner-a").size()==1&&bridge.ownSessions("owner-b").isEmpty(),"phone session status is visible only to its owner");
        CoreTests.rejects(()->DeviceBridge.validate(Json.obj("action","termux","scripts",List.of())),"empty Termux batch rejected");
        CoreTests.rejects(()->DeviceBridge.validate(Json.obj("action","launch","target","invalid/path")),"phone launch target rejects file paths");
        CoreTests.rejects(()->DeviceBridge.validate(Json.obj("action","root")),"unknown phone action rejected");
        var executor=Executors.newSingleThreadExecutor();
        try{
            var future=executor.submit(()->bridge.execute(id,"owner-a",Json.obj("action","observe"),new AtomicBoolean()));
            Map<String,Object> command=null;for(int i=0;i<50;i++){Object pending=bridge.poll(id,"owner-a").get("command");if(pending instanceof Map){command=Json.map(pending);break;}Thread.sleep(20);}
            CoreTests.check(command!=null&&command.containsKey("id")&&!future.isDone(),"phone model tool waits for local approval and result");
            String commandId=command.get("id").toString();
            CoreTests.rejects(()->bridge.complete(id,"owner-a","wrong",Json.obj("output","fake","ok",true)),"unrelated phone command result rejected");
            CoreTests.rejects(()->bridge.complete(id,"owner-b",commandId,Json.obj("output","fake","ok",true)),"another device token cannot complete a phone command");
            bridge.complete(id,"owner-a",commandId,Json.obj("output","actual nodes","ok",true));
            CoreTests.check(future.get(3,TimeUnit.SECONDS).get("output").equals("actual nodes"),"actual phone result returned to the model");
            CoreTests.rejects(()->bridge.complete(id,"owner-a",commandId,Json.obj("output","replay","ok",true)),"phone command completion is single use");
        }finally{executor.shutdownNow();bridge.close(id,"owner-a");}
        CoreTests.rejects(()->bridge.poll(id,"owner-a"),"stopped phone session rejects commands");
        Path storage=root.resolve("large-transfers");var files=new FileService(storage);
        long size=16L*1024*1024;
        try(var input=new InputStream(){long remaining=size;public int read(){return remaining-- >0?111:-1;}public int read(byte[] b,int off,int len){if(remaining<=0)return -1;int n=(int)Math.min(remaining,len);Arrays.fill(b,off,off+n,(byte)111);remaining-=n;return n;}}){files.writeStream("large.bin",input);}
        CoreTests.check(Files.size(files.path("large.bin"))==size,"streaming upload accepts a real 16 MiB file beyond the old limits");
        CoreTests.check(FileService.LIMIT==920*1024*1024&&FileService.WORKSPACE_LIMIT>FileService.LIMIT,"920 MiB is the per-file limit rather than a RAM limit");
        CoreTests.rejects(()->files.writeStream("broken.bin",new InputStream(){public int read()throws IOException{throw new IOException("interrupted");}}),"interrupted streaming upload fails");
        CoreTests.check(!Files.exists(files.path("broken.bin")),"interrupted upload cannot leave a partial workspace file");
        var runner=new Sandbox(root.resolve("input-snapshots"),true,files);files.create("source.txt","original");var approval=runner.prepare("print('test')",List.of("source.txt"),"python");
        Files.writeString(files.path("source.txt"),"later edit");
        CoreTests.check(Files.readString(root.resolve("input-snapshots/prepared-"+approval.get("id")+"/source.txt")).equals("original"),"sandbox inputs are frozen on disk without buffering entire projects in RAM");
        CoreTests.check(approval.get("memory").equals("4g")&&approval.get("language").equals("python"),"script language is retained and RAM is configured as 4 GiB");
        CoreTests.rejects(()->runner.prepare("x",List.of(),"unknown"),"unknown script engine rejected");
        Path temporary=root.resolve("input-snapshots").resolve(Store.id());Files.createDirectories(temporary.resolve("nested"));Files.writeString(temporary.resolve("nested/transient.txt"),"temporary");runner.clearJob(temporary);
        CoreTests.check(!Files.exists(temporary)&&Files.readString(files.path("source.txt")).equals("later edit"),"only the completed job directory is cleaned and workspace files are preserved");
        CoreTests.rejects(()->runner.clearJob(storage),"job cleanup rejects paths outside its sandbox root");
        var picture=new java.awt.image.BufferedImage(1800,1400,java.awt.image.BufferedImage.TYPE_INT_RGB);var random=new Random(105);
        for(int y=0;y<picture.getHeight();y++)for(int x=0;x<picture.getWidth();x++)picture.setRGB(x,y,random.nextInt());
        Path source=root.resolve("large-picture.png");javax.imageio.ImageIO.write(picture,"png",source.toFile());picture.flush();
        long original=Files.size(source);byte[] preview=ModelImages.read(source);var decoded=javax.imageio.ImageIO.read(new ByteArrayInputStream(preview));
        CoreTests.check(original>2*1024*1024&&decoded.getWidth()<=1280&&decoded.getHeight()<=1280&&Files.size(source)==original,"large original images remain intact and get bounded model previews");decoded.flush();
    }
    private static void phoneSummaryFailure(Path root)throws Exception {
        var count=new java.util.concurrent.atomic.AtomicInteger();var mock=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),8);
        mock.createContext("/api/chat",exchange->{try{
            exchange.getRequestBody().readAllBytes();int call=count.getAndIncrement();
            var message=Json.obj("role","assistant","content","");
            if(call==0)message.put("tool_calls",List.of(Json.obj("function",Json.obj("name","phone_action","arguments",Json.obj("action","termux","scripts",List.of("echo FIRST","echo SECOND"))))));
            byte[] data=Json.write(Json.obj("message",message,"done",true)).getBytes(java.nio.charset.StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,data.length);exchange.getResponseBody().write(data);
        }finally{exchange.close();}});mock.start();
        var executor=Executors.newSingleThreadExecutor();
        try(var store=new Store(root.resolve("phone-summary"))){
            var files=new FileService(root.resolve("phone-summary-files"));var bridge=new DeviceBridge();String session=UUID.randomUUID().toString();bridge.open(session,"owner");
            var service=new ChatService(new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()),new ToolRegistry(files,store),files,new Sandbox(root.resolve("phone-summary-sandbox"),false,files));
            var events=new java.util.concurrent.CopyOnWriteArrayList<Map<String,Object>>();
            var future=executor.submit(()->service.reply("fixture",new ArrayList<>(List.of(Json.obj("role","user","content","Run the approved scripts"))),Json.obj("maxSteps",3),events::add,new AtomicBoolean(),bridge,session,"owner"));
            Map<String,Object> command=null;for(int i=0;i<100;i++){Object pending=bridge.poll(session,"owner").get("command");if(pending instanceof Map){command=Json.map(pending);break;}Thread.sleep(20);}
            if(command==null)throw new AssertionError("No phone command");bridge.complete(session,"owner",command.get("id").toString(),Json.obj("ok",true,"output","FIRST\nExit: 0\nSECOND\nExit: 0"));
            var reply=future.get(5,TimeUnit.SECONDS);
            CoreTests.check(Json.bool(reply,"modelSummaryMissing",false)&&Json.str(reply,"content","").contains("FIRST")&&Json.str(reply,"content","").contains("SECOND"),"confirmed script outputs survive an empty final model response");
            CoreTests.check(count.get()>=2&&count.get()<=8&&bridge.poll(session,"owner").get("command")==null&&events.stream().noneMatch(e->e.containsKey("error")),"model-format recovery never repeats completed phone scripts or hides their confirmed results");
        }finally{executor.shutdownNow();mock.stop(0);}
    }
}
