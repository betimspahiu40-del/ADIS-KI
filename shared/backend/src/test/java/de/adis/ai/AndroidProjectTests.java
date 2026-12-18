package de.adis.ai;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;
import java.net.*;
import com.sun.net.httpserver.HttpServer;

final class AndroidProjectTests {
    private static String noteActivity(String packageName) {
        return """
                package %s;
                import android.app.Activity;
                import android.os.Bundle;
                import android.widget.TextView;
                public class MainActivity extends Activity {
                    public void onCreate(Bundle state) {
                        super.onCreate(state);
                        TextView label = new TextView(this);
                        label.setText("Notiz für heute.");
                        setContentView(label);
                    }
                }
                """.formatted(packageName);
    }

    static void run(Path root)throws Exception{
        checkProjectNameAndLayouts(root.resolve("named-android-layout-test"));
        Path data=root.resolve("android-project-test");var files=new FileService(data.resolve("workspace"));var sandbox=new Sandbox(data.resolve("sandbox"),true,files);var projects=new AndroidProjects(data.resolve("projects"),files,sandbox);
        var created=projects.create("Focus & Fit","de.adis.nativeapp","native");String id=Json.str(Json.map(created.get("project")),"id","");
        CoreTests.check(Json.list(created.get("files")).size()==3&&Json.bool(created,"signingKeyPresent",false),"native project contains actual source, manifest, resources and a persistent signing key");
        String path="src/de/adis/nativeapp/MainActivity.java";var read=projects.read(id,path,0);String before=Json.str(read,"sha256","");
        CoreTests.check(before.length()==64&&!Json.str(read,"content","").contains("setOnClickListener"),"new Activity and SHA-256 contain no example features");
        CoreTests.rejects(()->projects.prepareBuild(id,"container"),"unimplemented Android starter cannot be built");
        var implementation=projects.writeBatch(id,List.of(Json.obj("path",path,"content",noteActivity("de.adis.nativeapp"),"expectedSha256",before)));
        before=Json.str(Json.map(Json.list(implementation.get("written")).get(0)),"sha256","");
        String previousHash=before;
        projects.patch(id,path,"Notiz für heute.","Das tatsächliche Tagesziel.",before);
        CoreTests.check(Json.str(projects.read(id,path,0),"content","").contains("Das tatsächliche Tagesziel."),"exact project patch modifies the actual requested source");
        CoreTests.rejects(()->projects.patch(id,path,"Das tatsächliche Tagesziel.","stale",previousHash),"stale source hash cannot overwrite a newer project version");
        CoreTests.rejects(()->projects.patch(id,path,"TextView","wrong",Json.str(projects.read(id,path,0),"sha256","")),"ambiguous patch cannot change multiple locations silently");
        Path backups=data.resolve("projects").resolve(id).resolve("backups");try(var walk=Files.walk(backups)){CoreTests.check(walk.anyMatch(p->p.endsWith("MainActivity.java")),"actual old project source is preserved in backups");}
        for(String invalid:List.of("../access.token","C:\\Windows\\win.ini","//server/share/file","src/../project.json","src/NUL.txt","file.txt:stream"))CoreTests.rejects(()->projects.writeBatch(id,List.of(Json.obj("path",invalid,"content","bad"))),"project rejects unsafe path "+invalid);
        CoreTests.rejects(()->projects.read(id,"sandbox-build-key.jks",0),"private signing material is not returned as model text");
        CoreTests.rejects(()->projects.writeBatch(id,List.of(Json.obj("path","sandbox-build-key.jks","content","bad"))),"project signing key cannot be replaced through source tools");
        String current=Json.str(projects.read(id,path,0),"content","");
        CoreTests.rejects(()->projects.patch(id,path,"setContentView(label);","setContentView(label",Json.str(projects.read(id,path,0),"sha256","")),"syntax-breaking Java patch cannot damage valid existing source");
        CoreTests.check(current.equals(projects.read(id,path,0).get("content")),"rejected syntax-breaking patch preserves original source bytes");
        CoreTests.rejects(()->projects.writeBatch(id,List.of(Json.obj("path",path,"content","bad","expectedSha256",Json.str(projects.read(id,path,0),"sha256","")),Json.obj("path","res/values/strings.xml","content","bad","expectedSha256","stale"))),"invalid second batch item rejects the entire batch before file changes");
        CoreTests.check(current.equals(projects.read(id,path,0).get("content")),"first batch file remains unchanged when another hash is stale");
        projects.writeBatch(id,List.of(Json.obj("path","large.txt","content","a".repeat(90000))));String largeHash=Json.str(projects.read(id,"large.txt",0),"sha256","");projects.writeBatch(id,List.of(Json.obj("path","large.txt","content","b".repeat(90000),"mode","append","expectedSha256",largeHash)));
        var tail=projects.read(id,"large.txt",175000);CoreTests.check(Json.str(tail,"content","").length()==5000&&!Json.bool(tail,"hasMore",true),"large source can be appended and read at an explicit offset without truncation");
        projects.patch(id,"large.txt","ab","XY",Json.str(tail,"sha256",""));CoreTests.check(Json.str(projects.read(id,"large.txt",89999),"content","").startsWith("XY"),"small exact patch can update a file larger than a model text argument");
        var syntaxRead=projects.read(id,path,0);String validJava=Json.str(syntaxRead,"content","");projects.writeBatch(id,List.of(Json.obj("path",path,"content",validJava.replace("public void onCreate(Bundle state)","public void onCreate(Bundle state"),"expectedSha256",syntaxRead.get("sha256"))));
        CoreTests.rejects(()->projects.prepareBuild(id,"container"),"invalid Java syntax cannot become a ready build approval");
        projects.writeBatch(id,List.of(Json.obj("path",path,"content",validJava,"expectedSha256",projects.read(id,path,0).get("sha256"))));
        var approval=projects.prepareBuild(id,"container");String archive=Json.str(approval,"sourceArchive","");Path frozen=data.resolve("sandbox").resolve("prepared-"+approval.get("id")).resolve(archive);
        try(var store=new Store(data.resolve("catalog"))){
            String legacy="android-project-"+id.substring(0,8)+"-ec625f57.zip";
            String userZip="android-project-"+id.substring(0,8)+"-12345678.zip";
            files.write(legacy,new byte[]{1});
            files.write(userZip,new byte[]{2});
            files.write("Focus.zip",new byte[]{3});
            store.change(state->{
                var previous=Json.obj("projectId",id,"inputFiles",List.of(legacy));
                var reply=Json.obj("role","assistant","approvals",List.of(previous,approval));
                Json.list(state.get("chats")).add(Json.obj("messages",List.of(reply)));
                return null;
            });
            var visible=files.workspaceFiles(store).stream().map(f->Json.map(f).get("name")).toList();
            CoreTests.check(!visible.contains(archive)&&!visible.contains(legacy),"Both legacy and current recorded build inputs stay out of Downloads");
            CoreTests.check(visible.contains("Focus.zip")&&visible.contains(userZip),"A similar filename alone never hides a user ZIP");
            CoreTests.check(files.list().size()==visible.size()+2&&Files.exists(files.path(archive)),"Source snapshots remain in storage and count against quota");
        }
        var uiCheck=Json.obj("tapText","Eintrag speichern","expectedText","Eintrag gespeichert");
        var repeat=projects.prepareBuild(id,"container",uiCheck);
        CoreTests.check(archive.equals(repeat.get("sourceArchive"))&&approval.get("sourceRevision").equals(repeat.get("sourceRevision")),
                "repeating a build preserves the exact source archive and revision");
        CoreTests.check(uiCheck.equals(repeat.get("uiCheck")),"a click check survives build approval while preserving source identity");
        var uiFlow=Json.obj("steps",List.of(uiCheck,Json.obj("tapText","Eintrag öffnen","expectedText","Tagesansicht")));
        var flowApproval=projects.prepareBuild(id,"container",uiFlow);
        CoreTests.check(uiFlow.equals(flowApproval.get("uiCheck"))&&approval.get("sourceRevision").equals(flowApproval.get("sourceRevision")),
                "an ordered UI flow survives approval without changing the source revision");
        CoreTests.rejects(()->projects.prepareBuild(id,"container",Json.obj("steps",List.of(uiCheck,Json.obj("expectedText","Tagesansicht")))),
                "an incomplete step cannot be approved");
        var form=Json.obj("steps",List.of(Json.obj("resourceId","de.adis.qa.form:id/item_name",
                "inputText","Radlager 42","expectedText","Radlager 42"),uiCheck));
        CoreTests.check(form.equals(projects.prepareBuild(id,"container",form).get("uiCheck")),
                "a verified form input and subsequent tap survive approval in order");
        var persistence=Json.obj("steps",List.of(uiCheck,Json.obj("relaunch",true,"expectedText","Eintrag gespeichert")));
        CoreTests.check(persistence.equals(projects.prepareBuild(id,"container",persistence).get("uiCheck")),
                "relaunch retains the approved persisted-text check");
        CoreTests.rejects(()->projects.prepareBuild(id,"container",Json.obj("relaunch",true,"tapText","Eintrag",
                "expectedText","Eintrag gespeichert")),"relaunch may not select or type into another control");
        CoreTests.rejects(()->projects.prepareBuild(id,"container",Json.obj("relaunch","true","expectedText","Eintrag gespeichert")),
                "relaunch is accepted only as a boolean");
        String checkBlock="```android-ui-check\n"+Json.write(persistence)+"\n```";
        CoreTests.check(persistence.equals(AndroidProjects.userUiCheck("Baue eine APK.\n"+checkBlock)),
                "an explicitly provided Android test is parsed as ordered user data");
        CoreTests.rejects(()->AndroidProjects.userUiCheck(checkBlock+"\n"+checkBlock),
                "ambiguous duplicate user test blocks are rejected");
        CoreTests.rejects(()->projects.prepareBuild(id,"container",Json.obj("tapText","Teil",
                "resourceId","de.adis.qa.form:id/item_name","expectedText","Radlager 42")),
                "a UI step cannot ambiguously select by both text and resource");
        CoreTests.rejects(()->projects.prepareBuild(id,"container",Json.obj("tapText","Teil",
                "inputText","Radlager 42!","expectedText","Radlager 42")),
                "APK check input enforces the literal emulator input alphabet");
        CoreTests.check("pending".equals(approval.get("status"))&&Files.isRegularFile(frozen)&&id.equals(approval.get("projectId")),"project build creates only an approval and a frozen complete source archive");
        CoreTests.check(Json.str(approval,"script","").contains("C:\\job\\project")&&Json.str(approval,"script","").contains("C:\\tools\\Build-Apk.ps1"),"project build uses canonical actual guest paths without a guessed Gradle wrapper");
        CoreTests.check(Json.str(approval,"script","").contains("Focus-Fit.apk")&&Json.str(approval,"script","").contains("-SourceName 'Focus-Fit'"),"APK and ZIP use a safe version of the actual app name");
        String snap;try(var zip=new ZipFile(frozen.toFile())){CoreTests.check(zip.getEntry("AndroidManifest.xml")!=null&&zip.getEntry("res/values/strings.xml")!=null&&zip.getEntry("sandbox-build-key.jks")!=null,"complete frozen archive contains manifest, referenced resources and update signing key");snap=new String(zip.getInputStream(zip.getEntry(path)).readAllBytes(),StandardCharsets.UTF_8);}
        projects.patch(id,path,"Das tatsächliche Tagesziel.","Spätere Änderung.",Json.str(projects.read(id,path,0),"sha256",""));
        try(var zip=new ZipFile(frozen.toFile())){CoreTests.check(snap.equals(new String(zip.getInputStream(zip.getEntry(path)).readAllBytes(),StandardCharsets.UTF_8)),"editing a project cannot change an already approved/frozen build input");}
        var xml=projects.read(id,"res/values/strings.xml",0);String original=Json.str(xml,"content","");projects.writeBatch(id,List.of(Json.obj("path","res/values/strings.xml","content","<resources>","expectedSha256",xml.get("sha256"))));
        CoreTests.rejects(()->projects.prepareBuild(id,"container"),"incomplete XML cannot be presented as a ready build");
        projects.writeBatch(id,List.of(Json.obj("path","res/values/strings.xml","content","<!DOCTYPE resources SYSTEM \"http://127.0.0.1:1/private\"><resources/>","expectedSha256",projects.read(id,"res/values/strings.xml",0).get("sha256"))));
        CoreTests.rejects(()->projects.prepareBuild(id,"container"),"external XML document types are rejected before build preparation");
        projects.writeBatch(id,List.of(Json.obj("path","res/values/strings.xml","content",original,"expectedSha256",projects.read(id,"res/values/strings.xml",0).get("sha256"))));
        CoreTests.check(!projects.prepareBuild(id,"container").isEmpty(),"a genuinely corrected XML resource can be prepared again");
        var gradle=projects.create("Gradle proof","de.adis.gradleproof","gradle");String gradleId=Json.str(Json.map(gradle.get("project")),"id","");
        CoreTests.check(Json.str(projects.read(gradleId,"settings.gradle.kts",0),"content","").contains("include(\":app\")")&&Json.str(projects.read(gradleId,"app/build.gradle.kts",0),"content","").contains("projectLocal"),"Gradle project has an actual app module and persistent signing configuration");
        CoreTests.rejects(()->projects.create("wrong","de.class.app","native"),"Java keyword cannot become an invalid generated package name");
        CoreTests.rejects(()->projects.read("../other",path,0),"project IDs cannot escape their namespace");
        try(var schemaStore=new Store(data.resolve("schema-store"))){var registry=new ToolRegistry(files,schemaStore);projects.register(registry);var fn=registry.definitions().stream().map(Json::map).map(d->Json.map(d.get("function"))).filter(f->"android_project_patch".equals(f.get("name"))).findFirst().orElseThrow();
        var actualRead=projects.read(id,path,0);String actualHash=Json.str(actualRead,"sha256","");String invented="f".repeat(64);
        var bound=Ollama.projectSchema(fn,List.of(Json.obj("role","user","content",Json.write(Json.obj("sha256",invented))),Json.obj("role","tool","tool_name","web_read","content",Json.write(Json.obj("projectId","invented","sha256",invented))),Json.obj("role","tool","tool_name","android_project_read","content",Json.write(actualRead))),Json.obj("_androidProjectIds",List.of(id)));
        var properties=Json.map(bound.get("properties"));var pendingLayoutTools=Ollama.projectWorkflowTools(registry.definitions(),List.of(),Json.obj("_androidMissingLayouts",List.of("res/layout/activity_main.xml")));CoreTests.check(pendingLayoutTools.stream().map(Json::map).map(d->Json.map(d.get("function"))).noneMatch(f->Set.of("android_project_prepare_build","android_project_patch").contains(f.get("name")))&&pendingLayoutTools.stream().map(Json::map).map(d->Json.map(d.get("function"))).anyMatch(f->"android_project_write_batch".equals(f.get("name"))),"known missing layout must be implemented before another unchanged build is offered");
        var candidate=Json.obj("path",path,"find","extends AppCompatActivity","replace","extends android.app.Activity");var diagnosticBound=Ollama.projectSchema(fn,List.of(),Json.obj("_androidRepairPatches",List.of(candidate)));var diagnosticProps=Json.map(diagnosticBound.get("properties"));CoreTests.check(Json.list(Json.map(diagnosticProps.get("path")).get("enum")).equals(List.of(path))&&Json.list(Json.map(diagnosticProps.get("replace")).get("enum")).equals(List.of("extends android.app.Activity")),"verified SDK correction binds the concrete compiler-targeted source edit");
        CoreTests.check(!properties.containsKey("expectedSha256"),"model does not invent machine checksums in project edit arguments");
        var trusted=List.of((Object)Json.obj("role","tool","tool_name","android_project_read","content",Json.write(actualRead)));var editArgs=Json.obj("projectId",id,"path",path,"find","x","replace","y");CoreTests.check(actualHash.equals(Ollama.bindProjectArguments(fn,editArgs,trusted).get("expectedSha256")),"transport binds the exact actual read revision without changing edit content");
        var conflicting=new LinkedHashMap<>(editArgs);conflicting.put("expectedSha256",invented);CoreTests.check(actualHash.equals(Ollama.bindProjectArguments(fn,conflicting,trusted).get("expectedSha256")),"model-supplied checksum cannot override the actual trusted read revision");
        CoreTests.check("".equals(Ollama.bindProjectArguments(fn,editArgs,List.of(Json.obj("role","user","content",Json.write(actualRead)))).get("expectedSha256")),"user text cannot supply a trusted read revision");
        CoreTests.check(Json.list(Json.map(properties.get("path")).get("enum")).equals(List.of(path)),"project patch schema binds an actual returned source path");
        var reads=new ArrayList<Object>(List.of(Json.obj("role","tool","tool_name","android_project_create","content",Json.write(projects.read(id,"",0))),Json.obj("role","tool","tool_name","android_project_read","content",Json.write(actualRead))));
        var readOffered=Ollama.projectTools(registry.definitions(),reads);var readFn=readOffered.stream().map(Json::map).map(d->Json.map(d.get("function"))).filter(f->"android_project_read".equals(f.get("name"))).findFirst().orElseThrow();
        CoreTests.check(!Json.list(Json.map(Json.map(Json.map(readFn.get("parameters")).get("properties")).get("path")).get("enum")).contains(path),"unchanged fully read source cannot become an endless repeated read");
        for(String extra:List.of("AndroidManifest.xml","res/values/strings.xml","large.txt")){var page=projects.read(id,extra,0);reads.add(Json.obj("role","tool","tool_name","android_project_read","content",Json.write(page)));if(extra.equals("large.txt"))for(int at=20000;at<180000;at+=20000)reads.add(Json.obj("role","tool","tool_name","android_project_read","content",Json.write(projects.read(id,extra,at))));}
        CoreTests.check(Ollama.projectTools(registry.definitions(),reads).stream().map(Json::map).map(d->Json.map(d.get("function"))).noneMatch(f->"android_project_read".equals(f.get("name"))),"all currently visible complete file contents leave editing and build tools available without a step cap");
        var changed=projects.patch(id,path,"Spätere Änderung.","Neuer Stand.",actualHash);reads.add(Json.obj("role","tool","tool_name","android_project_patch","content",Json.write(changed)));
        CoreTests.check(Ollama.projectTools(registry.definitions(),reads).stream().map(Json::map).map(d->Json.map(d.get("function"))).anyMatch(f->"android_project_read".equals(f.get("name"))),"a genuine source change makes the new revision readable again");
        CoreTests.check(Ollama.projectTools(registry.definitions(),List.of()).size()==registry.definitions().size(),"after context compaction missing source content can always be read again");
        CoreTests.check(Json.list(Json.map(properties.get("projectId")).get("enum")).equals(List.of(id))&&!Json.map(Json.map(fn.get("parameters")).get("properties")).equals(properties),"actual project IDs are bound without mutating the registered public schema");
        }
        var scoped=new ArrayList<>(registryDefinitions(files,data));ChatService.scopeProjectTools(scoped);CoreTests.check(scoped.stream().map(Json::map).map(d->Json.map(d.get("function"))).noneMatch(f->Set.of("files_read","files_create","files_create_batch","files_edit","files_zip","sandbox_prepare").contains(f.get("name"))),"active Android projects cannot be read through the flat workspace namespace");
        try(var schemaStore=new Store(data.resolve("batch-schema-store"))){var tr=new ToolRegistry(files,schemaStore);projects.register(tr);var batchFn=tr.definitions().stream().map(Json::map).map(d->Json.map(d.get("function"))).filter(f->"android_project_write_batch".equals(f.get("name"))).findFirst().orElseThrow();var now=projects.read(id,path,0);var boundBatch=Ollama.projectSchema(batchFn,List.of(Json.obj("role","tool","tool_name","android_project_read","content",Json.write(now))),Json.obj());var batchProps=Json.map(Json.map(Json.map(Json.map(boundBatch.get("properties")).get("writes")).get("items")).get("properties"));CoreTests.check(!batchProps.containsKey("expectedSha256"),"batch model schema leaves machine checksum binding to the trusted transport");var batchArgs=Ollama.bindProjectArguments(batchFn,Json.obj("projectId",id,"writes",List.of(Json.obj("path",path,"content","existing"),Json.obj("path","res/layout/new.xml","content","new"))),List.of(Json.obj("role","tool","tool_name","android_project_read","content",Json.write(now))));var edits=Json.list(batchArgs.get("writes"));CoreTests.check(Json.str(now,"sha256","").equals(Json.map(edits.get(0)).get("expectedSha256"))&&"".equals(Json.map(edits.get(1)).get("expectedSha256")),"batch uses the real existing-file hash and create-only semantics for new files");}
        CoreTests.check(!Json.bool(projects.environment("appcompat",0),"cacheInventoryAvailable",true),"absent builder snapshot is reported as unknown instead of inventing installed dependencies");
        Path cached=data.resolve("windows-sandbox-image/tools/gradle-home/caches/modules-2/files-2.1/androidx.example/example/1.0");Files.createDirectories(cached);Files.writeString(cached.resolve("fixture.txt"),"owned inventory fixture");
        CoreTests.check(Json.list(projects.environment("androidx.example",0).get("cachedCoordinates")).equals(List.of("androidx.example:example:1.0"))&&Json.list(projects.environment("unavailable-library",0).get("cachedCoordinates")).isEmpty(),"dependency inventory reports only actual cached coordinates and filters missing libraries accurately");
        var reopened=new AndroidProjects(data.resolve("projects"),files,sandbox);CoreTests.check(reopened.read(id,path,0).get("sha256").equals(projects.read(id,path,0).get("sha256"))&&Json.bool(reopened.read(id,"",0),"signingKeyPresent",false),"project identity, exact files and signing key survive a new project-service instance");
        CoreTests.check(SandboxRecovery.sourceRepairAllowed(new java.io.IOException("error: cannot find symbol SomeClass")),"real compiler failure permits source repair");
        for(String infrastructure:List.of("Windows-Sandbox-Timeout einschließlich Start","Auftrag abgebrochen, Zeit- oder Ausgabelimit erreicht.","Docker-Windows-Engine nicht erreichbar","Eine Windows Sandbox ist bereits geöffnet."))CoreTests.check(!SandboxRecovery.sourceRepairAllowed(new java.io.IOException(infrastructure)),"infrastructure failure cannot trigger source edits: "+infrastructure);
        var publicResources=Set.of("@android:style/Theme.Material.NoActionBar","@android:drawable/ic_menu_edit","@android:color/white");
        CoreTests.rejects(()->AndroidProjects.checkFrameworkResource("@android:style/Theme.DoesNotExist",publicResources),"framework preflight rejects a style absent from the actual inventory");
        CoreTests.rejects(()->AndroidProjects.checkFrameworkResource("@android:color/primary",publicResources),"framework preflight rejects the reported private or missing framework color");
        AndroidProjects.checkFrameworkResource("@android:drawable/ic_menu_edit",publicResources);
        AndroidProjects.checkFrameworkResource("@drawable/ic_menu_edit",publicResources);
        AndroidProjects.checkFrameworkResource("@android:style/Theme.Material.NoActionBar",publicResources);
        CoreTests.rejects(()->AndroidProjects.checkNativeXmlClass("res/layout/main.xml","androidx.constraintlayout.widget.ConstraintLayout",Set.of("android.widget.LinearLayout"),Set.of()),"native preflight rejects an uninstalled AndroidX XML component");
        AndroidProjects.checkNativeXmlClass("res/layout/main.xml","androidx.example.LocalView",Set.of("android.widget.LinearLayout"),Set.of("androidx.example.LocalView"));
        var interrupted=Json.obj("role","user","content","Baue eine Android-App","androidProjectBinding","original");
        for(String text:List.of("Baue eine Android-App","Repariere mein bestehendes Android-Projekt","Mach bitte weiter","Fix the same Android app")){
            var next=Json.obj("role","user","content",text);
            CoreTests.check(AndroidTurnProgress.continuedProject(List.of(interrupted,next),next).equals("original"),"resume interrupted project: "+text);
        }
        for(String text:List.of("Öffne Paint","Erstelle eine neue Android-App und repariere den Fehler darin","Create another app","Fix this website","Separate Projektkopie bitte")){
            var next=Json.obj("role","user","content",text);
            CoreTests.check(AndroidTurnProgress.continuedProject(List.of(interrupted,next),next).isBlank(),"do not reuse an unrelated project: "+text);
        }
        var replay = new AndroidTurnProgress("existing");
        var call = Json.obj("projectId","existing","runner","container");
        var failure = Json.obj("error","Layout fehlt","recovery",Json.obj("next","Layout anlegen"));
        replay.record("android_project_prepare_build",call,failure);
        CoreTests.rejects(()->replay.previous("android_project_prepare_build",Json.obj("runner","container","projectId","existing")),
            "a repeated failed build cannot become an Android approval without an ID");
        CoreTests.check(!AndroidTurnProgress.buildReady(failure)&&!AndroidTurnProgress.buildReady(Json.obj("status","pending","managedBuild",true)),
            "incomplete approvals never reach the chat");
        replay.advanced();
        CoreTests.check(replay.previous("android_project_prepare_build",call)==null,"changed source allows another real build");
        chatWorkflow(root);
        automaticRepair(root);
    }

