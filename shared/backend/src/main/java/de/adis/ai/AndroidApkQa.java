package de.adis.ai;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Runs the fixed APK smoke test against the designated, offline ADIS AVD. */
final class AndroidApkQa {
    private static final Semaphore EMULATOR=new Semaphore(1,true);
    private AndroidApkQa(){}
    record Outcome(Map<String,Object> report,Path failureScreen){}

    static Map<String,Object> run(Path data,FileService files,String apk,AtomicBoolean cancelled,Consumer<Map<String,Object>> events){
        return run(data,files,apk,Map.of(),cancelled,events);
    }

    static Map<String,Object> run(Path data,FileService files,String apk,Map<String,Object> uiCheck,AtomicBoolean cancelled,Consumer<Map<String,Object>> events){
        return run(data,files,apk,uiCheck,cancelled,events,false);
    }

    static Map<String,Object> run(Path data,FileService files,String apk,Map<String,Object> uiCheck,AtomicBoolean cancelled,Consumer<Map<String,Object>> events,boolean preview){
        return runWithEvidence(data,files,apk,uiCheck,cancelled,events,preview).report();
    }

    static Outcome runWithEvidence(Path data,FileService files,String apk,Map<String,Object> uiCheck,AtomicBoolean cancelled,Consumer<Map<String,Object>> events,boolean preview){
        Path qa=data.resolve("android-emulator-qa"),configuration=qa.resolve("enabled");
        if(!Files.isRegularFile(configuration,LinkOption.NOFOLLOW_LINKS))return new Outcome(Json.obj("status","not-run"),null);
        Path script=data.getParent().resolve("scripts/windows/Test-GeneratedApk.ps1");
        Path report=qa.resolve("builds").resolve(Store.id());
        if(!Files.isRegularFile(script,LinkOption.NOFOLLOW_LINKS))return unavailable("ADB-Testskript fehlt.");
        boolean available=false;
        try{
            boolean container="container".equals(Files.readString(configuration).trim());
            events.accept(Json.obj("activity","APK wartet auf den Android-Testemulator …"));
            while(!(available=EMULATOR.tryAcquire(250,TimeUnit.MILLISECONDS))){
                if(cancelled.get())throw new CancellationException();
            }
            if(cancelled.get())throw new CancellationException();
            events.accept(Json.obj("activity","APK wird auf dem isolierten Android-Testemulator gestartet …"));
            Files.createDirectories(report);
            var args=new ArrayList<>(List.of("powershell.exe","-NoProfile","-NonInteractive","-ExecutionPolicy","Bypass","-File",script.toString(),
                    "-Apk",files.path(apk).toString(),"-ReportDirectory",report.toString(),"-StartEmulator"));
            if(container)args.add("-Container");
            else args.addAll(List.of("-Serial","emulator-5564"));
            if(!uiCheck.isEmpty()){
                Path input=report.resolve("ui-check.json");
                Files.writeString(input,Json.write(uiCheck),StandardOpenOption.CREATE_NEW);
                args.addAll(List.of("-UiCheckFile",input.toString()));
            }
            List<Object> steps=Json.list(uiCheck.get("steps"));
            if(steps.isEmpty()&&!uiCheck.isEmpty())steps=List.of(uiCheck);
            int requestedSteps=steps.size();
            var requestedActions=steps.stream().map(Json::map)
                    .map(step->Boolean.TRUE.equals(step.get("relaunch"))?"relaunch":step.containsKey("inputText")?"input":"tap").toList();
            if(preview)args.add("-Preview");
            PreviewFrames frames=preview?new PreviewFrames(report,requestedSteps,events):null;
            // Include cold boot plus the device checks. A successful slow click must not
            // consume the deadline for later actions or be reported as a boot error.
            Sandbox.command(args,timeoutSeconds(container,requestedSteps),cancelled,frames,report.resolve("cancel.requested"));
            var result=readReport(report.resolve("report.json"));
            if(!"passed".equals(result.get("installation"))||!"passed".equals(result.get("launch")))
                return unavailable("Testemulator lieferte keinen bestätigten Start.");
            if(container&&!"container".equals(result.get("environment")))
                return unavailable("Testbericht bestätigt den Android-Testcontainer nicht.");
            if(Json.integer(result,"uiStepsPassed",0)!=requestedSteps||
                    (requestedActions.stream().anyMatch(action->!"tap".equals(action))||result.containsKey("uiActions"))&&
                            !requestedActions.equals(Json.list(result.get("uiActions"))))
                return unavailable("Testbericht bestätigt den Bedienablauf nicht vollständig.");
            result.put("status","passed");
            attachScreen(report,files,result);
            return new Outcome(result,null);
        }catch(CancellationException error){throw error;}
        catch(InterruptedException error){Thread.currentThread().interrupt();throw new CancellationException();}
        catch(Exception error){
            var failure=readReport(report.resolve("failure.json"));
            if(failure.isEmpty()){
                if(Files.exists(report.resolve("cancel.requested")) || String.valueOf(error.getMessage()).contains("Zeitlimit"))
                    return unavailable("Das Zeitlimit des Android-Gerätetests ist abgelaufen. Die APK wurde nicht vollständig geprüft.");
                if(Files.exists(report.resolve("launch.xml")))
                    return unavailable("Die APK wurde gestartet, aber der Gerätetest wurde unterbrochen.");
                return unavailable("Android-Testemulator ist nicht startbereit.");
            }
            failure.put("status",Set.of("report","emulator").contains(Json.str(failure,"stage",""))?"unavailable":"failed");
            if(!Set.of("user-interface","app-crash").contains(Json.str(failure,"stage","")))return new Outcome(failure,null);
            attachScreen(report,files,failure);
            Path screen=report.resolve("screen.png");
            return new Outcome(failure,Files.isRegularFile(screen,LinkOption.NOFOLLOW_LINKS)?screen:null);
        }finally{if(available)EMULATOR.release();}
    }

