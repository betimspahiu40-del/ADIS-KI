package de.adis.ai;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

final class ResponseRecoveryTests {
    static void run(Path root)throws Exception{
        String id=Store.id();var history=Json.obj("messages",List.of(Json.obj("role","user","requestId",id)));
        CoreTests.check("running".equals(ResponseState.lookup(history,id,id).get("state")),"recovery identifies the original running request");
        CoreTests.check("interrupted".equals(ResponseState.lookup(history,id,"").get("state")),"restart without a worker is reported as interrupted rather than rerun");
        CoreTests.check("interrupted".equals(ResponseState.lookup(Json.obj("messages",List.of(Json.obj("role","user","responseRequestIds",List.of(id)))),id,"").get("state")),"regenerated response identity survives a backend restart");
        CoreTests.check("unknown".equals(ResponseState.lookup(history,Store.id(),"").get("state")),"unknown recovery IDs do not create a new request");
        CoreTests.rejects(()->ResponseState.id(Json.obj("requestId","../escape")),"response ID validation rejects non-UUID paths");
        var failed=Json.obj("messages",List.of(Json.obj("approvals",List.of(Json.obj("executionRequestId",id,"status","failed","error","actual build error")))));
        CoreTests.check("failed".equals(ResponseState.lookup(failed,id,"").get("state"))&&"actual build error".equals(ResponseState.lookup(failed,id,"").get("error")),"approved build recovery preserves the real error without reexecution");
        var result=Json.obj("role","assistant","requestId",id,"status","completed","content","confirmed");
        var complete=Json.obj("messages",List.of(result));
        CoreTests.check(ResponseState.lookup(complete,id,"").get("message").equals(result),"completed recovery returns the actual persisted reply");
        CoreTests.check("running".equals(ResponseState.lookup(complete,id,id).get("state")),"intermediate build result does not finish an active summary");
        disconnectedClient(root);
        interruptedEvaluation(root);
    }
    private static void disconnectedClient(Path root)throws Exception{
        var started=new CountDownLatch(1);var release=new CountDownLatch(1);var calls=new AtomicInteger();
        var provider=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        var providerWorkers=Executors.newCachedThreadPool();provider.setExecutor(providerWorkers);
        provider.createContext("/",x->{try{
            String path=x.getRequestURI().getPath();String response;
            if(path.equals("/api/chat")){
                int n=calls.incrementAndGet();if(n==1){started.countDown();release.await(8,TimeUnit.SECONDS);}
                var message=n==1?Json.obj("role","assistant","content","","tool_calls",List.of(Json.obj("function",Json.obj("name","files_create","arguments",Json.obj("name","recovery-once.txt","content","created once after socket reset"))))):Json.obj("role","assistant","content","Confirmed real file created.");
                response=Json.write(Json.obj("done",true,"message",message));
            }else response=Json.write(Json.obj("version","fixture"));
            byte[] bytes=(response+"\n").getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
        }catch(Exception ignored){}finally{x.close();}});provider.start();
        var config=Json.obj("port",0,"ollamaUrl","http://127.0.0.1:"+provider.getAddress().getPort());
        Path data=root.resolve("disconnected-mobile");
        try(var server=new Server(config,data,CoreTests.TOKEN)){
            server.start();var http=HttpClient.newHttpClient();String base="http://127.0.0.1:"+server.port()+"/api/v1";
            var created=send(http,base,"POST","/chats",Json.obj());String chat=Json.str(created,"id",""),request=Store.id();
            var body=Json.obj("content","Create exactly one fixture file","model","fixture-model","requestId",request);
            byte[] bytes=Json.write(body).getBytes(StandardCharsets.UTF_8);
            var socket=new Socket("127.0.0.1",server.port());socket.setSoLinger(true,0);
            String headers="POST /api/v1/chats/"+chat+"/message HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer "+CoreTests.TOKEN+"\r\nContent-Type: application/json\r\nContent-Length: "+bytes.length+"\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));socket.getOutputStream().write(bytes);socket.getOutputStream().flush();
            CoreTests.check(started.await(5,TimeUnit.SECONDS),"durable fixture request reached the provider");
            CoreTests.check("running".equals(send(http,base,"GET","/chats/"+chat+"/responses/"+request,null).get("state")),"status endpoint observes an accepted running request");
            var concurrent=http.send(CoreTests.build(base,"POST","/chats/"+chat+"/message",body),HttpResponse.BodyHandlers.ofString());
            CoreTests.check(concurrent.statusCode()==200&&concurrent.body().contains("\"resumeResponse\":true")&&calls.get()==1,
                    "the same request replay while running follows the original job");
            socket.close();release.countDown();
            Map<String,Object> recovered=Json.obj();long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while(System.nanoTime()<deadline){recovered=send(http,base,"GET","/chats/"+chat+"/responses/"+request,null);if("completed".equals(recovered.get("state")))break;Thread.sleep(50);}
            CoreTests.check("completed".equals(recovered.get("state"))&&"completed".equals(Json.map(recovered.get("message")).get("status")),"backend completes and persists the original job after a real TCP reset");
            CoreTests.check(Files.readString(data.resolve("files/recovery-once.txt")).equals("created once after socket reset"),"real file tool still runs after its response socket is lost");
            int before=calls.get();
            var replay=http.send(CoreTests.build(base,"POST","/chats/"+chat+"/message",body),HttpResponse.BodyHandlers.ofString());
            CoreTests.check(replay.body().contains("\"done\":true")&&calls.get()==before,"replaying the same request ID returns the saved result without another provider call");
            long writes=server.store.read(r->Json.list(r.get("audit")).stream().map(Json::map).filter(a->"tool.success".equals(a.get("action"))&&"files_create".equals(a.get("id"))).count());
            CoreTests.check(writes==1,"socket recovery and replay never repeat a confirmed file action");
            var denied=http.send(HttpRequest.newBuilder(URI.create(base+"/chats/"+chat+"/responses/"+request)).GET().build(),HttpResponse.BodyHandlers.ofString());
            CoreTests.check(denied.statusCode()==401,"recovery endpoint remains authenticated");
        }finally{release.countDown();provider.stop(0);providerWorkers.shutdownNow();}
    }
    private static void interruptedEvaluation(Path root)throws Exception{
        String chat=Store.id(),request=Store.id(),approval=Store.id();
        Path data=root.resolve("interrupted-build-evaluation");
        try(var store=new Store(data)){
            store.change(r->{
                Json.list(r.get("chats")).add(Json.obj("id",chat,"messages",List.of(
                        Json.obj("role","assistant","approvals",List.of(Json.obj("id",approval,"executionRequestId",request,"status","completed"))),
                        Json.obj("role","assistant","kind","sandbox-result","requestId",request,"status","completed",
                                "artifacts",List.of(Json.obj("name","confirmed-output.txt"))))));
                return null;
            });
        }
        try(var server=new Server(Json.obj("port",0),data,CoreTests.TOKEN)){
            server.start();
            var http=HttpClient.newHttpClient();
            String base="http://127.0.0.1:"+server.port()+"/api/v1",path="/chats/"+chat;
            var recovered=send(http,base,"GET",path+"/responses/"+request,null);
            CoreTests.check("interrupted".equals(recovered.get("state"))&&Json.str(recovered,"error","").contains("Die Auswertung"),
                    "after restart a successful build without a final evaluation is reported as interrupted");
            var replay=http.send(CoreTests.build(base,"POST",path+"/sandbox/stream",Json.obj("approvalId",approval,"requestId",request)),
                    HttpResponse.BodyHandlers.ofString());
            CoreTests.check(replay.statusCode()==200&&replay.body().contains("\"error\"")&&!replay.body().contains("\"done\":true"),
                    "replay of a build awaiting evaluation does not execute the script again");
            var snapshot=send(http,base,"GET",path,null);
            CoreTests.check(Json.list(snapshot.get("messages")).size()==2&&
                            "confirmed-output.txt".equals(Json.map(Json.list(Json.map(Json.list(snapshot.get("messages")).get(1)).get("artifacts")).get(0)).get("name")),
                    "the earlier build attachment remains in the chat after recovery");
        }
    }
    private static Map<String,Object> send(HttpClient http,String base,String method,String path,Object body)throws Exception{
        var response=http.send(CoreTests.build(base,method,path,body),HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()!=200&&response.statusCode()!=201)throw new IllegalStateException(response.body());
        return Json.map(Json.read(response.body()));
    }
}
