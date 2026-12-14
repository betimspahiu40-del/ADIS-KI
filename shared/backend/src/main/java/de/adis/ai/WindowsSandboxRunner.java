package de.adis.ai;
import java.nio.file.*;import java.nio.charset.StandardCharsets;import java.io.*;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.AtomicBoolean;

/** Separate Microsoft Windows Sandbox; only tools and one job directory are shared. */
final class WindowsSandboxRunner {
    static final int MEMORY_MIB=8704;
    private static Path executable(){return Path.of(System.getenv().getOrDefault("SystemRoot","C:\\Windows"),"System32","WindowsSandbox.exe");}
    static boolean available(Path tools){return System.getProperty("os.name").startsWith("Windows")&&Files.isRegularFile(executable())&&Files.isRegularFile(tools.resolve("Run-SandboxJob.ps1"))&&Files.isRegularFile(tools.resolve("python/python.exe"));}
    private static Set<Long> clients(){var found=new HashSet<Long>();ProcessHandle.allProcesses().forEach(p->{String name=p.info().command().map(Path::of).map(Path::getFileName).map(Path::toString).orElse("");if(name.equalsIgnoreCase("WindowsSandbox.exe")||name.equalsIgnoreCase("WindowsSandboxClient.exe")||name.equalsIgnoreCase("WindowsSandboxRemoteSession.exe"))found.add(p.pid());});return found;}
    static boolean clientForProfile(String name,String[] arguments,Path profile){
        return Set.of("windowssandbox.exe","windowssandboxclient.exe","windowssandboxremotesession.exe").contains(name.toLowerCase(Locale.ROOT))&&Arrays.stream(arguments).anyMatch(argument->argument.equalsIgnoreCase(profile.toAbsolutePath().toString()));
    }
    private static void collectClients(Path profile,Map<Long,java.time.Instant> owned){
        ProcessHandle.allProcesses().forEach(p->{var info=p.info();String name=info.command().map(Path::of).map(Path::getFileName).map(Path::toString).orElse("");if(clientForProfile(name,info.arguments().orElse(new String[0]),profile))info.startInstant().ifPresent(at->owned.putIfAbsent(p.pid(),at));});
    }
    private static void collectCimClients(Path profile,Map<Long,java.time.Instant> owned){
        // Windows JDK ProcessHandle supplies no arguments/commandLine. Query
        // only Sandbox clients that contain this exact quoted profile argument.
        // No host control script is ever loaded from the guest-writable job.
        String path=Base64.getEncoder().encodeToString(profile.toAbsolutePath().toString().getBytes(StandardCharsets.UTF_8));
        String script="$ProgressPreference='SilentlyContinue';$ErrorActionPreference='Stop';$profile=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('"+path+"'));$quoted='\"'+$profile+'\"';$plain='(?i)(?:^|\\s)'+[regex]::Escape($profile)+'(?:\\s|$)';$hits=@(Get-CimInstance Win32_Process -Filter \"Name='WindowsSandbox.exe' OR Name='WindowsSandboxClient.exe' OR Name='WindowsSandboxRemoteSession.exe'\"|Where-Object {$_.CommandLine -and ($_.CommandLine.Contains($quoted) -or [regex]::IsMatch($_.CommandLine,$plain))}|ForEach-Object {@{pid=$_.ProcessId;created=([DateTimeOffset]$_.CreationDate).ToUniversalTime().ToString('o')}});ConvertTo-Json -InputObject $hits -Compress";
        String encoded=Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        try{var query=new ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-OutputFormat","Text","-EncodedCommand",encoded).redirectErrorStream(true).start();if(!query.waitFor(8,TimeUnit.SECONDS)){query.destroyForcibly();return;}String output=new String(query.getInputStream().readNBytes(64000),StandardCharsets.UTF_8).strip();if(query.exitValue()!=0){System.err.println("Windows Sandbox process inventory failed: "+output.substring(0,Math.min(500,output.length())));return;}
            for(Object value:Json.list(Json.read(output))){var record=Json.map(value);long pid=((Number)record.get("pid")).longValue();java.time.Instant observed=java.time.Instant.parse(Json.str(record,"created",""));ProcessHandle.of(pid).ifPresent(p->p.info().startInstant().ifPresent(start->{if(Math.abs(java.time.Duration.between(observed,start).toMillis())<=1)owned.putIfAbsent(pid,start);}));}
        }catch(Exception error){System.err.println("Windows Sandbox process metadata unavailable: "+error.getClass().getSimpleName()+": "+Objects.toString(error.getMessage(),""));/* Missing process metadata never permits broad cleanup. */}
    }
    private static String xml(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
    private static String folder(Path host,String guest,boolean readOnly){return "<MappedFolder><HostFolder>"+xml(host.toAbsolutePath().toString())+"</HostFolder><SandboxFolder>"+xml(guest)+"</SandboxFolder><ReadOnly>"+readOnly+"</ReadOnly></MappedFolder>";}
    static String run(Path directory,Path tools,String language,AtomicBoolean cancelled)throws Exception {
        if(!available(tools))throw new IOException("Windows-Sandbox-Werkzeuge fehlen; Docker-Container bleibt separat verfügbar");
        Set<Long> existing=clients();if(!existing.isEmpty())throw new IOException("Eine Windows Sandbox ist bereits geöffnet. Vorhandene Sitzung bleibt erhalten.");
        Path dotnet=Path.of(System.getenv().getOrDefault("ProgramFiles","C:\\Program Files"),"dotnet");if(!Files.isRegularFile(dotnet.resolve("dotnet.exe")))throw new IOException(".NET SDK für Windows Sandbox fehlt");
        String config="<Configuration><MemoryInMB>"+MEMORY_MIB+"</MemoryInMB><VGpu>Disable</VGpu><Networking>Disable</Networking><AudioInput>Disable</AudioInput><VideoInput>Disable</VideoInput><PrinterRedirection>Disable</PrinterRedirection><ClipboardRedirection>Disable</ClipboardRedirection><MappedFolders>"+folder(tools,"C:\\tools",true)+folder(dotnet,"C:\\dotnet",true)+folder(directory,"C:\\job",false)+"</MappedFolders><LogonCommand><Command>powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File C:\\tools\\Run-SandboxJob.ps1</Command></LogonCommand></Configuration>";
        Path profile=directory.resolve("job.wsb"),result=directory.resolve(".adis-result.json"),stop=directory.resolve(".adis-cancel");
        Files.writeString(profile,config,StandardCharsets.UTF_8);Files.writeString(directory.resolve(".adis-job.json"),Json.write(Json.obj("language",language)),StandardCharsets.UTF_8);
        Path launcher=directory.resolve("launch-sandbox.ps1");Files.writeString(launcher,"param([string]$Exe,[string]$Profile)\r\n$ErrorActionPreference='Stop'\r\n$p=Start-Process -FilePath $Exe -ArgumentList @('\"'+$Profile+'\"') -WindowStyle Hidden -PassThru\r\n$p.WaitForExit()\r\nexit $p.ExitCode\r\n",StandardCharsets.UTF_8);
        var process=new ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",launcher.toString(),executable().toString(),profile.toString()).redirectOutput(directory.resolve("launch.log").toFile()).redirectErrorStream(true).start();
        var owned=new HashMap<Long,java.time.Instant>();
        try{
            long bootDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180),deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(960),nextInventory=0;
            while(!Files.exists(result)){
                process.descendants().forEach(p->p.info().startInstant().ifPresent(at->owned.putIfAbsent(p.pid(),at)));
                collectClients(profile,owned);
                if(System.nanoTime()>=nextInventory){collectCimClients(profile,owned);nextInventory=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);}
                if(cancelled.get())throw new CancellationException("Windows-Sandbox abgebrochen");
                if(System.nanoTime()>deadline)throw new IOException("Windows-Sandbox-Timeout einschließlich Start");
                if(System.nanoTime()>bootDeadline&&!Files.exists(directory.resolve(".adis-started")))throw new IOException("Windows Sandbox hat den isolierten Runner nicht gestartet. Windows-Funktion, Benutzeranmeldung und Freigaben prüfen.");
                if(!process.isAlive()&&process.exitValue()!=0)throw new IOException("Windows Sandbox konnte nicht gestartet werden. Windows-Funktion/Neustart prüfen.");
                Thread.sleep(200);
            }
            if(Files.size(result)>1_100_000)throw new IOException("Ungültige Windows-Sandbox-Ausgabe");var response=Json.map(Json.read(Files.readString(result).replaceFirst("^\\uFEFF","")));
            String output=Json.str(response,"output","");if(output.length()>262144)throw new IOException("Ausgabelimit erreicht");
            if(Json.integer(response,"exitCode",-1)!=0)throw new IOException("Windows-Sandbox-Skript fehlgeschlagen: "+output);return output;
        }finally{
            Files.writeString(stop,"stop");
            process.descendants().forEach(p->p.info().startInstant().ifPresent(at->owned.putIfAbsent(p.pid(),at)));
            collectClients(profile,owned);
            collectCimClients(profile,owned);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);while(System.nanoTime()<deadline&&owned.keySet().stream().anyMatch(id->ProcessHandle.of(id).map(ProcessHandle::isAlive).orElse(false)))Thread.sleep(200);
            // Never stop another user's Sandbox or an unrelated process started concurrently.
            for(var entry:owned.entrySet())ProcessHandle.of(entry.getKey()).ifPresent(p->{if(p.info().startInstant().map(entry.getValue()::equals).orElse(false)){p.destroy();if(p.isAlive())p.destroyForcibly();}});
            if(process.isAlive())process.destroyForcibly();
        }
    }
}
