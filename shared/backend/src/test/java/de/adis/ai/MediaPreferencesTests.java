package de.adis.ai;
import java.nio.file.Path;
import java.net.http.HttpClient;

final class MediaPreferencesTests {
    static void run(Path root)throws Exception{
        var defaults=MediaPreferences.defaults();var image=MediaPreferences.render("image",defaults);var video=MediaPreferences.render("video",defaults);
        CoreTests.check(image.width()==3840&&image.height()==2160&&image.nativeWidth()==512&&image.nativeHeight()==288,"4K output is distinct from native model resolution");
        CoreTests.check(video.seconds()==10&&video.frames()==40&&video.sourceFps()==4&&video.fps()==24,"ten seconds contain forty newly generated native frames and interpolated output");
        var current=Settings.merge(Settings.defaults(),Json.obj("systemPrompt","Mein Prompt","media",Json.obj("imageResolution","4k-square","videoSeconds",15)));
        var next=Settings.merge(current,Json.obj("media",Json.obj("sound",false)));
        CoreTests.check(Json.integer(Json.map(next.get("media")),"videoSeconds",0)==15&&"4k-square".equals(Json.map(next.get("media")).get("imageResolution"))&&"Mein Prompt".equals(next.get("systemPrompt")),"partial media changes preserve other media choices and system prompt");
        for(var patch:java.util.List.of(Json.obj("videoSeconds",0),Json.obj("videoSeconds",31),Json.obj("videoSeconds",10.5),Json.obj("videoFps",25),Json.obj("imageResolution","unbounded"),Json.obj("sound","false"),Json.obj("python","evil.exe")))CoreTests.rejects(()->MediaPreferences.merge(null,patch),"reject invalid or executable media setting "+patch.keySet());
        Path data=root.resolve("media-prefs-api");String id;
        try(var server=new Server(Json.obj("bind","127.0.0.1","port",0),data,CoreTests.TOKEN)){
            server.start();var client=HttpClient.newHttpClient();String base="http://127.0.0.1:"+server.port()+"/api/v1";
            var loaded=Json.map(Json.read(CoreTests.req(client,base,"GET","/generation/preferences",null).body()));CoreTests.check(Json.integer(loaded,"videoSeconds",0)==10,"media defaults available through authenticated API");
            CoreTests.check(CoreTests.req(client,base,"PUT","/generation/preferences",Json.obj("videoSeconds",15,"quality","high")).statusCode()==200,"media preferences update API");
            CoreTests.check(CoreTests.req(client,base,"PUT","/generation/preferences",Json.obj("videoSeconds",999)).statusCode()==400,"invalid preferences do not enter persistent settings");
        }
        try(var server=new Server(Json.obj("bind","127.0.0.1","port",0),data,CoreTests.TOKEN)){
            var saved=server.store.read(r->Json.map(Json.map(r.get("settings")).get("media")));CoreTests.check(Json.integer(saved,"videoSeconds",0)==15&&"high".equals(saved.get("quality")),"media preferences survive backend restart");
        }
    }
}
