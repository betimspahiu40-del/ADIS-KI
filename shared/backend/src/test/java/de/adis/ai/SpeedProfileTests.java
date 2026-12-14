package de.adis.ai;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
final class SpeedProfileTests {
    static void run(Path root)throws Exception{
        var first=Settings.defaults();String task=ChatProfile.apply("/fast Erkläre Java",Json.obj(),first);
        CoreTests.check(task.equals("Erkläre Java")&&"light".equals(first.get("reasoningLevel")),"fast command applies direct effort only to request");
        CoreTests.check(ChatProfile.instruction(first).contains("Arbeitsprofil"),"light request instruction works before model metadata is available");
        CoreTests.check(DesktopReasoning.profile("plain","light",Json.obj()).get("nativeThink")==null,"unknown model light profile remains instruction-only without null unboxing");
        var next=Settings.defaults();ChatProfile.apply("Normale Aufgabe",Json.obj(),next);CoreTests.check("medium".equals(next.get("reasoningLevel"))&&"normal".equals(next.get("speedMode")),"next request does not inherit fast mode");
        var project=Settings.defaults();ChatProfile.apply("/fastdai Projekt",Json.obj(),project);CoreTests.check(Json.integer(project,"fileBatchSize",0)==4&&Json.integer(next,"fileBatchSize",0)==2,"default pair and fast project batch sizes are authoritative");
        var suffix=Settings.defaults();String actual=ChatProfile.apply("Erstelle eine moderne Android App und baue die APK /fastdai",Json.obj(),suffix);
        CoreTests.check(actual.equals("Erstelle eine moderne Android App und baue die APK")&&"fastdai".equals(suffix.get("speedMode"))&&"light".equals(suffix.get("reasoningLevel"))&&Json.integer(suffix,"fileBatchSize",0)==4,"trailing fastdai is applied and never becomes part of the project request");
        CoreTests.check(ChatProfile.apply("echo /fastdai",Json.obj(),Settings.defaults()).equals("echo /fastdai")&&ChatProfile.apply("```text\n/fastdai",Json.obj(),Settings.defaults()).contains("/fastdai"),"literal commands and fenced source are preserved");
        var tabs=Settings.defaults();CoreTests.check(ChatProfile.apply("/FASTDAI\tProjekt",Json.obj(),tabs).equals("Projekt")&&"fastdai".equals(tabs.get("speedMode")),"speed prefix accepts case and whitespace consistently");
        var reset=Settings.defaults();ChatProfile.apply("/normal Aufgabe",Json.obj("speedMode","fastdai"),reset);CoreTests.check("normal".equals(reset.get("speedMode")),"explicit normal command overrides armed speed mode");
        CoreTests.check(Boolean.FALSE.equals(DesktopReasoning.profile("qwen3.5:4b","light",Json.obj()).get("nativeThink")),"light profile disables optional thinking without shortening output budget");
        CoreTests.rejects(()->ChatProfile.apply("Task",Json.obj("speedMode","unsafe"),Settings.defaults()),"unknown speed mode rejected");
        CoreTests.check("low".equals(DesktopReasoning.profile("levels-only","light",Json.obj("thinking",Json.obj("values",List.of("low","medium","high")))).get("nativeThink")),"light maps to a supported native low value");
        CoreTests.check(Boolean.TRUE.equals(DesktopReasoning.profile("required-thinking","light",Json.obj("thinking",Json.obj("values",List.of(true)))).get("nativeThink")),"fast cannot send unsupported false to required-thinking model");
        var webData=root.resolve("public-web-fixture");Files.createDirectories(webData.resolve("web"));Files.writeString(webData.resolve("web/index.html"),"<h1>ADIS KI</h1>");
        try(var server=new Server(Json.obj("port",0),webData,CoreTests.TOKEN)){
            server.start();var http=java.net.http.HttpClient.newHttpClient();String base="http://localhost:"+server.port();
            var page=http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/")).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
            CoreTests.check(page.statusCode()==200&&page.body().equals("<h1>ADIS KI</h1>"),"public web UI can load without leaking credentials");
            var privateApi=http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/api/v1/chats")).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
            CoreTests.check(privateApi.statusCode()==401,"public client does not bypass API authentication");
            var escape=http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/%2e%2e/database.json")).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
            CoreTests.check(escape.statusCode()==403,"web asset route cannot traverse to private database");
            var grant=server.pairing.issue();String installation=Store.id();var paired=server.pairing.exchange(Json.str(grant,"code",""),installation,"Own test browser","loopback");
            String device=Json.str(paired,"deviceId",""),credential=Json.str(paired,"token","");
            var denied=http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/api/v1/pairing/devices/"+device)).header("Authorization","Bearer "+credential).DELETE().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
            CoreTests.check(denied.statusCode()==403,"ordinary device token cannot revoke other devices");
            var list=http.send(CoreTests.build(base+"/api/v1","GET","/pairing/devices",null),java.net.http.HttpResponse.BodyHandlers.ofString());
            CoreTests.check(list.statusCode()==200&&!list.body().contains("hash")&&!list.body().contains(credential),"admin device list never exposes token hashes or credentials");
            var removed=http.send(CoreTests.build(base+"/api/v1","DELETE","/pairing/devices/"+device,null),java.net.http.HttpResponse.BodyHandlers.ofString());
            CoreTests.check(removed.statusCode()==200&&!server.pairing.authorized(credential),"admin revocation invalidates the selected device token");
            CoreTests.rejects(()->server.pairing.exchange(Json.str(grant,"code",""),installation,"Own test browser","loopback"),"revoked bootstrap cannot restore a revoked device");

        }
        var files=new FileService(root.resolve("batch-fixture"));
        var group=files.createBatch(List.of(Json.obj("name","one.properties","content","android.useAndroidX=true"),Json.obj("name","two.gradle.kts","content","plugins {}")));
        CoreTests.check(Json.list(group.get("files")).size()==2&&Files.exists(files.path("two.gradle.kts")),"real batch creates both build files");
        CoreTests.rejects(()->files.createBatch(List.of(Json.obj("name","preflight.txt","content","new"),Json.obj("name","../outside.txt","content","bad"))),"batch path escape fails before any write");
        CoreTests.check(!Files.exists(files.path("preflight.txt")),"batch preflight leaves no partial files on invalid path");
        CoreTests.rejects(()->files.createBatch(List.of(Json.obj("name","valid.txt","content","new"),Json.obj("name","broken.json","content","not-json"))),"invalid JSON preflight rejects entire batch");
        CoreTests.check(!Files.exists(files.path("valid.txt")),"invalid encoding/export leaves no partial files");
        CoreTests.rejects(()->files.createBatch(List.of(Json.obj("name","one.properties","content","overwrite"))),"batch preserves existing file contents");
        CoreTests.check(new String(files.read("one.properties"),StandardCharsets.UTF_8).equals("android.useAndroidX=true"),"batch conflict preserves original bytes");
    }
}
