package de.adis.ai;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Mock-provider tests. They do not fill real VRAM or execute client tools. */
public final class GpuFallbackTests {
    private static int checks;
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);checks++;System.out.println("PASS GPU "+message);}
    @FunctionalInterface private interface Reply {void send(HttpExchange exchange,int number,Map<String,Object> request)throws Exception;}
    private static final class Fixture implements AutoCloseable {
        final HttpServer server;final AtomicInteger calls=new AtomicInteger();final List<Map<String,Object>> requests=new ArrayList<>();
        Fixture(Reply reply)throws Exception{server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);server.createContext("/",x->{try{var data=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));requests.add(data);reply.send(x,calls.incrementAndGet(),data);}catch(Exception e){throw new RuntimeException(e);}finally{x.close();}});server.start();}
        Ollama client(){return new Ollama("http://127.0.0.1:"+server.getAddress().getPort());}
        public void close(){server.stop(0);}
    }
    private static void response(HttpExchange x,int status,String text)throws IOException{byte[] data=text.getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(status,data.length);x.getResponseBody().write(data);}
    private static String complete(String text){return Json.write(Json.obj("done",true,"message",Json.obj("role","assistant","content",text)))+"\n";}
    private static Map<String,Object> request(){return Json.obj("model","fixture-vision","messages",List.of(Json.obj("role","user","content","exact original goal","images",List.of("aW1hZ2U="))),"tools",List.of(Json.obj("type","function","function",Json.obj("name","one","parameters",ToolRegistry.schema()))),"stream",true,"format",Json.obj("type","object"),"options",Json.obj("num_ctx",4096,"temperature",0.25));}
    private static IOException failure(Fixture f,String path,Map<String,Object> request,AtomicBoolean cancelled,List<Map<String,Object>> chunks)throws Exception{try{f.client().stream(path,request,chunks::add,cancelled);throw new AssertionError("Expected provider failure");}catch(IOException e){return e;}}
    public static int run(Path unused)throws Exception{
        checks=0;
        check(Ollama.gpuMemoryFailure(new IOException("CUDA error: out of memory")),"classifies actual CUDA allocation failure");
        check(Ollama.gpuMemoryFailure(new IOException("ggml_backend_cuda: failed to allocate CUDA0 buffer")),"classifies explicit CUDA buffer allocation failure");
        check(Ollama.gpuMemoryFailure(new IOException("Vulkan VK_ERROR_OUT_OF_DEVICE_MEMORY")),"classifies explicit device-memory failure");
        check(!Ollama.gpuMemoryFailure(new IOException("CUDA model requires more system memory")),"system RAM exhaustion is not treated as spare CPU capacity");
        check(!Ollama.gpuMemoryFailure(new IOException("CUDA illegal memory access")),"driver/kernel faults are not mislabeled VRAM exhaustion");
        try(var f=new Fixture((x,n,r)->response(x,n==1?500:200,n==1?"CUDA error: out of memory":complete("one answer")))){
            var original=request();String before=Json.write(original);var chunks=new ArrayList<Map<String,Object>>();f.client().stream("/api/chat",original,chunks::add,new AtomicBoolean());
            check(f.calls.get()==2&&chunks.size()==1,"initial GPU allocation failure retries once without duplicate chunks");
            var expected=Json.map(Json.read(before));Json.map(expected.get("options")).put("num_gpu",0);
            check(Json.write(expected).equals(Json.write(f.requests.get(1))),"CPU retry preserves model, messages, vision images, tools, format and context");
            check(before.equals(Json.write(original)),"CPU retry does not mutate the caller's request");
            check("cpu-retry".equals(Json.map(chunks.get(0).get("computeFallback")).get("mode")),"CPU request fallback is reported explicitly");
        }
        try(var f=new Fixture((x,n,r)->response(x,200,n==1?Json.write(Json.obj("error","cudaMalloc failed: out of memory"))+"\n":complete("done")))){
            var chunks=new ArrayList<Map<String,Object>>();f.client().stream("/api/generate",request(),chunks::add,new AtomicBoolean());check(f.calls.get()==2&&chunks.size()==1,"NDJSON GPU error before output also permits one CPU retry");
        }
        for(boolean tool:List.of(false,true))try(var f=new Fixture((x,n,r)->{
            var message=tool?Json.obj("role","assistant","tool_calls",List.of(Json.obj("function",Json.obj("name","one","arguments",Json.obj())))):Json.obj("role","assistant","content","visible prefix");
            response(x,200,Json.write(Json.obj("done",false,"message",message))+"\n"+Json.write(Json.obj("error","CUDA out of memory"))+"\n");
        })){
            var chunks=new ArrayList<Map<String,Object>>();failure(f,"/api/chat",request(),new AtomicBoolean(),chunks);
            check(f.calls.get()==1&&chunks.size()==1,tool?"partial tool call is never replayed on CPU":"visible streamed text is never silently restarted or duplicated");
        }
        for(String error:List.of("model requires more system memory", "CUDA illegal memory access", "invalid request arguments"))try(var f=new Fixture((x,n,r)->response(x,500,error))){failure(f,"/api/chat",request(),new AtomicBoolean(),new ArrayList<>());check(f.calls.get()==1,"non-VRAM provider error does not cause retry: "+error);}
        try(var f=new Fixture((x,n,r)->response(x,500,"CUDA out of memory"))){var data=request();Json.map(data.get("options")).put("num_gpu",0);failure(f,"/api/chat",data,new AtomicBoolean(),new ArrayList<>());check(f.calls.get()==1,"an already requested CPU run is not retried again");}
        try(var f=new Fixture((x,n,r)->response(x,500,"CUDA out of memory"))){failure(f,"/api/pull",request(),new AtomicBoolean(),new ArrayList<>());check(f.calls.get()==1,"model-management requests are never automatically replayed");}
        try(var f=new Fixture((x,n,r)->response(x,500,"CUDA out of memory"))){IOException error=failure(f,"/api/chat",request(),new AtomicBoolean(),new ArrayList<>());check(f.calls.get()==2&&error.getSuppressed().length==1&&error.getMessage().contains("CPU"),"CPU failure stops after one attempt and retains both errors");}
        try(var f=new Fixture((x,n,r)->response(x,200,complete("should not happen")))){try{f.client().stream("/api/chat",request(),c->{},new AtomicBoolean(true));throw new AssertionError("cancelled request started");}catch(java.util.concurrent.CancellationException expected){check(f.calls.get()==0,"cancelled requests do not reach the provider");}}
        var cancelled=new AtomicBoolean();try(var f=new Fixture((x,n,r)->{cancelled.set(true);response(x,500,"CUDA out of memory");})){try{f.client().stream("/api/chat",request(),c->{},cancelled);throw new AssertionError("cancel ignored");}catch(java.util.concurrent.CancellationException expected){check(f.calls.get()==1,"cancellation between failure and retry prevents CPU request");}}
        try(var f=new Fixture((x,n,r)->response(x,n==1?500:200,n==1?"CUDA out of memory":complete("only once")))){var text=new StringBuilder();var reply=f.client().chat("fixture-model",List.of(Json.obj("role","user","content","goal")),Json.obj(),List.of(),text::append,new AtomicBoolean());check(text.toString().equals("only once")&&"only once".equals(reply.get("content")),"native chat forwards CPU text once");check(reply.containsKey("computeFallback"),"native chat preserves fallback metadata");}
        try(var f=new Fixture((x,n,r)->{String answer=n==2?Json.write(Json.obj("name","android_project_environment","content","")):Json.write(Json.obj("query","theme","offset",0));response(x,n==1?500:200,n==1?"CUDA out of memory":complete(answer));})){
            var tool=Json.obj("type","function","function",Json.obj("name","android_project_environment","description","fixture only","parameters",ToolRegistry.schema("query","string","offset","integer")));
            var reply=f.client().chat("qwen3.5:fixture",List.of(Json.obj("role","user","content","Check the environment")),Json.obj(),List.of(tool),s->{},new AtomicBoolean());
            check(f.calls.get()==3&&Json.list(reply.get("tool_calls")).size()==1,"two-stage tool transport returns one call after a selection-only CPU retry");
            check(reply.containsKey("computeFallback"),"selection fallback metadata survives later successful argument generation");
        }
        try(var f=new Fixture((x,n,r)->response(x,200,complete("normal")))){var chunks=new ArrayList<Map<String,Object>>();f.client().stream("/api/chat",request(),chunks::add,new AtomicBoolean());check(f.calls.get()==1&&!chunks.get(0).containsKey("computeFallback"),"ordinary GPU/automatic responses are unchanged");}
        return checks;
    }
    public static void main(String[] args)throws Exception{System.out.println("GPU fallback checks: "+run(Path.of(".")));}
}