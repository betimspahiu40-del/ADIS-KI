package de.adis.ai;

import java.util.List;
import java.util.Map;

final class NativeAppTests {
    public static void main(String[] args) {
        expect(NativeAppTurn.supports("erstelle jetz mal eine moderne android app als apk"));
        expect(NativeAppTurn.supports("Build a modern Android app as an APK"));
        for (String msg : List.of("Erstelle eine Kotlin Android App als APK",
            "Erstelle eine App als APK in meinem bestehenden Projekt",
            "Erstelle keine Android App als APK", "Wie kann ich eine App als APK erstellen?",
            "Build the APK for my existing app", "open Paint"))
            expect(!NativeAppTurn.supports(msg));

        var progress=new DesktopApkProgress();
        String activity="Ordner mit Leerzeichen/app/src/main/java/de/adis/MainActivity.java";
        String manifest="Ordner mit Leerzeichen/app/src/main/AndroidManifest.xml";
        var build=DesktopBridge.buildApkRequest(Json.obj("name","Test","projectPath",activity));
        expect(progress.resolve(build)==build);
        write(progress,activity,"a");
        expect(progress.resolve(build)==build);
        write(progress,manifest,"b");
        var fixed=progress.resolve(build);
        expect("Ordner mit Leerzeichen/app".equals(Json.map(fixed.get("arguments")).get("projectPath")));
        var failed=Json.obj("ok",false,"output","Unresolved reference");
        progress.observe(fixed,failed);
        expect(progress.blocked(fixed));
        var renamed=DesktopBridge.buildApkRequest(Json.obj("name","Test2","projectPath","Ordner mit Leerzeichen\\app"));
        expect(progress.blocked(renamed));
        write(progress,activity,"A");
        write(progress,"Ordner mit Leerzeichen/app/README.md","b");
        write(progress,"Ordner mit Leerzeichen/app2/src/Help.java","c");
        write(progress,"Ordner mit Leerzeichen/app/build-adis/build.log","d");
        expect(progress.blocked(fixed));
        write(progress,activity,"f");
        expect(!progress.blocked(fixed));
        progress.observe(fixed,failed);
        write(progress,"Ordner mit Leerzeichen/app/src/main/res/layout/main.xml","f");
        expect(!progress.blocked(fixed));
        var other=DesktopBridge.buildApkRequest(Json.obj("name","Test","projectPath","../"+activity));
        expect(progress.resolve(other)==other);
        var flat=new DesktopApkProgress();
        write(flat,"src/a/MainActivity.java","a");
        write(flat,"AndroidManifest.xml","b");
        var flatBuild=DesktopBridge.buildApkRequest(Json.obj("name","Test","projectPath","src/a/MainActivity.java"));
        expect(!Json.map(flat.resolve(flatBuild).get("arguments")).containsKey("projectPath"));
        flat.observe(flatBuild,Json.obj("ok",false,"output","Vom Nutzer abgelehnt"));
        expect(flat.stopped());
        for(int i=0;i<4;i++)progress.observe(fixed,failed);
        expect(progress.stopped());

        var data=Json.obj("title","Wasser & Tee", "subtitle","Eintrag speichern","accent","#000000",
            "implementation","void build() { button(root,\"Speichern\").setOnClickListener(v -> prefs.edit().putBoolean(\"saved\",true).apply()); }");
        var draft=NativeAppSource.parse(data,"");
        expect(draft.manifest("de.adis.example").contains("Wasser &amp; Tee"));
        expect(!draft.accent().equals("#000000"));
        expect(draft.java("de.adis.example").contains("package de.adis.example;"));
        for(String invalid:List.of("void build() { text(root,\"Hallo\",18); }",
            "void build() { setContentView(R.layout.activity_main); }", "public class MainActivity {}")){
            try {
                var copy=Json.map(Json.read(Json.write(data)));
                copy.put("implementation",invalid);
                NativeAppSource.parse(copy,"");
                throw new AssertionError("Invalid program accepted");
            } catch(IllegalArgumentException expected) {}
        }
        var desktop = new NativeAppTurn(true,"",""); desktop.accept(data);
        var batch = DesktopBridge.writeFilesRequest(arguments(desktop.tool()));
        var files=Json.list(Json.map(batch.get("arguments")).get("files"));
        expect(files.size()==2);
        var receipts=files.stream().map(Json::map).map(f->Json.obj("ok",true,"path",f.get("path"),
            "result",Json.obj("sha256","c".repeat(64)))).toList();
        var saved=Json.obj("ok",true,"output",Json.write(Json.obj("result",Json.obj("files",receipts))));
        var apk=new DesktopApkProgress();
        apk.observe(batch,saved);
        desktop.observe(saved,apk,false);
        String folder=Json.str(arguments(desktop.tool()),"projectPath","");
        expect(folder.startsWith("Wasser-Tee-") && !folder.contains("/"));
        desktop.observe(Json.obj("ok",true),apk,false);
        expect(desktop.done() && !desktop.failure().isEmpty());

        var mobile=new NativeAppTurn(false,"","");
        mobile.accept(data);
        var create=arguments(mobile.tool());
        String pkg=Json.str(create,"packageName","");
        mobile.observe(Json.obj("project",Json.obj("packageName",pkg,"id","owned")),apk,false);
        String path=Json.str(arguments(mobile.tool()),"path","");
        expect(path.equals("src/"+pkg.replace('.','/')+"/MainActivity.java"));
        mobile.observe(Json.obj("projectId","owned","path",path,"content","starter","sha256","1".repeat(64)),apk,false);
        expect("owned".equals(arguments(mobile.tool()).get("projectId")));
        mobile.observe(Json.obj("written",List.of(Json.obj("path",path))),apk,false);
        expect("owned".equals(arguments(mobile.tool()).get("projectId")));
        mobile.observe(Json.obj("status","awaiting_user_approval"),apk,false);
        expect(mobile.done()&&mobile.failure().isEmpty());
        replacementTests(apk,data);
        detectBrokenDrafts();
        System.out.println("PASS native app routing, write receipts, dismissal, build path, retry limits and both clients");
    }

