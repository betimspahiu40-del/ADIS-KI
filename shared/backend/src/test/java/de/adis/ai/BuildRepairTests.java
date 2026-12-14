package de.adis.ai;
import java.nio.file.*;import java.util.*;
final class BuildRepairTests {
    static void run(Path root)throws Exception {
        Path workspace=root.resolve("repair-inputs");var files=new FileService(workspace);files.create("build.gradle.kts","plugins {}\n");
        var sandbox=new Sandbox(root.resolve("repair-jobs"),true,files);var approval=sandbox.prepare("Get-Content build.gradle.kts",List.of("build.gradle.kts"));
        var modelParameters=Json.map(Json.map(Sandbox.modelToolDefinition().get("function")).get("parameters"));
        CoreTests.rejects(()->ToolRegistry.validate(modelParameters,
                Json.obj("script","Write-Output ok","inputFiles",List.of(),"runner","windows_sandbox"),0),
                "AI shell tooling cannot select the interactive Windows Sandbox");
        CoreTests.check("4g".equals(approval.get("memory"))&&"C:\\job\\input".equals(approval.get("workingDirectory")),"sandbox approval shows four GiB and actual relative input working directory");
        Path profile = root.resolve("admin-toolchain-profile.json");
        var adminRunner = new Sandbox(root.resolve("admin-toolchain-jobs"),true,files,profile);
        CoreTests.check("adis-sandbox:ltsc2022".equals(adminRunner.prepare("Write-Output ok").get("image")),
                "sandbox uses the default image when Admin Controll has no approved tools");
        String baseImage = "sha256:" + "1".repeat(64), installedImage = "sha256:" + "2".repeat(64);
        Files.writeString(profile,Json.write(Json.obj("image",installedImage,"baseImage",baseImage)));
        var withTools = adminRunner.prepare("Write-Output ok");
        CoreTests.check(installedImage.equals(withTools.get("image")) &&
                "Admin Controll".equals(Json.map(withTools.get("toolchain")).get("profile")) &&
                "none".equals(withTools.get("network")) && "4g".equals(withTools.get("memory")),
                "custom tools are pinned in the approval without changing sandbox isolation");
        Files.writeString(profile,Json.write(Json.obj("image","--privileged","baseImage",baseImage)));
        CoreTests.rejects(()->adminRunner.prepare("Write-Output ok"),"custom toolchain profile cannot inject a Docker argument");
        Path frozen=root.resolve("repair-jobs/prepared-"+approval.get("id")+"/build.gradle.kts");Files.writeString(files.path("build.gradle.kts"),"changed later");Path job=Files.createDirectory(root.resolve("repair-execution"));Files.writeString(job.resolve("main.ps1"),"approved script");
        Path staged=Sandbox.stageInputs(job,Map.of("build.gradle.kts",frozen));
        CoreTests.check(Files.readString(staged.resolve("build.gradle.kts")).equals("plugins {}\n"),"real job input contains frozen approved Gradle source at relative working path");
        CoreTests.check(Files.readString(job.resolve("main.ps1")).equals("approved script"),"staging cannot overwrite the executed job script");
        CoreTests.rejects(()->sandbox.prepare("echo test",List.of("absent.gradle.kts")),"missing selected input rejected before execution");
        var diagnosis=SandboxRecovery.diagnose("Datei 'build.gradle.kts' fehlt!",approval);
        CoreTests.check("missing-file-or-working-directory".equals(diagnosis.get("category"))&&Json.list(diagnosis.get("selectedInputs")).contains("build.gradle.kts"),"repair distinguishes input paths and retains exact selected file names");
        var history=List.of((Object)Json.obj("approvals",List.of(Json.obj("status","failed","error","Datei fehlt","script","Get-Content build.gradle.kts","inputFiles",List.of("build.gradle.kts")))));
        CoreTests.check(SandboxRecovery.context(history).contains("build.gradle.kts")&&SandboxRecovery.context(history).contains("C:\\\\job\\\\input"),"model recovery gets actual failed script, error and job input directory");
        CoreTests.check(SandboxRecovery.context(List.of()).isEmpty(),"normal chat receives no invented failure context");
        var uiFailure=Json.obj("androidProjects",List.of("project-a"),"androidQa",Json.obj("status","failed",
                "stage","user-interface","uiStepsPassed",1,"visibleText",List.of("Tagesansicht fehlt"),"error","Testschritt fehlgeschlagen"));
        var uiFixed=Json.obj("androidProjects",List.of("project-a"),"androidQa",Json.obj("status","passed"));
        CoreTests.check(SandboxRecovery.androidTestContext(List.of(uiFailure),"project-a").contains("Tagesansicht fehlt"),
                "same-project repair receives observed Android UI state");
        CoreTests.check(SandboxRecovery.androidTestContext(List.of(uiFailure),"project-b").isEmpty()&&
                SandboxRecovery.androidTestContext(List.of(uiFailure,uiFixed),"project-a").isEmpty(),
                "other projects and successful retests exclude the old Android UI failure");
        var toastFailure=Json.obj("stage","user-interface","failedCheck",Json.obj("action","tap",
                "expectedText","Bitte Werkzeug eingeben","outcomeMissing",true));
        var toastSource=Json.obj("content","if (empty) {\n    Toast.makeText(this, \"Bitte Werkzeug eingeben\", Toast.LENGTH_SHORT).show();\n}");
        CoreTests.check(SandboxRecovery.androidToastHint(toastFailure,toastSource).contains("in Zeile 2")
                        &&SandboxRecovery.androidToastHint(toastFailure,toastSource).contains("Statusansicht"),
                "verified Toast source explains why an expected persistent UI message was missing");
        CoreTests.check(SandboxRecovery.androidToastHint(toastFailure,Map.of()).isBlank()&&
                        SandboxRecovery.androidToastHint(toastFailure,Json.obj("content","// Toast.makeText(this, \"Bitte Werkzeug eingeben\", Toast.LENGTH_SHORT).show();")).isBlank(),
                "Toast diagnosis needs a matching line in the verified tested source");
        var crash=Json.obj("status","failed","stage","app-crash","package","de.adis.qa.workbench","crashDuring","launch",
                "crash",Json.obj("process","de.adis.qa.workbench","exception","java.lang.NullPointerException",
                        "frames",List.of("de.adis.qa.workbench.MainActivity.onCreate(MainActivity.java:36)")));
        CoreTests.check(SandboxRecovery.androidRuntimeRepairAllowed(crash,Map.of())&&
                        !SandboxRecovery.androidRuntimeRepairAllowed(crash,Map.of("runtimeRepair",true)),
                "a confirmed APK crash allows one approval-bound runtime repair without visible UI");
        String crashContext=SandboxRecovery.androidTestContext(crash,"project-a");
        CoreTests.check(crashContext.contains("java.lang.NullPointerException")&&crashContext.contains("MainActivity.java:36"),
                "the Android crash type and application source line reach same-project repair");
        Json.map(crash.get("crash")).put("process","de.adis.qa.workbench.other");
        CoreTests.check(!SandboxRecovery.androidRuntimeRepairAllowed(crash,Map.of())&&
                        !SandboxRecovery.androidTestContext(crash,"project-a").contains("MainActivity.java:36"),
                "a different Android package cannot trigger the repair or inject its crash data");
        CoreTests.check("docker-engine-unavailable".equals(SandboxRecovery.diagnose("Docker-Windows-Engine nicht erreichbar: Zeitlimit",approval).get("category")),"runtime readiness failure is not confused with missing Gradle or bad source code");
        var wrapper=SandboxRecovery.diagnose("The term '.\\gradlew.bat' is not recognized as the name of a cmdlet",approval);
        CoreTests.check("gradle-wrapper-unavailable".equals(wrapper.get("category"))&&Json.str(wrapper,"next","").contains("Build-Apk.ps1"),"missing wrapper produces concrete installed-build-tool recovery");
        String longError="BUILD START\n"+"build progress\n".repeat(2000)+"ACTUAL_FINAL_FAILURE missing App.kt";
        String excerpt=SandboxRecovery.excerpt(longError,4000);
        CoreTests.check(excerpt.length()<=4000&&excerpt.contains("BUILD START")&&excerpt.contains("ACTUAL_FINAL_FAILURE"),"bounded build error retains its beginning and actual failure at the end");
        CoreTests.rejects(()->sandbox.prepare(".\\gradlew.bat assembleRelease",List.of("build.gradle.kts")),"invalid wrapper is rejected before an execution approval exists");
        CoreTests.rejects(()->sandbox.prepare("call gradlew.bat assembleDebug",List.of(),"cmd"),"CMD wrapper also receives preflight recovery");
        if(System.getProperty("os.name").startsWith("Windows")){
            CoreTests.rejects(()->sandbox.prepare("if ($true) {",List.of()),"PowerShell syntax is parsed without executing it");
            ScriptPreflight.check(root,"Write-Output '.\\gradlew.bat'","powershell");
            ScriptPreflight.check(root,"$code = @'\n.\\gradlew.bat assembleDebug\n'@\nWrite-Output $code","powershell");
            CoreTests.check(true,"wrapper text inside strings and source files is not mistaken for an invocation");
            CoreTests.rejects(()->sandbox.prepare("$env:GRADLE_HOME='C:\\Users\\Public\\Documents\\Android\\sdk\\gradle\\bin'\nif(-not(Test-Path \"$env:GRADLE_HOME\\gradle.bat\")){exit 1}",List.of()),"reported invented host Gradle path is rejected before approval");
            CoreTests.rejects(()->sandbox.prepare("& \"$env:GRADLE_HOME\\gradlew.bat\" assembleRelease",List.of()),"expandable wrapper invocation is also detected");
            ScriptPreflight.check(root,"$env:GRADLE_HOME='C:\\tools\\gradle'\n$env:ANDROID_HOME='C:\\tools\\android'\nWrite-Output ready","powershell");
            CoreTests.check(true,"actual installed toolchain paths remain valid");
            CoreTests.check("toolchain-path-invalid".equals(SandboxRecovery.diagnose("Fehler: Gradle nicht gefunden",approval).get("category")),"missing-Gradle claim is diagnosed with actual installed tool paths");
        }
        var mcp=new DesktopMcpTools();var definitions=new ArrayList<Object>();var schema=Json.obj("type","object","properties",Json.obj("studio_id",Json.obj("type","string"),"code",Json.obj("type","string")),"required",List.of("studio_id","code"),"additionalProperties",false);
        var catalog=Json.obj("server","real-server","studioIds",List.of("actual-studio"),"tools",List.of(Json.obj("name","execute_luau","inputSchema",schema)));
        int loaded=mcp.registerCatalog(Json.obj("ok",true,"output",Json.write(Json.obj("result",catalog))),definitions);
        CoreTests.check(loaded==1&&definitions.size()==1,"authenticated desktop catalog preloads directly callable MCP schema");
        String function=Json.str(Json.map(Json.map(definitions.get(0)).get("function")),"name","");
        CoreTests.check(Json.str(Json.map(mcp.request(function,Json.obj("studio_id","actual-studio","code","return true")).get("arguments")),"action","").equals("mcp.call"),"preloaded MCP function remains bound to desktop execution");
        CoreTests.rejects(()->mcp.request(function,Json.obj("studio_id","invented-studio","code","return true")),"preloaded schema rejects invented Roblox Studio IDs");
        repairLoop(root);
    }
    private static void repairLoop(Path root)throws Exception{
        var count=new java.util.concurrent.atomic.AtomicInteger();var requests=new ArrayList<String>();
        var mock=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),8);
        mock.createContext("/",exchange->{try{
            requests.add(new String(exchange.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            String script=count.incrementAndGet()==1?".\\gradlew.bat assembleRelease":"& 'C:\\tools\\Build-Apk.ps1' -Project 'C:\\job\\input' -Output 'C:\\job\\output\\app.apk'";
            byte[] bytes=Json.write(Json.obj("done",true,"message",Json.obj("role","assistant","content","","tool_calls",List.of(Json.obj("function",Json.obj("name","sandbox_prepare","arguments",Json.obj("script",script,"inputFiles",List.of()))))))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);
        }finally{exchange.close();}});mock.start();
        try(var store=new Store(root.resolve("preflight-loop-store"))){
            var files=new FileService(root.resolve("preflight-loop-files"));var sandbox=new Sandbox(root.resolve("preflight-loop-jobs"),true,files);
            var service=new ChatService(new Ollama("http://127.0.0.1:"+mock.getAddress().getPort()),new ToolRegistry(files,store),files,sandbox);
            var result=service.reply("fixture",new ArrayList<>(List.of(Json.obj("role","system","content",service.instructions()),Json.obj("role","user","content","Korrigiere den Buildfehler"))),Settings.defaults(),event->{},new java.util.concurrent.atomic.AtomicBoolean());
            var approvals=Json.list(result.get("approvals"));
            CoreTests.check(count.get()==2&&approvals.size()==1&&Json.str(Json.map(approvals.get(0)),"script","").contains("Build-Apk.ps1"),"chat automatically replaces rejected wrapper with corrected pending build preparation");
            CoreTests.check(requests.get(1).contains("gradle-wrapper-unavailable")&&requests.get(1).contains("Build-Apk.ps1"),"model receives concrete sandbox recovery instead of irrelevant MCP advice");
            CoreTests.check("pending".equals(Json.map(approvals.get(0)).get("status")),"corrected model script still requires real user execution approval");
        }finally{mock.stop(0);}
    }
}
