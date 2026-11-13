package de.adis.ai;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** MCP 2025-03-26 JSON-RPC client. STDIO and Streamable HTTP, configured by the host owner. */
public final class McpClient implements AutoCloseable {
    private final Map<String,Object> config;private final AtomicLong seq=new AtomicLong();
    private Process process;private BufferedReader reader;private Writer writer;private String session;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ExecutorService io=Executors.newCachedThreadPool(r->{var t=new Thread(r,"mcp-io");t.setDaemon(true);return t;});
    public McpClient(Map<String,Object> config){this.config=config;}
    public synchronized void connect()throws Exception {
        closeProcess();session=null;
        if(Json.str(config,"transport","stdio").equals("stdio")) {
            List<String> command=Json.list(config.get("command")).stream().map(Object::toString).toList();
            if(command.isEmpty())throw new IllegalArgumentException("MCP-Befehl fehlt");
            process=new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            reader=process.inputReader(StandardCharsets.UTF_8);writer=process.outputWriter(StandardCharsets.UTF_8);
        } else {
            URI url=URI.create(Json.str(config,"url",""));if(!url.getScheme().equals("https"))throw new IllegalArgumentException("Remote-MCP benötigt HTTPS");
        }
        var result=Json.map(call("initialize",Json.obj("protocolVersion","2025-03-26","capabilities",Json.obj(),"clientInfo",Json.obj("name","ADIS KI","version","0.1.0"))));
        if(!"2025-03-26".equals(result.get("protocolVersion")))throw new IOException("MCP-Protokollversion wird nicht unterstützt");
        send(Json.obj("jsonrpc","2.0","method","notifications/initialized"),false);
    }
    public synchronized Object call(String method,Object params)throws Exception {
        long id=seq.incrementAndGet();return send(Json.obj("jsonrpc","2.0","id",id,"method",method,"params",params),true);
    }
    private Object send(Map<String,Object> message,boolean response)throws Exception {
        Future<Object> future=io.submit(()->exchange(message,response));
        try{return future.get(30,TimeUnit.SECONDS);}catch(TimeoutException e){future.cancel(true);closeProcess();throw new IOException("MCP-Timeout nach 30 Sekunden");}
    }
    private Object exchange(Map<String,Object> message,boolean response)throws Exception {
        if(Json.str(config,"transport","stdio").equals("stdio")) {
            if(writer==null)throw new IOException("MCP nicht verbunden");writer.write(Json.write(message)+"\n");writer.flush();if(!response)return Json.obj();
            for(int n=0;n<128;n++){String line=reader.readLine();if(line==null)throw new EOFException("MCP-Server beendet");
                var item=Json.map(Json.read(line));if(Objects.equals(item.get("id"),message.get("id")))return result(item);
                // Server-initiated requests are explicitly rejected; sampling and elicitation aren't implemented.
                if(item.containsKey("method")&&item.containsKey("id")){writer.write(Json.write(Json.obj("jsonrpc","2.0","id",item.get("id"),"error",Json.obj("code",-32601,"message","Not supported")))+"\n");writer.flush();}
            }throw new IOException("Zu viele MCP-Nachrichten ohne Antwort");
        }
        var b=HttpRequest.newBuilder(URI.create(Json.str(config,"url",""))).timeout(Duration.ofSeconds(28))
            .header("Content-Type","application/json").header("Accept","application/json, text/event-stream")
            .header("MCP-Protocol-Version","2025-03-26").POST(HttpRequest.BodyPublishers.ofString(Json.write(message)));
        if(session!=null)b.header("Mcp-Session-Id",session);
        String env=Json.str(config,"tokenEnv","");if(!env.isEmpty()){String token=System.getenv(env);if(token==null)throw new IOException("MCP-Zugriffstoken fehlt");b.header("Authorization","Bearer "+token);}
        var res=http.send(b.build(),HttpResponse.BodyHandlers.ofString());if(res.statusCode()/100!=2)throw new IOException("MCP HTTP "+res.statusCode());
        res.headers().firstValue("Mcp-Session-Id").ifPresent(v->session=v);if(!response)return Json.obj();
        if(res.headers().firstValue("content-type").orElse("").contains("text/event-stream")){
            for(String block:res.body().split("\\r?\\n\\r?\\n")) {String data=block.lines().filter(l->l.startsWith("data:")).map(l->l.substring(5).stripLeading()).reduce((a,c)->a+"\n"+c).orElse("");
                if(!data.isEmpty()){var item=Json.map(Json.read(data));if(Objects.equals(item.get("id"),message.get("id")))return result(item);}}
            throw new IOException("Keine MCP-Antwort im SSE-Stream");
        }return result(Json.map(Json.read(res.body())));
    }
    private static Object result(Map<String,Object> item)throws IOException{if(item.containsKey("error"))throw new IOException("MCP meldet einen JSON-RPC-Fehler");return item.get("result");}
    public Set<String> allowed(){return new HashSet<>(Json.list(config.get("allowedTools")).stream().map(Object::toString).toList());}
    public String name(){return Json.str(config,"id","server");}
    public List<Object> tools()throws Exception{return Json.list(Json.map(call("tools/list",Json.obj())).get("tools"));}
    private void closeProcess(){if(process!=null){process.destroyForcibly();process=null;}writer=null;reader=null;}
    public synchronized void close(){closeProcess();io.shutdownNow();}
}