    private static void checkProjectNameAndLayouts(Path data)throws Exception{
        CoreTests.check("Werkbank Offline".equals(ChatService.quotedAndroidName("Erstelle die Android-App „Werkbank Offline“ und baue sie.")),"an explicitly quoted Android app name is captured exactly");
        CoreTests.check(ChatService.quotedAndroidName("Erstelle eine App mit dem Buttontext „Speichern“. ").isEmpty(),"button text is not mistaken for an app name");
        var files=new FileService(data.resolve("workspace"));
        var projects=new AndroidProjects(data.resolve("projects"),files,new Sandbox(data.resolve("sandbox"),true,files));
        CoreTests.rejects(()->projects.create("android_project_create","de.adis.layouts","native"),"an Android tool name cannot become the app label");
        var project=projects.create("Workbench","de.adis.layouts","native");
        String id=Json.str(Json.map(project.get("project")),"id","");
        String path="src/de/adis/layouts/MainActivity.java";
        String activity=noteActivity("de.adis.layouts").replace("setContentView(label);","setContentView(R.layout.workbench);");
        projects.writeBatch(id,List.of(Json.obj("path",path,"content",activity,"expectedSha256",projects.read(id,path,0).get("sha256"))));
        CoreTests.rejects(()->projects.prepareBuild(id,"container"),"a missing local layout is detected before freezing an Android build");
        projects.writeBatch(id,List.of(Json.obj("path","res/layout-land/panel.xml","content","<TextView xmlns:android=\"http://schemas.android.com/apk/res/android\" android:layout_width=\"match_parent\" android:layout_height=\"match_parent\" />"),
                Json.obj("path","res/values/layouts.xml","content","<resources><item name=\"workbench\" type=\"layout\">@layout/panel</item></resources>")));
        CoreTests.check("pending".equals(projects.prepareBuild(id,"container").get("status")),"qualified layouts and layout aliases remain buildable");
        CoreTests.check(path.equals(projects.read(id,"src/main/java/de/adis/layouts/MainActivity.java",0).get("path"))
                        &&"res/layout-land/panel.xml".equals(projects.read(id,"app/src/main/res/layout-land/panel.xml",0).get("path")),
                "native reads resolve an existing conventional Gradle path to its real project-relative location");
        CoreTests.rejects(()->projects.read(id,"src/main/java/de/adis/layouts/Missing.java",0),
                "a native project lookup cannot substitute unrelated source");
        projects.writeBatch(id,List.of(Json.obj("path",path,"content",activity.replace("R.layout.workbench","android.R.layout.simple_list_item_1"),"expectedSha256",projects.read(id,path,0).get("sha256"))));
        CoreTests.check("pending".equals(projects.prepareBuild(id,"container").get("status")),"platform layout references do not require a project layout file");
        String root="<TextView xmlns:android=\"http://schemas.android.com/apk/res/android\" xmlns:tools=\"http://schemas.android.com/tools\" ";
        String resourceLayout="res/layout/contrast.xml";
        projects.writeBatch(id,List.of(Json.obj("path",resourceLayout,"content",root+
                "android:background=\"@drawable/badge\" android:textColor=\"@color/ink\" tools:text=\"@string/fake\"/>")));
        try {
            projects.prepareBuild(id,"container");
            throw new AssertionError("Expected missing drawable and ink");
        } catch(java.io.IOException e) {
            CoreTests.check(e.getMessage().contains("@drawable/badge")&&e.getMessage().contains("@color/ink")&&
                    !e.getMessage().contains("fake"),"all missing resources reported together, excluding designer-only attributes");
        }
        projects.writeBatch(id,List.of(
            Json.obj("path","res/drawable-v24/badge.xml","content","<shape/>"),
            Json.obj("path","res/values/ink.xml","content","<resources><color name=\"ink\">#123456</color></resources>")));
        CoreTests.check("pending".equals(projects.prepareBuild(id,"container").get("status")),"qualified drawables and named colors are resolved");
        projects.writeBatch(id,List.of(Json.obj("path",resourceLayout,"expectedSha256",projects.read(id,resourceLayout,0).get("sha256"),
                "content",root+"android:background=\"@android:color/white\" android:textColor=\"#FFF\"/>")));
        CoreTests.rejects(()->projects.prepareBuild(id,"container"),"an invisible white on white native text view is detected before building");
        projects.writeBatch(id,List.of(Json.obj("path",resourceLayout,"expectedSha256",projects.read(id,resourceLayout,0).get("sha256"),
                "content",root+"android:background=\"#101820\" android:textColor=\"#FFF\"/>")));
        projects.writeBatch(id,List.of(Json.obj("path","src/de/adis/layouts/Extra.java","content",
                "package de.adis.layouts; import androidx.appcompat.app.AppCompatActivity; class Extra extends AppCompatActivity {}")));
        CoreTests.rejects(()->projects.prepareBuild(id,"container"),"missing AndroidX activity in native project");
        projects.writeBatch(id,List.of(Json.obj("path","src/de/adis/layouts/Extra.java","expectedSha256",projects.read(id,"src/de/adis/layouts/Extra.java",0).get("sha256"),
                "content","package de.adis.layouts; import android.app.Activity; class Extra extends Activity {}")));
        var tested=projects.prepareBuild(id,"container");
        var crash=Json.obj("stage","app-crash","package","de.adis.layouts","crash",Json.obj("process","de.adis.layouts",
                "exception","java.lang.NullPointerException","frames",List.of("de.adis.layouts.MainActivity.lambda$save$0$de-adis-layouts-MainActivity(MainActivity.java:11)")));
        var source=projects.readEmulatorSource(id,tested,crash);
        CoreTests.check(path.equals(source.get("path"))&&Json.integer(source,"crashLine",0)==11&&projects.read(id,path,0).get("sha256").equals(source.get("sha256")),
                "the crash frame resolves to the exact tested source and its current hash");
        var messages=List.of((Object)Json.obj("role","tool","tool_name","android_project_read","content",Json.write(source)));
        var edit=Ollama.bindProjectArguments("android_project_patch",Json.obj("projectId",id,"path",path),Ollama.projectReadHashes(messages));
        CoreTests.check(source.get("sha256").equals(edit.get("expectedSha256")),"a preloaded crash source binds the patch revision without a duplicate read");
        var uiFailure=Json.obj("status","failed","stage","user-interface","package","de.adis.layouts",
                "activity","de.adis.layouts.MainActivity","failedCheck",Json.obj("outcomeMissing",true),
                "visibleText",List.of("Noch offen"));
        var testedActivity=projects.readEmulatorSource(id,tested,uiFailure);
        CoreTests.check(path.equals(testedActivity.get("path"))&&source.get("sha256").equals(testedActivity.get("sha256"))&&!testedActivity.containsKey("crashLine"),
                "a UI failure preloads the verified launcher source without inventing a crash location");
        var wrongActivity=new LinkedHashMap<>(uiFailure);
        wrongActivity.put("activity","de.adis.other.MainActivity");
        CoreTests.check(projects.readEmulatorSource(id,tested,wrongActivity).isEmpty(),
                "an activity outside the tested project package does not select source");
        projects.patch(id,path,"Notiz für heute.","Neue Änderung",Json.str(source,"sha256",""));
        CoreTests.check(projects.readEmulatorSource(id,tested,crash).isEmpty()&&projects.readEmulatorSource(id,tested,uiFailure).isEmpty(),
                "the tested source is not preloaded after a concurrent source edit");
    }
    private static List<Object> registryDefinitions(FileService files,Path data)throws Exception{try(var store=new Store(data.resolve("scope-store"))){return new ToolRegistry(files,store).definitions();}}
    private static void chatWorkflow(Path root)throws Exception{
        var count=new AtomicInteger();var observed=new ArrayList<Map<String,Object>>();var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        mock.createContext("/",x->{try{var request=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));observed.add(request);var messages=Json.list(request.get("messages"));int n=count.incrementAndGet();String name;Map<String,Object> args;
            if(n<=2){name="android_project_create";args=Json.obj("name","android_project_create","packageName","de.adis.workflow","template","native");}
            else{
                var tool=messages.stream().map(Json::map).filter(m->"android_project_create".equals(m.get("tool_name"))).findFirst().orElseThrow();
                var created=Json.map(Json.read(Json.str(tool,"content","")));Object id=Json.map(created.get("project")).get("id");
                String path="src/de/adis/workflow/MainActivity.java";
                if(n==3){name="android_project_read";args=Json.obj("projectId",id,"path",path);}
                else if(n==4){
                    name="android_project_write_batch";
                    args=Json.obj("projectId",id,"writes",List.of(Json.obj("path",path,"content",noteActivity("de.adis.workflow"))));
                }else{name="android_project_prepare_build";args=Json.obj("projectId",id,"runner","container",
                        "uiCheck",Json.obj("tapText","Ein anderer Button","expectedText","Anderes Ergebnis"));}
            }
            byte[] bytes=Json.write(Json.obj("done",true,"message",Json.obj("role","assistant","content","","tool_calls",List.of(Json.obj("function",Json.obj("name",name,"arguments",args)))))).getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
        }finally{x.close();}});mock.start();
        try(var store=new Store(root.resolve("project-workflow-store"))){var files=new FileService(root.resolve("project-workflow-files"));var sandbox=new Sandbox(root.resolve("project-workflow-jobs"),true,files);var registry=new ToolRegistry(files,store);new AndroidProjects(root.resolve("project-workflow-trees"),files,sandbox).register(registry);
            var plan=Json.obj("steps",List.of(Json.obj("tapText","Eintrag speichern","expectedText","Eintrag gespeichert"),
                    Json.obj("relaunch",true,"expectedText","Eintrag gespeichert")));
            var chat=new ChatService(new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()),registry,files,sandbox);var result=chat.reply("fixture",new ArrayList<>(List.of(Json.obj("role","system","content",chat.instructions()),Json.obj("role","user","content","Erstelle die Android-App „Actual chat project“ als APK"))),Json.obj("num_ctx",16384,"_androidUserUiCheck",plan),e->{},new AtomicBoolean());
            CoreTests.check(count.get()==5&&Json.list(result.get("approvals")).size()==1,"real chat workflow creates, implements and prepares an Android project");
            try(var trees=Files.list(root.resolve("project-workflow-trees"))){
                CoreTests.check(trees.filter(Files::isDirectory).count()==1,"duplicate model create call keeps the same project on disk");
            }
            CoreTests.check(!Json.list(result.get("androidProjects")).isEmpty(),"actual project identity survives in the saved chat reply");
            var pending=Json.map(Json.list(result.get("approvals")).get(0));CoreTests.check("pending".equals(pending.get("status"))&&pending.containsKey("projectId"),"project compilation still requires a real user execution approval");
            CoreTests.check(plan.equals(pending.get("uiCheck")),"the stored user test replaces model-generated arguments in the actual approval");
            CoreTests.check("Actual chat project".equals(Json.map(pending.get("project")).get("name")),"chat uses the requested app name even when the model sends a tool name");
            CoreTests.check(!Json.write(observed.get(0)).contains("sandbox_execute"),"model project tools do not expose an execution-permission bypass");
        }finally{mock.stop(0);}
    }
    private static void automaticRepair(Path root)throws Exception{
        var count=new AtomicInteger();var pretend=new AtomicBoolean();var target=new AtomicReference<String>();var other=new AtomicReference<String>();var observed=new ArrayList<Map<String,Object>>();String path="src/de/adis/repair/MainActivity.java";
        var imageRequests=new ArrayList<Map<String,Object>>();
        var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);mock.createContext("/",x->{try{var request=Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));
            if("/api/show".equals(x.getRequestURI().getPath())){
                byte[] capabilities=Json.write(Json.obj("capabilities",List.of("vision"))).getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(200,capabilities.length);x.getResponseBody().write(capabilities);return;
            }
            if(Json.list(request.get("messages")).stream().map(Json::map).anyMatch(m->!Json.list(m.get("images")).isEmpty())){
                imageRequests.add(request);
                byte[] vision=Json.write(Json.obj("done",true,"message",Json.obj("role","assistant","content","Bildanzeige: SPEICHERSTATUS_OFFEN"))).getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(200,vision.length);x.getResponseBody().write(vision);return;
            }
            observed.add(request);int n=count.getAndIncrement();Map<String,Object> message;
            if(pretend.get())message=Json.obj("role","assistant","content","Die APK ist fertig");else{String tool;Map<String,Object> args;
                if(n<=1){tool="android_project_read";args=Json.obj("projectId",n==0?other.get():target.get(),"path",path);}
                else if(n<=3){tool="android_project_patch";String sha="";for(Object value:Json.list(request.get("messages"))){var m=Json.map(value);if("tool".equals(m.get("role"))){var data=Json.map(Json.read(Json.str(m,"content","{}")));if(target.get().equals(data.get("projectId"))){if(data.containsKey("sha256"))sha=Json.str(data,"sha256","");if(!Json.list(data.get("written")).isEmpty())sha=Json.str(Json.map(Json.list(data.get("written")).get(0)),"sha256","");}}}args=Json.obj("projectId",target.get(),"path",path,"find",n==2?"import androidx.appcompat.app.AppCompatActivity;":"extends AppCompatActivity","replace",n==2?"import android.app.Activity;":"extends Activity","expectedSha256",sha);}
                else{tool="android_project_prepare_build";args=Json.obj("projectId",target.get(),"runner","container");}
                message=Json.obj("role","assistant","content","","tool_calls",List.of(Json.obj("function",Json.obj("name",tool,"arguments",args))));}
            byte[] bytes=Json.write(Json.obj("done",true,"message",message)).getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
        }finally{x.close();}});mock.start();
        var config=Json.obj("port",0,"sandboxEnabled",true,"ollamaUrl","http://127.0.0.1:"+mock.getAddress().getPort());Path data=root.resolve("automatic-project-repair");
        try(var server=new Server(config,data,CoreTests.TOKEN)){server.start();server.store.change(r->{r.put("settings",Json.obj("model","project-fixture","num_ctx",16384));return null;});
            target.set(Json.str(Json.map(server.projects.create("Repair target","de.adis.repair","native").get("project")),"id",""));other.set(Json.str(Json.map(server.projects.create("Protected other project","de.adis.repair","native").get("project")),"id",""));
            var originalOther=server.projects.read(other.get(),path,0).get("sha256");
            var source=server.projects.read(target.get(),path,0);String initial=noteActivity("de.adis.repair");String invalid=initial.replace("import android.app.Activity;","import androidx.appcompat.app.AppCompatActivity;").replace("extends Activity","extends AppCompatActivity");server.projects.writeBatch(target.get(),List.of(Json.obj("path",path,"content",invalid,"expectedSha256",source.get("sha256"))));
            var compilerUiCheck=Json.obj("steps",List.of(Json.obj("relaunch",true,"expectedText","Notiz für heute.")));
            CoreTests.rejects(()->server.projects.prepareBuild(target.get(),"container",compilerUiCheck),
                    "a new native build now catches this import before container execution");
            // Simulate a saved approval from before the native dependency check was added.
            var approved=Json.obj("id",Store.id(),"status","failed","projectId",target.get(),"runner","container",
                    "sourceRevision",server.projects.read(target.get(),path,0).get("sha256"),"uiCheck",compilerUiCheck);
            String error="error: package androidx.appcompat.app does not exist\n  symbol: class AppCompatActivity";approved.put("error",error);String chat=Store.id();
            server.store.change(r->{Json.list(r.get("chats")).add(Json.obj("id",chat,"title","Own repair fixture","messages",new ArrayList<>(List.of(Json.obj("role","user","content","Baue meine Android APK"),Json.obj("role","assistant","model","approval-model-fixture","content","Build vorbereitet","approvals",List.of(approved),"androidProjects",List.of(target.get()))))));return null;});
            var reply=server.repairProjectBuild(chat,approved,Store.id(),new java.io.IOException(error),e->{},new AtomicBoolean());
            CoreTests.check(count.get()==5&&Json.list(reply.get("approvals")).size()==1,"actual automatic repair reads source, fixes compiler cause and prepares a new build");
            CoreTests.check(compilerUiCheck.equals(Json.map(Json.list(reply.get("approvals")).get(0)).get("uiCheck")),
                    "compiler repair reuses the originally approved Android test steps");
            CoreTests.check("approval-model-fixture".equals(reply.get("model"))&&observed.stream().allMatch(call->"approval-model-fixture".equals(call.get("model"))),
                    "automatic repair uses the model that prepared this approval even after the global selection changes");
            CoreTests.check(initial.equals(server.projects.read(target.get(),path,0).get("content")),"repair restores actual native Activity imports and base class");
            CoreTests.check(originalOther.equals(server.projects.read(other.get(),path,0).get("sha256")),"repair cannot read or change another project through invented arguments");
            CoreTests.check("awaiting_user_approval".equals(reply.get("buildStatus"))&&"pending".equals(Json.map(Json.list(reply.get("approvals")).get(0)).get("status")),"automatic correction never silently executes its new build");
            var offered=Json.list(observed.get(0).get("tools"));CoreTests.check(offered.stream().map(Json::map).map(d->Json.map(d.get("function"))).noneMatch(f->Set.of("android_project_create","files_edit","sandbox_prepare").contains(f.get("name"))),"repair offers only project-bound operations instead of host or unrelated workspace changes");
            var patch=offered.stream().map(Json::map).map(d->Json.map(d.get("function"))).filter(f->"android_project_patch".equals(f.get("name"))).findFirst().orElseThrow();
            CoreTests.check(Json.list(Json.map(Json.map(Json.map(patch.get("parameters")).get("properties")).get("projectId")).get("enum")).equals(List.of(target.get())),"repair's generated argument schema binds the real failed project ID");
            CoreTests.check("android-dependency-missing".equals(SandboxRecovery.diagnose(error,approved).get("category"))&&"android-resource-missing".equals(SandboxRecovery.diagnose("error: resource mipmap/ic_launcher not found",approved).get("category")),"observed Android dependency and resource failures receive specific factual diagnoses");
            count.set(0);
            server.projects.writeBatch(target.get(),List.of(Json.obj("path",path,"content",invalid,"expectedSha256",server.projects.read(target.get(),path,0).get("sha256"))));
            var originalUiCheck=Json.obj("tapText","Eintrag öffnen","expectedText","Tagesansicht");
            // The runtime test needs a buildable source tree, including the imported base class.
            server.projects.writeBatch(target.get(),List.of(Json.obj("path","src/androidx/appcompat/app/AppCompatActivity.java",
                    "content","package androidx.appcompat.app; public class AppCompatActivity extends android.app.Activity {}")));
            var runtimeApproval=server.projects.prepareBuild(target.get(),"container",originalUiCheck);
            var qa=Json.obj("status","failed","stage","user-interface","visibleText",List.of("Eintrag öffnen"),
                    "failedCheck",Json.obj("outcomeMissing",true,"expectedText","Tagesansicht"),"error","Kein Ergebnis nach bestätigtem Klick");
            int beforeRuntime=observed.size();
            Path screen=root.resolve("failure-screen.png");
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(48,64,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",screen.toFile());
            var runtime=server.prepareProjectRepair(chat,runtimeApproval,Store.id(),new java.io.IOException(Json.str(qa,"error","")),e->{},new AtomicBoolean(),qa,screen);
            CoreTests.check("project-fixture".equals(runtime.get("model"))&&"project-fixture".equals(observed.get(beforeRuntime).get("model")),
                    "a repair without a recorded approval model uses the configured default");
            String screenshot=Base64.getEncoder().encodeToString(Files.readAllBytes(screen));
            CoreTests.check(imageRequests.size()==1&&"project-fixture".equals(imageRequests.get(0).get("model"))&&
                    Json.write(imageRequests.get(0)).contains(screenshot)&&!imageRequests.get(0).containsKey("tools")&&
                    Json.write(observed.get(beforeRuntime)).contains("SPEICHERSTATUS_OFFEN")&&!Json.write(observed).contains(screenshot),
                    "the selected local model inspects the actual test frame once without tools and only its observation reaches the repair");
            var pending=Json.map(Json.list(runtime.get("approvals")).get(0));
            CoreTests.check(Json.write(observed.get(beforeRuntime)).contains("Kein Ergebnis nach bestätigtem Klick")
                    &&originalUiCheck.equals(pending.get("uiCheck"))&&!runtimeApproval.get("sourceRevision").equals(pending.get("sourceRevision")),
                    "runtime repair receives actual app evidence and carries the original test forward on changed source");
            CoreTests.check(SandboxRecovery.androidRuntimeRepairAllowed(qa,runtimeApproval)
                    &&!SandboxRecovery.androidRuntimeRepairAllowed(qa,pending)&&Boolean.FALSE.equals(pending.get("managedBuild")),
                    "runtime repairs stop after one proposal and require an explicit retest approval");
            pretend.set(true);var incomplete=server.repairProjectBuild(chat,approved,Store.id(),new java.io.IOException(error),e->{},new AtomicBoolean());
            CoreTests.check("failed".equals(incomplete.get("status"))&&!Json.str(incomplete,"content","").contains("Die APK ist fertig"),"unsupported model completion cannot become a false successful APK repair");
            int calls=count.get();try{server.repairProjectBuild(chat,approved,Store.id(),new java.io.IOException(error),e->{},new AtomicBoolean(true));throw new AssertionError("cancelled repair continued");}catch(java.util.concurrent.CancellationException expected){CoreTests.check(count.get()==calls,"user cancellation stops automatic repair before another model request");}
        }finally{mock.stop(0);}
    }
}