    static int timeoutSeconds(boolean container,int steps){
        return (container?360:230) + Math.max(0,Math.min(steps,8))*(container?65:25);
    }

    private static Outcome unavailable(String error){
        return new Outcome(Json.obj("status","unavailable","error",error),null);
    }

    private static final class PreviewFrames implements Runnable {
        private static final int MAX_BYTES=160*1024;
        private final Path report;
        private final int totalSteps;
        private final Consumer<Map<String,Object>> events;
        private int next;

        PreviewFrames(Path report,int totalSteps,Consumer<Map<String,Object>> events){
            this.report=report;
            this.totalSteps=totalSteps;
            this.events=events;
        }

        @Override public void run(){
            for(int step=next;step<=totalSteps;step++){
                Path frame=report.resolve("preview-"+step+".jpg");
                if(!Files.isRegularFile(frame,LinkOption.NOFOLLOW_LINKS))continue;
                next=step+1;
                try(var input=Files.newInputStream(frame,LinkOption.NOFOLLOW_LINKS)){
                    byte[] image=input.readNBytes(MAX_BYTES+1);
                    if(image.length>=5&&image.length<=MAX_BYTES&&image[0]==(byte)0xff&&image[1]==(byte)0xd8&&image[2]==(byte)0xff)
                        events.accept(Json.obj("androidQaPreview",Json.obj("jpeg",Base64.getEncoder().encodeToString(image),"step",step,"totalSteps",totalSteps)));
                }catch(IOException ignored){}
                finally{try{Files.deleteIfExists(frame);}catch(IOException ignored){}}
            }
        }
    }

    private static void attachScreen(Path report,FileService files,Map<String,Object> result){
        Path screenshot=report.resolve("screen.png");
        try{
            if(!Files.isRegularFile(screenshot,LinkOption.NOFOLLOW_LINKS)||Files.size(screenshot)>=8*1024*1024)return;
            String name="android-qa-"+report.getFileName().toString().substring(0,8)+".png";
            try(var input=Files.newInputStream(screenshot)){result.put("screenshot",files.writeStream(name,input));}
        }catch(IOException|IllegalArgumentException ignored){} // Preserve the verdict if attachment storage is full.
    }

    private static Map<String,Object> readReport(Path path){
        try{
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>64*1024)return Json.obj();
            return Json.map(Json.read(Files.readString(path).replaceFirst("^\uFEFF","")));
        }catch(IOException|IllegalArgumentException error){return Json.obj();}
    }
}
