package de.adis.ai;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** The model can prepare scripts. Only the authenticated user can execute a one-time approval. */
public final class Sandbox {
    private record Approval(Map<String,Object> details,Map<String,Path> inputs){}
    private final Path root;private final boolean enabled;private final FileService files;
    private final Map<String,Approval> approvals=new ConcurrentHashMap<>();
    public Sandbox(Path root,boolean enabled)throws IOException{this(root,enabled,null);}
    public Sandbox(Path root,boolean enabled,FileService files)throws IOException{
        this.root=root.toAbsolutePath().normalize();this.enabled=enabled;this.files=files;Files.createDirectories(this.root);
    }
    public boolean isEnabled(){return enabled;}
    public boolean windowsSandboxReady(){return WindowsSandboxRunner.available(root.getParent().resolve("windows-sandbox-image/tools"));}
    public static Map<String,Object> toolDefinition(){return Json.obj("type","function","function",Json.obj(
        "name","sandbox_prepare","description","Bereitet ein Windows-Skript vor, noch keine Ausführung: Nutzer prüft und bestätigt. language: powershell, cmd oder python. Kein Netzwerk; 15 Minuten, 2 GiB RAM, 2 CPUs. Dateien dürfen bis 920 MiB groß sein. Python/Pip/PyInstaller, .NET SDK, JDK17, Gradle8.11.1, Android SDK35 und Apktool sind im Builder installiert. Hilfe: C:\\tools\\BUILD-HELP.md. APK: C:\\tools\\Build-Apk.ps1; EXE: C:\\tools\\Build-Exe.ps1. Große Builds können das RAM- oder Zeitlimit erreichen. Eingaben C:\\job\\input, persistenter Projektstand nur per ZIP ausgeben; herunterladbare Ausgaben ausschließlich C:\\job\\output, maximal 920 MiB je Datei.",
        "parameters",Json.obj("type","object","properties",Json.obj("script",Json.obj("type","string"),"runner",Json.obj("type","string","enum",List.of("container","windows_sandbox"),"description","container: Docker/Hyper-V; windows_sandbox: separate Microsoft Windows Sandbox, nur wenn eingerichtet"),"language",Json.obj("type","string","enum",List.of("powershell","cmd","python")),"inputFiles",Json.obj("type","array","items",Json.obj("type","string"),"maxItems",8)),"required",List.of("script","inputFiles"),"additionalProperties",false)));}
    public Map<String,Object> prepare(String script){return prepare(script,List.of());}
    public Map<String,Object> prepare(String script,List<Object> names){return prepare(script,names,"powershell");}
    public Map<String,Object> prepare(String script,List<Object> names,String language){return prepare(script,names,language,"container");}
    public synchronized Map<String,Object> prepare(String script,List<Object> names,String language,String runner){
        if(!List.of("container","windows_sandbox").contains(runner))throw new IllegalArgumentException("Unbekannte Sandbox-Laufzeit");
        if(runner.equals("windows_sandbox")&&!windowsSandboxReady())throw new IllegalArgumentException("Separate Windows Sandbox ist noch nicht eingerichtet");
        if(!List.of("powershell","cmd","python").contains(language))throw new IllegalArgumentException("Skriptsprache muss powershell, cmd oder python sein");
        if(!enabled)throw new IllegalArgumentException("Windows-Sandbox ist deaktiviert. Erst auf Windows prüfen und aktivieren.");
        if(script.isBlank()||script.length()>50000)throw new IllegalArgumentException("Skript muss 1 bis 50.000 Zeichen enthalten");
        ScriptPreflight.check(root.getParent(),script,language);
        approvals.entrySet().removeIf(e->{if(Instant.parse(e.getValue().details.get("expires").toString()).isBefore(Instant.now())){discard(e.getValue());return true;}return false;});
        if(approvals.size()>=8)throw new IllegalArgumentException("Zu viele ausstehende Freigaben");
        if(names.size()>8)throw new IllegalArgumentException("Maximal acht Eingabedateien");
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
        var details=Json.obj("id",id,"script",script,"language",language,"runner",runner,"expires",Instant.now().plusSeconds(300).toString(),"image",runner.equals("container")?"adis-sandbox:ltsc2022":"Microsoft Windows Sandbox","network","none","isolation","hyperv","memory","2g","workspaceLimitBytes",FileService.WORKSPACE_LIMIT,"fileLimitBytes",FileService.LIMIT,"inputFiles",new ArrayList<>(inputs.keySet()),"status","pending");
        approvals.put(id,new Approval(details,inputs));return Json.map(Json.read(Json.write(details)));
    }
    public Map<String,Object> execute(String approvalId)throws Exception{return execute(approvalId,new java.util.concurrent.atomic.AtomicBoolean());}
    public synchronized Map<String,Object> execute(String approvalId,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        var approval=approvals.remove(approvalId);
        if(approval==null)throw new SecurityException("Freigabe fehlt oder ist abgelaufen");
        Path execution=null;boolean exported=false;try{
        if(Instant.parse(approval.details.get("expires").toString()).isBefore(Instant.now()))throw new SecurityException("Freigabe fehlt oder ist abgelaufen");
        if(!System.getProperty("os.name").startsWith("Windows"))throw new IOException("Echte Windows-Container benötigen einen Windows-Host");
        String runner=Json.str(approval.details,"runner","container");if(runner.equals("container")){String engine=command(List.of("docker","info","--format","{{.OSType}}"),10).strip();if(!engine.equals("windows"))throw new IOException("Docker verwendet nicht die Windows-Engine");}
        String id=Store.id(),name="adis-"+id;Path dir=root.resolve(id);Files.createDirectories(dir);execution=dir;
        Path input=Files.createDirectory(dir.resolve("input"));Files.createDirectory(dir.resolve("output"));
        for(var entry:approval.inputs.entrySet())Files.copy(entry.getValue(),input.resolve(entry.getKey()));
        String language=Json.str(approval.details,"language","powershell"),extension=switch(language){case "python"->"py";case "cmd"->"cmd";default->"ps1";};
        String prefix=language.equals("powershell")?"\uFEFF$OutputEncoding = [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)\r\n":language.equals("cmd")?"@echo off\r\nchcp 65001 >nul\r\n":"";
        Files.writeString(dir.resolve("main."+extension),prefix+approval.details.get("script"),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        var args=new ArrayList<>(List.of("docker","run","--name",name,"--rm","--isolation=hyperv","--network=none","--memory=2g","--cpu-count=2","--user","ContainerUser","--env","PYTHONUTF8=1",
            "--mount","type=bind,source="+dir+",target=C:\\job","adis-sandbox:ltsc2022"));
        args.addAll(switch(language){case "python"->List.of("python.exe","-u","C:\\job\\main.py");case "cmd"->List.of("cmd.exe","/D","/C","C:\\job\\main.cmd");default->List.of("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File","C:\\job\\main.ps1");});
        String output;
        try{output=runner.equals("windows_sandbox")?WindowsSandboxRunner.run(dir,root.getParent().resolve("windows-sandbox-image/tools"),language,cancelled):command(args,900,cancelled);}
        finally{if(runner.equals("container")){boolean interrupted=Thread.interrupted();try{command(List.of("docker","rm","-f",name),10);}catch(Exception ignored){}finally{if(interrupted)Thread.currentThread().interrupt();}}}
        var artifacts=exportOutputs(dir,id);
        exported=true;
        return Json.obj("output",output,"directory",id,"status","completed","files",artifacts);
        }finally{discard(approval);if(exported&&execution!=null)try{clearJob(execution);}catch(IOException error){System.err.println("Sandbox temp cleanup: "+error.getClass().getSimpleName());}}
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
        if(files==null)return List.of();Path output=dir.resolve("output");
        if(Files.isSymbolicLink(output)||!output.toRealPath().startsWith(dir.toRealPath()))throw new IOException("Ungültiger Ausgabeordner");
        var exports=new LinkedHashMap<String,Path>();long total=0;
        try(var stream=Files.list(output)){
            for(Path item:stream.limit(11).toList()){
                if(Files.isSymbolicLink(item)||!Files.isRegularFile(item,LinkOption.NOFOLLOW_LINKS)||!item.toRealPath().getParent().equals(output.toRealPath()))throw new IOException("Nur reguläre Dateien direkt im Ausgabeordner exportieren");
                String original=item.getFileName().toString();files.path(original);
                long size=Files.size(item);if(size>FileService.LIMIT||total+size>2L*1024*1024*1024||exports.size()>=10)throw new IOException("Ausgabe: maximal zehn Dateien, 920 MiB je Datei, 2 GiB insgesamt");
                total+=size;
                String prefix="sandbox-"+id.substring(0,8)+"-";
                String safe=original.length()+prefix.length()<=120?original:original.substring(original.length()-(120-prefix.length()));
                exports.put(prefix+safe,item);
            }
        }
        synchronized(files){
            var created=new ArrayList<Object>();
            try{for(var entry:exports.entrySet())try(var input=Files.newInputStream(entry.getValue())){created.add(files.writeStream(entry.getKey(),input));}return created;}
            catch(IOException|RuntimeException e){for(Object artifact:created)try{files.delete(Json.str(Json.map(artifact),"name",""));}catch(IOException ignored){}throw e;}
        }
    }
    private static String command(List<String> args,int seconds)throws Exception {
        return command(args,seconds,new java.util.concurrent.atomic.AtomicBoolean());
    }
    private static String command(List<String> args,int seconds,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception {
        var p=new ProcessBuilder(args).redirectErrorStream(true).start();var out=new ByteArrayOutputStream();
        var reader=Executors.newSingleThreadExecutor();var f=reader.submit(()->{try(var in=p.getInputStream()){byte[] b=new byte[4096];int count;while((count=in.read(b))!=-1){synchronized(out){if(out.size()+count>262144){p.destroyForcibly();throw new IOException("Ausgabelimit erreicht");}out.write(b,0,count);}}}return null;});
        try{long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);while(!p.waitFor(150,TimeUnit.MILLISECONDS)){if(cancelled.get()){p.destroyForcibly();throw new CancellationException("Ausführung abgebrochen");}if(System.nanoTime()>=deadline){p.destroyForcibly();throw new IOException("Container-Timeout");}}if(cancelled.get())throw new CancellationException("Ausführung abgebrochen");f.get(2,TimeUnit.SECONDS);String text=out.toString(StandardCharsets.UTF_8);if(p.exitValue()!=0)throw new IOException("Container/Befehl fehlgeschlagen: "+text);return text;}
        finally{reader.shutdownNow();if(p.isAlive())p.destroyForcibly();}
    }
}
