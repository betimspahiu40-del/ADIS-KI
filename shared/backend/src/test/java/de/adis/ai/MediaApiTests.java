package de.adis.ai;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

final class MediaApiTests {
    static void run(Path root)throws Exception{
        CoreTests.check(FileDownload.range(null,10)==null,"no range preserves full response");
        CoreTests.check(FileDownload.range("bytes=2-5",10).length()==4,"explicit byte range");
        CoreTests.check(FileDownload.range("bytes=-3",10).first()==7,"suffix range");
        CoreTests.check(FileDownload.range("bytes=8-1000",10).last()==9,"range end clamps to actual file");
        for(String invalid:List.of("bytes=0-0,1-2","bytes=-0","bytes=10-","bytes=5-2","bytes=999999999999999999999-","units=1-2"))CoreTests.rejects(()->FileDownload.range(invalid,10),"invalid range rejected "+invalid);
        CoreTests.rejects(()->FileDownload.range("bytes=0-",0),"empty file has no satisfiable range");
        CoreTests.check(FileDownload.mime("sample.MP4").equals("video/mp4")&&FileDownload.mime("sample.png").equals("image/png"),"media types preserve video/image playback");
        var catalog=Json.list(ModelCatalog.profiles().get("profiles"));var target=catalog.stream().map(Json::map).filter(m->"Adis20-8B OSS".equals(m.get("name"))).findFirst().orElseThrow();
        CoreTests.check(!Json.bool(target,"trained",true)&&!Json.bool(target,"selectable",true)&&"Qwen/Qwen3-VL-8B-Instruct".equals(target.get("baseModel"))&&!Json.bool(target,"fromScratch",true),"8B adaptation without verified weights is unavailable and discloses its basis");
        for(var item:catalog){var profile=Json.map(item);CoreTests.check(!"ministral-3:3b".equals(profile.get("backendModel")),"removed model is not offered");if(Set.of("Adis-AI1","AdisVEO Gen 1").contains(profile.get("name")))CoreTests.check(!Json.bool(profile,"trained",true)&&!Json.bool(profile,"selectable",true),"own media targets do not alias third party weights");}
        try(var server=new Server(Json.obj("bind","127.0.0.1","port",0,"ollamaUrl","http://127.0.0.1:1"),root.resolve("media-api"),CoreTests.TOKEN)){
            server.start();var http=HttpClient.newHttpClient();String base="http://127.0.0.1:"+server.port()+"/api/v1";server.files.write("movie.mp4","0123456789".getBytes(StandardCharsets.UTF_8));
            var url=URI.create(base+"/files/movie.mp4");
            CoreTests.check(http.send(HttpRequest.newBuilder(url).build(),HttpResponse.BodyHandlers.ofString()).statusCode()==401,"video download still requires authentication");
            var partial=http.send(HttpRequest.newBuilder(url).header("Authorization","Bearer "+CoreTests.TOKEN).header("Range","bytes=2-5").build(),HttpResponse.BodyHandlers.ofString());
            CoreTests.check(partial.statusCode()==206&&partial.body().equals("2345")&&partial.headers().firstValue("Content-Range").orElse("").equals("bytes 2-5/10"),"authenticated video range returns exact bytes");
            CoreTests.check(partial.headers().firstValue("Content-Type").orElse("").equals("video/mp4"),"video response declares real MIME type");
            var bad=http.send(HttpRequest.newBuilder(url).header("Authorization","Bearer "+CoreTests.TOKEN).header("Range","bytes=20-").build(),HttpResponse.BodyHandlers.ofString());
            CoreTests.check(bad.statusCode()==416&&bad.headers().firstValue("Content-Range").orElse("").equals("bytes */10"),"unsatisfiable range has proper 416 response");
            var status=Json.map(Json.read(CoreTests.req(http,base,"GET","/generation/status",null).body()));CoreTests.check(!Json.bool(status,"ready",true),"absent runtime is not reported ready");
            String id=Json.str(Json.map(Json.read(CoreTests.req(http,base,"POST","/chats",Json.obj()).body())),"id","");
            String response=CoreTests.req(http,base,"POST","/chats/"+id+"/message",Json.obj("content","/Bild Ein roter Apfel","model","","requestId",UUID.randomUUID().toString())).body();
            var chat=Json.map(Json.read(CoreTests.req(http,base,"GET","/chats/"+id,null).body()));var messages=Json.list(chat.get("messages"));
            CoreTests.check(response.contains("Medien")&&!response.contains("Zuerst ein Modell")&&messages.size()==2,"media command routes independently of text model and persists honest failure");
            CoreTests.check(Json.str(Json.map(messages.get(0)),"content","").startsWith("/Bild"),"media command remains in durable user history");
            CoreTests.check(Json.str(Json.map(messages.get(1)),"status","").equals("failed"),"missing weights never produce false completed generation");
            String regenerated=CoreTests.req(http,base,"POST","/chats/"+id+"/message",Json.obj("regenerate",true,"model","")).body();
            CoreTests.check(regenerated.contains("Medienauftrag"),"regenerating a media request keeps its media route");
        }
    }
}