    static void replacementTests(DesktopApkProgress apk,Map<String,Object> data) {
        String path="src/com/example/check/MainActivity.java";
        String task="Repariere mein bestehendes Android-Projekt und baue die APK. Lies zuerst "+path
                +". Ersetze die Datei dann vollständig.";
        for(String invalid:List.of(task.replace("vollständig","nicht vollständig"),task.replace("src/","../src/"),
                task.replace("Ersetze","Lies"),task+" Nutze Kotlin.",task+" Lies auch "+path))
            expect(NativeAppTurn.replacement(invalid,"bound")==null);
        expect(NativeAppTurn.replacement(task,"")==null);
        var mismatch=NativeAppTurn.replacement(task,"bound");
        var info=Json.obj("id","bound","template","native","name","Check","packageName","com.example.check");
        var tree=Json.obj("project",info,"files",List.of(Json.obj("path",path)));
        mismatch.observe(Json.obj("project",Json.obj("id","other")),apk,false);
        expect(mismatch.done()&&!mismatch.failure().isEmpty());
        var repair=NativeAppTurn.replacement(task,"bound");
        expect("bound".equals(arguments(repair.tool()).get("projectId")));
        repair.observe(tree,apk,false);
        expect(path.equals(arguments(repair.tool()).get("path")));
        repair.observe(Json.obj("projectId","bound","path",path,"content","broken","sha256","a".repeat(64)),apk,false);
        repair.accept(data);
        var write=arguments(repair.tool());
        expect("bound".equals(write.get("projectId"))&&"Check".equals(repair.title()));
        var entries=Json.list(write.get("writes"));
        expect(entries.size()==1 && path.equals(Json.map(entries.get(0)).get("path")));
        expect(Json.str(Json.map(entries.get(0)),"content","").contains("package com.example.check;"));
        var failed=NativeAppTurn.replacement(task,"bound");
        failed.observe(tree,apk,false);
        failed.observe(Json.obj("projectId","bound","path",path,"content","bad","hasMore",true),apk,false);
        expect(failed.done()&&!failed.failure().isEmpty());
    }

    static void detectBrokenDrafts() {
        var data=Json.obj("title","Shopping","subtitle","Your list","accent","#bbddff",
            "implementation","void build(){ checklist(root,\"Item\",\"Add\",\"Missing\",\"Done\"); }");
        var draft=NativeAppSource.parse(data,"");
        expect(draft.java("test.app").contains("void checklist("));
        for(String bad:List.of("s.setText(\"\"\");", "s.split(\"\\|\");",
                "getWindow().setBackgroundColor(123);", "ScrollView s=new ScrollView(this);s.addView(a);s.addView(b);")){
            try{
                AndroidUiChecks.checkDraft("Activity.java","class Activity{void build(){"+bad+"}}");
                throw new AssertionError("Invalid UI source accepted");
            }catch(IllegalArgumentException expected){}
        }
        AndroidUiChecks.checkDraft("Activity.java","class Activity{void build(){ScrollView s=new ScrollView(this);s.addView(a);s.removeAllViews();s.addView(b);}}");
        AndroidUiChecks.checkDraft("Activity.java","class Activity{void build(){ScrollView s=new ScrollView(this);if(ok)s.addView(a);else s.addView(b);}}");
    }

    private static void write(DesktopApkProgress progress,String path,String digit) {
        progress.observe(Json.obj("action","file.write","arguments",Json.obj("path",path)),
            Json.obj("ok",true,"output",Json.write(Json.obj("result",Json.obj("sha256",digit.repeat(64))))));
    }
    private static Map<String,Object> arguments(Map<String,Object> result) {
        var call=Json.map(Json.list(result.get("tool_calls")).get(0));
        return Json.map(Json.map(call.get("function")).get("arguments"));
    }
    private static void expect(boolean ok) { if (!ok) throw new AssertionError(); }
}
