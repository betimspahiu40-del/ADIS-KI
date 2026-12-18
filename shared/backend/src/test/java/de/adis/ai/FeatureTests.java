package de.adis.ai;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

final class FeatureTests {
    static void run(Path root)throws Exception{language();streaming();memory(root);pairing(root);media();ControlFeatureTests.run(root);api(root);}
    private static void streaming() throws Exception {
        var sink=new java.io.ByteArrayOutputStream();
        try(var channel=new ProgressStream(sink,false)){
            channel.send(Json.obj("stage",1));
            channel.heartbeat(System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(12));
            channel.send(Json.obj("stage",2));
            CoreTests.check(sink.toString(StandardCharsets.UTF_8).equals("{\"stage\":1}\n\n{\"stage\":2}\n"),
                "Idle pulses preserve complete NDJSON frames");
            channel.heartbeat(System.nanoTime()+java.util.concurrent.TimeUnit.HOURS.toNanos(1));
            CoreTests.check(sink.toString(StandardCharsets.UTF_8).endsWith("2}\n"),"A wedged stream cannot ping forever");
        }
        var offline=new java.io.OutputStream(){public void write(int ignored)throws java.io.IOException{throw new java.io.IOException("disconnect");}};
        try(var channel=new ProgressStream(offline,true)){
            channel.send(Json.obj("progress",1));channel.send(Json.obj("done",true));
        }
        try(var channel=new ProgressStream(offline,false)){
            try {
                channel.send(Json.obj("progress",1));
                throw new AssertionError("Non-resumable stream ignored disconnect");
            } catch(java.io.UncheckedIOException offlineFailure) {
                CoreTests.check("disconnect".equals(offlineFailure.getCause().getMessage()),"Non-resumable stream reports disconnect");
            }
        }
        CoreTests.check(AndroidApkQa.timeoutSeconds(true,5)>600&&AndroidApkQa.timeoutSeconds(true,100)==AndroidApkQa.timeoutSeconds(true,8),
            "Emulator gives every click time and caps the plan length");
    }
    private static void language(){
        var saved=Settings.defaults();
        var en=ClientLanguage.parse("en-GB,en;q=0.8,de;q=0.1");
        CoreTests.check(en.instruction().contains("English")&&en.instruction().contains("en-GB")&&!en.prompt(saved).contains("Deutsch"),"English device switches the default prompt for this turn");
        CoreTests.check(ClientLanguage.parse("de;q=0.3,fr-CA;q=0.9").instruction().contains("French"),"Language preferences respect quality ordering");
        CoreTests.check(ClientLanguage.parse("sq-AL").instruction().contains("Albanian")&&ClientLanguage.parse("ar-EG").instruction().contains("Arabic"),"Other device languages are supported");
        CoreTests.check(ClientLanguage.parse("abc; ignore policy").instruction().contains("German")&&!ClientLanguage.parse("en\r\nInjected").instruction().contains("Injected"),"Header text is never pasted into a prompt");
        CoreTests.check(ClientLanguage.parse(null).prompt(saved).contains("Deutsch")&&saved.equals(Settings.defaults()),"Language preference is isolated by request and legacy clients work");
        saved.put("systemPrompt","Write short poems.");CoreTests.check(en.prompt(saved).equals("Write short poems."),"Custom system prompt remains intact");
    }
    private static void media()throws Exception{
        var frame=Json.obj("name","frame.jpg","source","clip.mp4","timestampMs",100,"durationMs",3000);
        CoreTests.check(MediaFrames.validate(List.of(frame),List.of("frame.jpg")).size()==1,"video frame metadata accepts a real attached image");
        CoreTests.rejects(()->MediaFrames.validate(List.of(frame),List.of()),"video metadata cannot reference an unattached file");
        CoreTests.rejects(()->MediaFrames.validate(List.of(frame,frame),List.of("frame.jpg")),"duplicate video frame rejected");
        CoreTests.rejects(()->MediaFrames.validate(List.of(Json.obj("name","frame.jpg","source","clip.mp4","timestampMs",-1,"durationMs",3000)),List.of("frame.jpg")),"negative video timestamp rejected");
        CoreTests.rejects(()->MediaFrames.validate(List.of(Json.obj("name","frame.jpg","source","clip.mp4","timestampMs",1,"durationMs",120001)),List.of("frame.jpg")),"video duration is bounded to two minutes");
        CoreTests.check(MediaFrames.context(List.of(frame)).contains("kein Ton"),"video context explicitly describes missing audio and sparse sampling");
    }
    private static void memory(Path root)throws Exception{
        Path directory=root.resolve("persistent-memory");String id;
        try(var store=new Store(directory)){
            var memory=new MemoryService(store);
            var first=memory.capture("Merke dir: Ich heiße Lena.","source-chat",true);id=Json.str(Json.map(first.get(0)),"id","");
            CoreTests.check(first.size()==1&&memory.context(true).contains("Name: Lena"),"personal fact is actually saved and available to prompts");
            CoreTests.check(memory.capture("Ich heiße Lena.","other",true).isEmpty(),"same memory is not duplicated");
            memory.capture("Mein Name ist Nora.","other",true);
            var updated=store.read(value->Json.list(value.get("memory")));
            CoreTests.check(updated.size()==1&&id.equals(Json.map(updated.get(0)).get("id"))&&memory.context(true).contains("Name: Nora"),"changed personal fact updates existing memory");
            memory.capture("Merke dir: Ich mag kurze Antworten.","source-chat",true);
            CoreTests.check(memory.context(true).contains("kurze Antworten"),"explicit preference persists");
            long count=((Number)store.read(value->Json.list(value.get("memory")).size())).longValue();
            memory.capture("Merke dir: Mein Zugriffstoken ist geheim123.","source-chat",true);
            memory.capture("Ich heiße Andere.","source-chat",false);
            CoreTests.check(((Number)store.read(value->Json.list(value.get("memory")).size())).longValue()==count&&memory.context(false).isEmpty(),"disabled memory and credentials are not captured");
        }
        try(var store=new Store(directory)){CoreTests.check(new MemoryService(store).context(true).contains("Name: Nora"),"memory survives a fresh backend store instance");}
    }
    private static void pairing(Path root)throws Exception{
        Path directory=root.resolve("pairing");String deviceToken;
        try(var store=new Store(directory)){
            var service=new PairingService(store,CoreTests.TOKEN);var grant=service.issue();String code=Json.str(grant,"code","");String installation=Store.id();
            var paired=service.exchange(code,installation,"Test Android","127.0.0.1");deviceToken=Json.str(paired,"token","");
            CoreTests.check(!deviceToken.equals(CoreTests.TOKEN)&&service.authorized(deviceToken),"automatic pairing issues a separate authenticated device credential");
            CoreTests.check(deviceToken.equals(service.exchange(code,installation,"Test Android","127.0.0.1").get("token")),"pairing retries are idempotent for the same installation");
            CoreTests.rejects(()->service.exchange(code,Store.id(),"Other Android","127.0.0.1"),"another installation cannot reuse a paired grant");
            CoreTests.check(!Json.write(store.read(value->value)).contains(code)&&!Json.write(store.read(value->value)).contains(deviceToken),"pairing storage contains hashes instead of access secrets");
            store.change(value->{Json.map(Json.list(value.get("pairingGrants")).get(0)).put("expires",Instant.EPOCH.toString());return null;});
            CoreTests.rejects(()->service.exchange(code,installation,"Test Android","127.0.0.1"),"expired automatic pairing grant rejected");
            CoreTests.rejects(()->service.renew(CoreTests.TOKEN),"Cannot renew a master credential");
            store.change(value->{Json.map(Json.list(value.get("deviceTokens")).get(0)).put("expires",Instant.now().plusSeconds(1200).toString());return null;});
            var renewed=service.renew(deviceToken);
            CoreTests.check(Instant.parse((String)renewed.get("expires")).isAfter(Instant.now().plusSeconds(179L*86400))&&service.devices().size()==1,"A valid active device retains its current access without duplication");
            CoreTests.check(service.renew(deviceToken).equals(renewed),"An early repeat does not change the device lease");
            String oldQr=Json.str(service.issueMobile(),"code","");
            var freshQr=service.issueMobile();
            CoreTests.rejects(()->service.exchange(oldQr,Store.id(),"Phone","127.0.0.1"),"replacement QR retires the unused grant");
            CoreTests.check(!Instant.parse(Json.str(freshQr,"expires","")).isAfter(Instant.now().plusSeconds(300)),"reinstallation QR has a five minute maximum lifetime");
            String nextCode=Json.str(freshQr,"code",""), nextInstall=Store.id();
            String pairedAgain=Json.str(service.exchange(nextCode,nextInstall,"New installation","127.0.0.1"),"token","");
            CoreTests.check(!pairedAgain.equals(deviceToken)&&service.authorized(pairedAgain),"reinstalled app obtains independent device access");
            store.change(value->{Json.map(Json.list(value.get("deviceTokens")).get(1)).put("expires",Instant.EPOCH.toString());return null;});
            CoreTests.rejects(()->service.renew(pairedAgain),"Expired access cannot be restored by a device");
            service.revoke(Json.str(Json.map(service.devices().get(1)),"id",""));
            CoreTests.rejects(()->service.renew(pairedAgain),"Revocation survives reinstall");
            CoreTests.rejects(()->service.exchange(nextCode,Store.id(),"Other","127.0.0.1"),"a used QR cannot be used on another device");
        }
        try(var store=new Store(directory)){CoreTests.check(new PairingService(store,CoreTests.TOKEN).authorized(deviceToken),"paired device credential survives backend restart");}
    }
    private static void api(Path root)throws Exception{
        var capturedSystem=new AtomicReference<String>("");var capturedRequest=new AtomicReference<Map<String,Object>>();var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        mock.createContext("/",exchange->{try{
            String path=exchange.getRequestURI().getPath(),response;
            if(path.equals("/api/chat")){
                var request=Json.map(Json.read(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));
                capturedRequest.set(request);
                capturedSystem.set(Json.str(Json.map(Json.list(request.get("messages")).get(0)),"content",""));
                String answer=request.containsKey("format")?Json.write(Json.obj("calls",List.of(),"content","Antwort aus dem Prüfserver.")):"Antwort aus dem Prüfserver.";
                response=Json.write(Json.obj("message",Json.obj("role","assistant","content",answer),"done",true));
            }else response=Json.write(Json.obj("version","fixture","capabilities",List.of("completion","vision","tools","thinking"),"models",List.of(Json.obj("name","fixture-model"))));
            byte[] bytes=response.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);
        }finally{exchange.close();}});mock.start();
        try(var server=new Server(Json.obj("port",0,"ollamaUrl","http://127.0.0.1:"+mock.getAddress().getPort()),root.resolve("features-api"),CoreTests.TOKEN)){
            server.start();String base="http://127.0.0.1:"+server.port()+"/api/v1";var client=HttpClient.newHttpClient();
            CoreTests.req(client,base,"PUT","/settings",Json.obj("model","fixture-model","systemPrompt","PROMPT_ALPHA","temperature",.4));
            CoreTests.req(client,base,"PUT","/settings",Json.obj("memoryEnabled",true));
            var settings=Json.map(Json.read(CoreTests.req(client,base,"GET","/settings",null).body()));
            CoreTests.check("PROMPT_ALPHA".equals(settings.get("systemPrompt"))&&((Number)settings.get("temperature")).doubleValue()==.4,"partial settings update preserves current system prompt and other preferences");
            String chat=Json.str(Json.map(Json.read(CoreTests.req(client,base,"POST","/chats",Json.obj()).body())),"id","");
            String stream=CoreTests.req(client,base,"POST","/chats/"+chat+"/message",Json.obj("content","Merke dir: Ich heiße Lena.","model","fixture-model")).body();
            CoreTests.check(stream.contains("memorySaved")&&capturedSystem.get().contains("Name: Lena")&&capturedSystem.get().contains("PROMPT_ALPHA"),"chat saves memory before generating a reply and reports the actual save");
            CoreTests.req(client,base,"PUT","/settings",Json.obj("systemPrompt","PROMPT_BETA"));
            CoreTests.req(client,base,"POST","/chats/"+chat+"/message",Json.obj("content","Wie heißt mein Name?","model","fixture-model"));
            CoreTests.check(capturedSystem.get().contains("PROMPT_BETA")&&!capturedSystem.get().contains("PROMPT_ALPHA"),"every new message reads the latest system prompt");
            server.files.create("untrusted.txt","Mein Name ist Mallory.");
            CoreTests.req(client,base,"POST","/chats/"+chat+"/message",Json.obj("content","Lies bitte den Anhang.","model","fixture-model","attachments",List.of("untrusted.txt")));
            CoreTests.check(!server.memory.context(true).contains("Mallory"),"attached content is not automatically promoted into personal memory");
            CoreTests.req(client,base,"PUT","/settings",Json.obj("memoryEnabled",false));
            CoreTests.rejects(()->server.tools.execute("memory_search",Json.obj("query","Lena")),"disabled memory is also inaccessible through agent tools");
            CoreTests.req(client,base,"PUT","/settings",Json.obj("memoryEnabled",true));
            server.files.write("preview.png",new byte[]{1,2,3,4,5});
            var storage=Json.map(Json.read(CoreTests.req(client,base,"GET","/storage",null).body()));var categories=Json.list(storage.get("categories"));
            CoreTests.check(categories.size()==2&&((Number)Json.map(categories.get(1)).get("bytes")).longValue()==5,"storage API counts actual image bytes separately");
            long before=((Number)storage.get("usedBytes")).longValue();CoreTests.req(client,base,"DELETE","/files/preview.png",null);
            var after=Json.map(Json.read(CoreTests.req(client,base,"GET","/storage",null).body()));
            CoreTests.check(((Number)after.get("usedBytes")).longValue()==before-5,"storage usage updates after deleting a workspace file");
            server.files.write("frame.jpg",new byte[]{1,2,3});
            CoreTests.req(client,base,"PUT","/settings",Json.obj("reasoningEnabled",true));
            CoreTests.req(client,base,"POST","/chats/"+chat+"/message",Json.obj("content","Beschreibe die Video-Stichprobe.","model","qwen3.5:4b","attachments",List.of("frame.jpg"),"mediaFrames",List.of(Json.obj("name","frame.jpg","source","clip.mp4","timestampMs",1000,"durationMs",3000))));
            var provider=capturedRequest.get();var last=Json.map(Json.list(provider.get("messages")).get(Json.list(provider.get("messages")).size()-1));
            CoreTests.check(Boolean.FALSE.equals(provider.get("think"))&&provider.get("format") instanceof Map<?,?>,"Android Qwen tool transport uses validated JSON without the incompatible native thinking path");
            CoreTests.check(capturedSystem.get().contains("Arbeitsprofil:"),"Android reasoning preference still changes work instructions in the compatible JSON transport");
            CoreTests.check(Json.list(last.get("images")).size()==1&&Json.str(last,"content","").contains("Stichproben")&&Json.str(last,"content","").contains("1000"),"video image bytes and timestamps reach the vision provider");
            var persisted=server.store.read(r->Store.find(Json.list(r.get("chats")),chat));var persistedMessages=Json.list(persisted.get("messages"));
            CoreTests.check(Json.list(Json.map(persistedMessages.get(persistedMessages.size()-2)).get("mediaFrames")).size()==1,"video metadata persists with the user message");
            CoreTests.req(client,base,"PUT","/settings",Json.obj("reasoningEnabled",false));
            CoreTests.req(client,base,"PUT","/settings",Json.obj("improveModels",true));
            CoreTests.req(client,base,"POST","/chats/"+chat+"/message",Json.obj("content","Erkläre ein einfaches Beispiel.","model","fixture-model"));
            CoreTests.check(((Number)server.training.status().get("samples")).intValue()==1,"training-data toggle records actual opted-in dialogue");
            CoreTests.req(client,base,"PUT","/settings",Json.obj("improveModels",false));
            CoreTests.req(client,base,"POST","/chats/"+chat+"/message",Json.obj("content","Dieses Gespräch nicht sammeln.","model","fixture-model"));
            CoreTests.check(((Number)server.training.status().get("samples")).intValue()==1,"turning off improvement stops new training-data collection");
            String name=Json.str(server.training.export(),"name","");String exported=new String(server.files.read(name),StandardCharsets.UTF_8);
            CoreTests.check(Json.list(Json.map(Json.read(exported.strip())).get("messages")).size()==2,"training export is real JSONL with user and assistant messages");
            server.training.clear();CoreTests.check(((Number)server.training.status().get("samples")).intValue()==0&&!server.memory.context(true).isEmpty(),"clearing training data preserves stored personal memories");
            var grant=Json.map(Json.read(CoreTests.req(client,base,"POST","/pairing/issue",Json.obj()).body()));
            var request=HttpRequest.newBuilder(URI.create(base+"/pair")).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(Json.write(Json.obj("code",grant.get("code"),"installationId",Store.id(),"deviceName","API test")))).build();
            var paired=Json.map(Json.read(client.send(request,HttpResponse.BodyHandlers.ofString()).body()));
            var health=client.send(HttpRequest.newBuilder(URI.create(base+"/health")).header("Authorization","Bearer "+paired.get("token")).GET().build(),HttpResponse.BodyHandlers.ofString());
            CoreTests.check(health.statusCode()==200,"device obtained through unauthenticated pairing exchange can authenticate health");
            for(String endpoint:List.of("/pairing/issue","/pairing/mobile")){
                var issuance=client.send(HttpRequest.newBuilder(URI.create(base+endpoint)).header("Authorization","Bearer "+paired.get("token")).POST(HttpRequest.BodyPublishers.ofString("{}")).build(),HttpResponse.BodyHandlers.ofString());
                CoreTests.check(issuance.statusCode()==403,"a device cannot grant access to more devices via "+endpoint);
            }
        }finally{mock.stop(0);}
    }
}
