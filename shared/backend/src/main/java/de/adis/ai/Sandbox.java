package de.adis.ai;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** The model can prepare scripts. Only the authenticated user can execute a one-time approval. */
public final class Sandbox {
    public static final int MEMORY_MIB=4096;
    private static final String DEFAULT_IMAGE = "adis-sandbox:ltsc2022";
    private static final String IMAGE_ID = "sha256:[a-f0-9]{64}";
    private record Approval(Map<String,Object> details,Map<String,Path> inputs){}
    private record AdminToolchain(String image, String baseImage) {}
    private final Path root;private final boolean enabled;private final FileService files;
    private final Path toolchainProfile;
    private final Map<String,Approval> approvals=new ConcurrentHashMap<>();
    public Sandbox(Path root,boolean enabled)throws IOException{this(root,enabled,null);}
    public Sandbox(Path root,boolean enabled,FileService files)throws IOException{
        this(root,enabled,files,defaultToolchainProfile());
    }
    Sandbox(Path root,boolean enabled,FileService files,Path toolchainProfile)throws IOException{
        this.root=root.toAbsolutePath().normalize();this.enabled=enabled;this.files=files;Files.createDirectories(this.root);
        this.toolchainProfile=toolchainProfile;
    }
    public boolean isEnabled(){return enabled;}
    public boolean windowsSandboxReady(){return WindowsSandboxRunner.available(root.getParent().resolve("windows-sandbox-image/tools"));}
    public static Map<String,Object> toolDefinition(){return Json.obj("type","function","function",Json.obj(
        "name","sandbox_prepare","description","Bereitet ein Windows-Skript zur Nutzerfreigabe vor. language: powershell, cmd oder python. Node.js per node.exe und npm.cmd aus PowerShell/CMD nutzbar. Python, PyInstaller, Pillow, Requests, pytest, Ruff, .NET SDK, JDK17, Gradle und Android SDK35 sind vorinstalliert. Kein Netzwerk; 15 Minuten, 4 GiB RAM, 2 CPUs. Eingaben und Arbeitsverzeichnis C:\\job\\input, fertige Anhänge unter C:\\job\\output, maximal 920 MiB je Datei. C:\\tools\\BUILD-HELP.md enthält die echten Pfade. APK: Build-Apk.ps1. Windows-App mit Fenster: Build-Exe.ps1 -Kind winforms -Name AppName oder -Kind python -Gui -Name AppName. Projektquellen als ZIP exportieren, wenn der Nutzer sie anfordert. Keine Host-Pfade oder fehlenden Abhängigkeiten erfinden.",
        "parameters",Json.obj("type","object","properties",Json.obj("script",Json.obj("type","string"),"runner",Json.obj("type","string","enum",List.of("container","windows_sandbox"),"description","container: Docker/Hyper-V; windows_sandbox: separate Microsoft Windows Sandbox, nur wenn eingerichtet"),"language",Json.obj("type","string","enum",List.of("powershell","cmd","python")),"inputFiles",Json.obj("type","array","items",Json.obj("type","string"),"maxItems",8)),"required",List.of("script","inputFiles"),"additionalProperties",false)));}
    static Map<String,Object> modelToolDefinition(){
        var tool=toolDefinition();
        var function=Json.map(tool.get("function"));
        var parameters=Json.map(function.get("parameters"));
        Json.map(parameters.get("properties")).put("runner",Json.obj("type","string","enum",List.of("container")));
        return tool;
    }
    Map<String,Object> activeToolDefinition() {
        var tool = modelToolDefinition();
        if (toolchainProfile != null && Files.isRegularFile(toolchainProfile, LinkOption.NOFOLLOW_LINKS)) {
            var function = Json.map(tool.get("function"));
            function.put("description", function.get("description") + " Ein lokal freigegebener Werkzeugstand aus Admin Controll ist aktiv. Zusätzliche Werkzeuge bei Bedarf lesend im Container suchen, etwa per Get-Command oder unter C:\\Program Files.");
        }
        return tool;
    }
    private static Path defaultToolchainProfile() {
        String localData = System.getenv("LOCALAPPDATA");
        return localData == null || localData.isBlank() ? null : Path.of(localData, "AdisAdminControll", "container-toolchain.json");
    }
    private AdminToolchain readToolchainProfile() {
        if (toolchainProfile == null) return null;
        try {
            var attributes = Files.readAttributes(toolchainProfile, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile() || attributes.size() > 1024) throw new IOException("Ungültige Profildatei");
            var profile = Json.map(Json.read(Files.readString(toolchainProfile, StandardCharsets.UTF_8)));
            String image = Json.str(profile,"image",""), base = Json.str(profile,"baseImage","");
            if (!image.matches(IMAGE_ID) || !base.matches(IMAGE_ID) || image.equals(base))
                throw new IOException("Ungültige Image-Kennung");
            return new AdminToolchain(image, base);
        } catch (NoSuchFileException absent) {
            return null;
        } catch (IOException | RuntimeException error) {
            throw new IllegalArgumentException("Der Werkzeugstand ist ungültig. In Admin Controll erneut übernehmen oder zurücksetzen.", error);
        }
    }
    private static void verifyToolchain(AdminToolchain profile, java.util.concurrent.atomic.AtomicBoolean cancelled) throws Exception {
        String metadata = command(List.of("docker", "image", "inspect", DEFAULT_IMAGE, profile.image()), 15, cancelled);
        var images = Json.list(Json.read(metadata));
        if (images.size() != 2) throw new IOException("Docker meldet einen unvollständigen Werkzeugstand.");
        var base = Json.map(images.get(0));
        var image = Json.map(images.get(1));
        var labels = Json.map(Json.map(image.get("Config")).get("Labels"));
        if (!profile.baseImage().equals(base.get("Id")) || !profile.image().equals(image.get("Id")) ||
            !"windows".equals(image.get("Os")) || !"1".equals(labels.get("de.adis.admin-controll.toolchain")) ||
            !profile.baseImage().equals(labels.get("de.adis.admin-controll.base")))
            throw new IOException("Der Werkzeugstand passt nicht zur aktuellen Container-Basis. In Admin Controll zurücksetzen.");
        var baseLayers = Json.list(Json.map(base.get("RootFS")).get("Layers"));
        var imageLayers = Json.list(Json.map(image.get("RootFS")).get("Layers"));
        if (baseLayers.isEmpty() || imageLayers.size() < baseLayers.size() ||
            !imageLayers.subList(0, baseLayers.size()).equals(baseLayers))
            throw new IOException("Dem Werkzeug-Image fehlt die freigegebene Container-Basis.");
    }
    public Map<String,Object> prepare(String script){return prepare(script,List.of());}
    public Map<String,Object> prepare(String script,List<Object> names){return prepare(script,names,"powershell");}
    public Map<String,Object> prepare(String script,List<Object> names,String language){return prepare(script,names,language,"container");}
    public Map<String,Object> prepare(String script,List<Object> names,String language,String runner){
        return prepare(script,names,language,runner,false);
    }
    Map<String,Object> prepareAndroid(String script,String archive,String runner){
        return prepare(script,List.of(archive),"powershell",runner,true);
    }
    private synchronized Map<String,Object> prepare(String script,List<Object> names,String language,String runner,boolean androidBuild){
        if(!List.of("container","windows_sandbox").contains(runner))throw new IllegalArgumentException("Unbekannte Sandbox-Laufzeit");
        if(runner.equals("windows_sandbox")&&!windowsSandboxReady())throw new IllegalArgumentException("Separate Windows Sandbox ist noch nicht eingerichtet");
        if(!List.of("powershell","cmd","python").contains(language))throw new IllegalArgumentException("Skriptsprache muss powershell, cmd oder python sein");
        if(!enabled)throw new IllegalArgumentException("Windows-Sandbox ist deaktiviert. Erst auf Windows prüfen und aktivieren.");
        if(script.isBlank()||script.length()>50000)throw new IllegalArgumentException("Skript muss 1 bis 50.000 Zeichen enthalten");
        ScriptPreflight.check(root.getParent(),script,language);
        approvals.entrySet().removeIf(e->{if(Instant.parse(e.getValue().details.get("expires").toString()).isBefore(Instant.now())){discard(e.getValue());return true;}return false;});
        if(approvals.size()>=8)throw new IllegalArgumentException("Zu viele ausstehende Freigaben");
        if(names.size()>8)throw new IllegalArgumentException("Maximal acht Eingabedateien");
        AdminToolchain adminTools = runner.equals("container") ? readToolchainProfile() : null;
        String id=Store.id();var inputs=new LinkedHashMap<String,Path>();long total=0;
        Path snapshot=root.resolve("prepared-"+id);
        try{Files.createDirectory(snapshot);
        for(Object value:names){
            if(files==null||!(value instanceof String name))throw new IllegalArgumentException("Eingabedateien nicht verfügbar");
            if(inputs.containsKey(name))throw new IllegalArgumentException("Doppelte Eingabedatei");
            try{Path source=files.path(name);if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS))throw new IOException("Keine reguläre Datei");total+=Files.size(source);if(total>FileService.LIMIT)throw new IllegalArgumentException("Eingabedateien zusammen maximal 920 MiB");Path frozen=snapshot.resolve(name);inputs.put(name,frozen);Files.copy(source,frozen);}
            catch(IOException e){throw new IllegalArgumentException("Eingabedatei nicht lesbar: "+name,e);}
        }
        }catch(Exception error){discard(new Approval(Json.obj("id",id),inputs));throw error instanceof RuntimeException runtime?runtime:new IllegalArgumentException("Eingabekopie fehlgeschlagen",error);}
        String image = runner.equals("container") ? (adminTools == null ? DEFAULT_IMAGE : adminTools.image()) : "Microsoft Windows Sandbox";
        var toolchain = SandboxRecovery.toolchain();
        if (adminTools != null) toolchain.put("profile", "Admin Controll");
        var details=Json.obj("id",id,"script",script,"language",language,"runner",runner,"expires",Instant.now().plusSeconds(300).toString(),"image",image,"network","none","isolation","hyperv","memory",runner.equals("container")?"4g":WindowsSandboxRunner.MEMORY_MIB+" MiB","toolchain",toolchain,"workingDirectory","C:\\job\\input","workspaceLimitBytes",FileService.WORKSPACE_LIMIT,"fileLimitBytes",FileService.LIMIT,"inputFiles",new ArrayList<>(inputs.keySet()),"status","pending");
        if(androidBuild)details.put("managedBuild",true);
        approvals.put(id,new Approval(details,inputs));return Json.map(Json.read(Json.write(details)));
    }
    public Map<String,Object> execute(String approvalId)throws Exception{return execute(approvalId,new java.util.concurrent.atomic.AtomicBoolean());}
    public synchronized Map<String,Object> execute(String approvalId,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        var approval=approvals.remove(approvalId);
        if(approval==null)throw new SecurityException("Freigabe fehlt oder ist abgelaufen");
        Path execution=null;boolean exported=false;try{
        if(Instant.parse(approval.details.get("expires").toString()).isBefore(Instant.now()))throw new SecurityException("Freigabe fehlt oder ist abgelaufen");
        if(!System.getProperty("os.name").startsWith("Windows"))throw new IOException("Echte Windows-Container benötigen einen Windows-Host");
        String runner=Json.str(approval.details,"runner","container");if(runner.equals("container")){String engine;try{engine=command(List.of("docker","version","--format","{{.Server.Os}}"),30,cancelled).strip();}catch(IOException error){throw new IOException("Docker-Windows-Engine nicht erreichbar: "+error.getMessage(),error);}if(!engine.equals("windows"))throw new IOException("Docker verwendet nicht die Windows-Engine");}
        String image = Json.str(approval.details,"image",DEFAULT_IMAGE);
        if (runner.equals("container") && !image.equals(DEFAULT_IMAGE)) {
            var profile = readToolchainProfile();
            if (profile == null || !image.equals(profile.image()))
                throw new SecurityException("Der Werkzeugstand wurde geändert. Bitte den Auftrag neu vorbereiten und freigeben.");
            verifyToolchain(profile, cancelled);
        }
        String id=Store.id(),name="adis-"+id;Path dir=root.resolve(id);Files.createDirectories(dir);execution=dir;
        Path input=stageInputs(dir,approval.inputs);Files.createDirectory(dir.resolve("output"));
        Files.writeString(dir.resolve(".adis-inputs.json"),Json.write(Json.obj("workingDirectory","C:\\job\\input","inputFiles",new ArrayList<>(approval.inputs.keySet()),"outputDirectory","C:\\job\\output")),StandardCharsets.UTF_8);
        String language=Json.str(approval.details,"language","powershell"),extension=switch(language){case "python"->"py";case "cmd"->"cmd";default->"ps1";};
        String prefix=language.equals("powershell")?"\uFEFF$OutputEncoding = [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)\r\n":language.equals("cmd")?"@echo off\r\nchcp 65001 >nul\r\n":"";
        Files.writeString(dir.resolve("main."+extension),prefix+approval.details.get("script"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        var args=new ArrayList<>(List.of("docker","run","--name",name,"--rm","--pull=never","--isolation=hyperv","--network=none","--memory=4g","--workdir","C:\\job\\input","--cpu-count=2","--user","ContainerUser","--env","PYTHONUTF8=1",
            "--mount","type=bind,source="+dir+",target=C:\\job",image));
        args.addAll(switch(language){case "python"->List.of("python.exe","-u","C:\\job\\main.py");case "cmd"->List.of("cmd.exe","/D","/C","C:\\job\\main.cmd");default->List.of("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File","C:\\job\\main.ps1");});
        String output;
        try{output=runner.equals("windows_sandbox")?WindowsSandboxRunner.run(dir,root.getParent().resolve("windows-sandbox-image/tools"),language,cancelled):command(args,900,cancelled);}
        finally{if(runner.equals("container")){boolean interrupted=Thread.interrupted();try{command(List.of("docker","rm","-f",name),10);}catch(Exception ignored){}finally{if(interrupted)Thread.currentThread().interrupt();}}}
        var artifacts=exportOutputs(dir,id,Json.bool(approval.details,"managedBuild",false));
        exported=true;
        return Json.obj("output",output,"directory",id,"status","completed","files",artifacts);
        }finally{discard(approval);if(exported&&execution!=null)try{clearJob(execution);}catch(IOException error){System.err.println("Sandbox temp cleanup: "+error.getClass().getSimpleName());}}
    }
    static Path stageInputs(Path job,Map<String,Path> inputs)throws IOException {
        Path input=Files.createDirectory(job.resolve("input"));
        for(var entry:inputs.entrySet()){
            Path target=input.resolve(entry.getKey()).normalize();
            if(!target.getParent().equals(input)||Files.isSymbolicLink(entry.getValue()))throw new IOException("Ungültiger Eingabepfad");
            Files.copy(entry.getValue(),target);
        }
        return input;
    }
    void clearJob(Path directory)throws IOException {
        Path target=directory.toAbsolutePath().normalize();if(!target.getParent().equals(root)||!target.getFileName().toString().matches("[a-f0-9-]{36}")||Files.isSymbolicLink(target))throw new IOException("Ungültiger temporärer Auftrag");
        Path real=target.toRealPath();var visited=new HashSet<Path>();
        Files.walkFileTree(target,new SimpleFileVisitor<Path>(){
            public FileVisitResult preVisitDirectory(Path dir,java.nio.file.attribute.BasicFileAttributes attributes)throws IOException {
                Path resolved=dir.toRealPath();if(attributes.isOther()||!resolved.startsWith(real)||!visited.add(resolved)){Files.delete(dir);return FileVisitResult.SKIP_SUBTREE;}return FileVisitResult.CONTINUE;
            }
            public FileVisitResult visitFile(Path file,java.nio.file.attribute.BasicFileAttributes attributes)throws IOException{Files.delete(file);return FileVisitResult.CONTINUE;}
            public FileVisitResult postVisitDirectory(Path dir,IOException error)throws IOException{if(error!=null)throw error;Files.delete(dir);return FileVisitResult.CONTINUE;}
        });
    }
    private void discard(Approval approval){
        Path snapshot=root.resolve("prepared-"+approval.details.get("id")).normalize();
        if(!snapshot.getParent().equals(root)||Files.isSymbolicLink(snapshot))return;
        for(Path file:approval.inputs.values())if(file.normalize().getParent().equals(snapshot))try{Files.deleteIfExists(file);}catch(IOException ignored){}
        try{Files.deleteIfExists(snapshot);}catch(IOException ignored){}
    }
    List<Object> exportOutputs(Path dir,String id)throws IOException {
        return exportOutputs(dir,id,false);
    }
    List<Object> exportOutputs(Path dir,String id,boolean androidBuild)throws IOException {
        if(files==null)return List.of();Path output=dir.resolve("output");
        if(Files.isSymbolicLink(output)||!output.toRealPath().startsWith(dir.toRealPath()))throw new IOException("Ungültiger Ausgabeordner");
        var exports=new LinkedHashMap<String,Path>();long total=0;
        try(var stream=Files.list(output)){
            for(Path item:stream.limit(11).toList()){
                if(Files.isSymbolicLink(item)||!Files.isRegularFile(item,LinkOption.NOFOLLOW_LINKS)||!item.toRealPath().getParent().equals(output.toRealPath()))throw new IOException("Nur reguläre Dateien direkt im Ausgabeordner exportieren");
                String original=item.getFileName().toString();files.path(original);
                long size=Files.size(item);if(size>FileService.LIMIT||total+size>2L*1024*1024*1024||exports.size()>=10)throw new IOException("Ausgabe: maximal zehn Dateien, 920 MiB je Datei, 2 GiB insgesamt");
                total+=size;
                exports.put(original,item);
            }
        }
        synchronized(files){
            var created=new ArrayList<Object>();
            try{
                for(var entry:exports.entrySet()){
                    String original=entry.getKey(), name=original;
                    if(androidBuild && original.endsWith(".apk.idsig") &&
                            exports.containsKey(original.substring(0,original.length()-".idsig".length())))continue;
                    if(!original.matches("(?i).*\\.(apk|exe|zip)")||Files.exists(files.path(original),LinkOption.NOFOLLOW_LINKS)){
                        String prefix="sandbox-"+id.substring(0,8)+"-";
                        name=prefix+original.substring(Math.max(0,original.length()-(120-prefix.length())));
                    }
                    try(var input=Files.newInputStream(entry.getValue())){created.add(files.writeStream(name,input));}
                }
                return created;
            }
            catch(IOException|RuntimeException e){for(Object artifact:created)try{files.delete(Json.str(Json.map(artifact),"name",""));}catch(IOException ignored){}throw e;}
        }
    }
    private static String command(List<String> args,int seconds)throws Exception {
        return command(args,seconds,new java.util.concurrent.atomic.AtomicBoolean());
    }
    static String command(List<String> args,int seconds,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        return command(args,seconds,cancelled,null);
    }
    static String command(List<String> args,int seconds,java.util.concurrent.atomic.AtomicBoolean cancelled,Runnable progress)throws Exception {
        return command(args,seconds,cancelled,progress,null);
    }
    static String command(List<String> args,int seconds,java.util.concurrent.atomic.AtomicBoolean cancelled,
                          Runnable progress,Path stopRequest)throws Exception {
        var p=new ProcessBuilder(args).redirectErrorStream(true).start();var out=new ByteArrayOutputStream();
        var reader=Executors.newSingleThreadExecutor();var f=reader.submit(()->{try(var in=p.getInputStream()){byte[] b=new byte[4096];int count;while((count=in.read(b))!=-1){synchronized(out){if(out.size()+count>262144){p.destroyForcibly();throw new IOException("Ausgabelimit erreicht");}out.write(b,0,count);}}}return null;});
        try {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
            while(!p.waitFor(150,TimeUnit.MILLISECONDS)){
                if(cancelled.get())throw new CancellationException("Ausführung abgebrochen");
                if(System.nanoTime()>=deadline)throw new IOException("Container/Befehl fehlgeschlagen: Zeitlimit nach "+seconds+" Sekunden. Letzte Ausgabe:\n"+SandboxRecovery.excerpt(out.toString(StandardCharsets.UTF_8),10000));
                if(progress!=null)progress.run();
            }
            if(cancelled.get())throw new CancellationException("Ausführung abgebrochen");
            f.get(2,TimeUnit.SECONDS);
            String text=out.toString(StandardCharsets.UTF_8);
            if(p.exitValue()!=0)throw new IOException("Container/Befehl fehlgeschlagen: "+text);
            if(progress!=null)progress.run();
            return text;
        }catch(CancellationException|InterruptedException|IOException failure){
            if(stopRequest!=null&&p.isAlive()){
                try{
                    try{Files.createFile(stopRequest);}catch(FileAlreadyExistsException ignored){}
                    p.waitFor(30,TimeUnit.SECONDS);
                }catch(IOException cleanup){failure.addSuppressed(cleanup);}
                catch(InterruptedException cleanup){Thread.currentThread().interrupt();failure.addSuppressed(cleanup);}
            }
            throw failure;
        }
        finally{reader.shutdownNow();if(p.isAlive())p.destroyForcibly();}
    }
}
