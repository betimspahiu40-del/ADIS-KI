package de.adis.ai;

import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import javax.imageio.ImageIO;

/** Isolated contract/security tests using real fixture subprocesses, never AI inference or user models. */
public final class MediaGenerationTests {
    private static int checks;
    private static final String IMAGE="stable-diffusion-v1-5/stable-diffusion-v1-5",IMAGE_REV="451f4fe16113bff5a5d2269ed5ad43b0592e9a14";
    private static final String VIDEO="cerspense/zeroscope_v2_576w",VIDEO_REV="6963642a64dbefa93663d1ecebb4ceda2d9ecb28";
    private static final String AUDIO="cvssp/audioldm-s-full-v2",AUDIO_REV="feeb3d14203495a4b6ac0893cbdedb2159b4819c";
    private static void check(boolean yes,String label){if(!yes)throw new AssertionError(label);checks++;System.out.println("PASS MEDIA "+label);}
    @FunctionalInterface private interface Throwing {void run()throws Exception;}
    private static void rejects(Throwing work,String label)throws Exception{try{work.run();throw new AssertionError(label+" was accepted");}catch(IOException|IllegalArgumentException|CancellationException|TimeoutException expected){check(true,label);}}
    private static String java(){return Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")?"java.exe":"java").toString();}
    private static List<String> fixtureCommand(String mode,String... args){String classpath=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))).map(item->Path.of(item).toAbsolutePath().normalize().toString()).toList());var command=new ArrayList<>(List.of(java(),"-cp",classpath,MediaGenerationTests.class.getName(),"--fixture",mode));command.addAll(List.of(args));return command;}
    private static final class Fixture implements AutoCloseable {
        final Path root,data,cache,manifest;final FileService files;final Map<String,Object> config;
        final AtomicReference<String> mode=new AtomicReference<>("image");final List<List<String>> calls=new CopyOnWriteArrayList<>();final List<Map<String,String>> environments=new CopyOnWriteArrayList<>();final List<Process> processes=new CopyOnWriteArrayList<>();
        Fixture(Path parent)throws Exception{
            root=Files.createTempDirectory(parent.toAbsolutePath().normalize(),"media-contract-");data=root.resolve("data");cache=root.resolve("cache");manifest=root.resolve("manifest.json");Files.createDirectories(data);Files.createDirectories(cache);files=new FileService(root.resolve("workspace"));
            Path worker=root.resolve("fixture-worker.py"),ffmpeg=root.resolve("ffmpeg-fixture"),ffprobe=root.resolve("ffprobe-fixture");for(Path file:List.of(worker,ffmpeg,ffprobe))Files.writeString(file,"fixture only; never executed directly");
            config=Json.obj("python",java(),"worker",worker.toString(),"cacheDir",cache.toString(),"modelManifest",manifest.toString(),"ffmpeg",ffmpeg.toString(),"ffprobe",ffprobe.toString(),"plannerModel","","narrationEnabled",false,"audioEnabled",false,"maxJobSeconds",20);
            saveConfig();var models=Json.obj();for(String kind:List.of("image","video","audio")){Path snapshot=cache.resolve(kind);Files.createDirectory(snapshot);Path weights=snapshot.resolve("fixture-weights.bin");Files.writeString(weights,"not real model weights");String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(weights)));models.put(kind,Json.obj("ready",true,"state","ready","modelId",kind.equals("image")?IMAGE:kind.equals("video")?VIDEO:AUDIO,"revision",kind.equals("image")?IMAGE_REV:kind.equals("video")?VIDEO_REV:AUDIO_REV,"ownWeights",false,"snapshotPath",snapshot.toString(),"files",List.of(Json.obj("path","fixture-weights.bin","bytes",Files.size(weights),"sha256",hash,"expectedSha256",hash,"verified",true))));}
            Files.writeString(manifest,Json.write(Json.obj("schemaVersion",1,"cacheDir",cache.toString(),"models",models)));
        }
        void saveConfig()throws IOException{Files.writeString(data.resolve("generation-runtime.json"),Json.write(config));}
        MediaGeneration service(Ollama ollama)throws IOException{return new MediaGeneration(data,files,null,ollama,(command,directory,env)->{
            calls.add(List.copyOf(command));environments.add(Map.copyOf(env));List<String> actual;
            if(command.contains("--job")){actual=fixtureCommand(mode.get(),"--job",command.get(command.indexOf("--job")+1),"--output",command.get(command.indexOf("--output")+1));}
            else if(command.get(0).contains("ffprobe")){actual=fixtureCommand("probe",command.get(command.size()-1));}
            else{actual=fixtureCommand("mux",command.get(command.size()-1));}
            var process=new ProcessBuilder(actual).directory(directory.toFile()).redirectError(ProcessBuilder.Redirect.appendTo(directory.resolve("fixture-stderr.log").toFile())).start();processes.add(process);return process;
        });}
        MediaGeneration service()throws IOException{return service(null);}
        List<Map<String,Object>> states()throws IOException{var out=new ArrayList<Map<String,Object>>();Path jobs=data.resolve("generation-jobs");if(!Files.exists(jobs))return out;try(var all=Files.list(jobs)){for(Path p:all.toList()){Path state=p.resolve("state.json");if(Files.isRegularFile(state))try{out.add(Json.map(Json.read(Files.readString(state))));}catch(IllegalArgumentException malformed){/* Intentional damaged-record fixture. */}}}return out;}
        public void close(){for(Process process:processes)if(process.isAlive())process.destroyForcibly();}
    }
    private static Throwable failed(Future<?> future)throws Exception{try{future.get(12,TimeUnit.SECONDS);throw new AssertionError("Expected media failure");}catch(ExecutionException expected){return expected.getCause();}}
    private static void waitUntil(java.util.function.BooleanSupplier condition)throws Exception{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);while(!condition.getAsBoolean()){if(System.nanoTime()>end)throw new AssertionError("Timed out waiting for fixture");Thread.sleep(30);}}
    public static int run(Path parent)throws Exception {
        checks=0;Files.createDirectories(parent);
        check(MediaGeneration.parseCommand(" /BILD Ein Haus\nbei Nacht ").equals(new MediaGeneration.Command("image","Ein Haus\nbei Nacht")),"image command preserves a multiline description and accepts case");
        check(MediaGeneration.parseCommand("/video Wind").kind().equals("video"),"video command selects video generation");
        for(String text:List.of("Erkläre /Bild Test","echo /video Test","/Bildschirm Test","/videox Test","```text\n/Bild Test"))check(MediaGeneration.parseCommand(text)==null,"ordinary text is not executed as a media command");
        rejects(()->MediaGeneration.parseCommand("/Bild"),"empty image command has an actionable error");rejects(()->MediaGeneration.parseCommand("/VIDEO   "),"empty video command is rejected");rejects(()->MediaGeneration.parseCommand("/Bild "+"x".repeat(12001)),"oversized prompt is rejected");rejects(()->MediaGeneration.parseCommand("/Bild x\0y"),"null characters cannot reach process arguments");
        Path absent=Files.createTempDirectory(parent,"media-absent-");try(var service=new MediaGeneration(absent,new FileService(absent.resolve("workspace")),null,null)){check(!Json.bool(service.status(),"ready",true),"missing runtime is unavailable instead of simulated generation");rejects(()->service.generate(new MediaGeneration.Command("image","scene"),e->{},new AtomicBoolean()),"generation does not create files without configured tools");}
        statusChecks(parent);imageChecks(parent);validationChecks(parent);lifecycleChecks(parent);plannerChecks(parent);recoveryChecks(parent);
        System.out.println("MEDIA RESULT: "+checks+" fixture checks; no model inference or real-device playback claimed.");return checks;
    }
    private static void statusChecks(Path parent)throws Exception{
        try(var f=new Fixture(parent);var service=f.service()){
            var status=service.status();check(Json.bool(Json.map(status.get("image")),"available",false)&&Boolean.FALSE.equals(Json.map(status.get("image")).get("ownWeights")),"verified fixture manifest exposes exact base provenance without claiming own training");
            f.config.put("narrationEnabled",true);f.saveConfig();check(!Json.bool(Json.map(service.status().get("video")),"available",true),"video is unavailable when requested Piper voice is absent");f.config.put("narrationEnabled",false);f.saveConfig();
            String original=Files.readString(f.manifest);for(String mutation:List.of("revision","state","verified","expectedSha256","bytes","snapshotPath","missing")){
                var manifest=Json.map(Json.read(original));var image=Json.map(Json.map(manifest.get("models")).get("image"));var file=Json.map(Json.list(image.get("files")).get(0));
                switch(mutation){case "revision"->image.put("revision","unverified");case "state"->image.put("state","downloading");case "verified"->file.put("verified",false);case "expectedSha256"->file.put("expectedSha256","0".repeat(64));case "bytes"->file.put("bytes",999);case "snapshotPath"->image.put("snapshotPath",parent.toAbsolutePath().toString());case "missing"->file.put("path","missing.bin");}
                Files.writeString(f.manifest,Json.write(manifest));check(!Json.bool(Json.map(service.status().get("image")),"available",true),"manifest "+mutation+" mismatch never claims ready");
            }Files.writeString(f.manifest,original);service.close();check(!Json.bool(Json.map(service.status().get("image")),"available",true)&&!Json.bool(Json.map(service.status().get("audio")),"available",true),"closed media service advertises no available generation");
        }
    }
    private static void imageChecks(Path parent)throws Exception{
        try(var f=new Fixture(parent);var service=f.service()){
            var events=new ArrayList<Map<String,Object>>();String prompt="Ein Haus\nmit Bäumen und ; & keine Shell";var result=service.generate(new MediaGeneration.Command("image",prompt),events::add,new AtomicBoolean());
            var artifact=Json.map(Json.list(result.get("artifacts")).get(0));Path actual=f.files.path(Json.str(artifact,"name",""));MediaGeneration.validateImage(actual,512,512);
            check("completed".equals(result.get("status"))&&"images".equals(artifact.get("category"))&&"image/png".equals(artifact.get("mediaType")),"only a real decoded PNG is imported and attached after validation");
            check(Json.list(result.get("imageFiles")).equals(List.of(actual.getFileName().toString())),"small actual images remain usable by later vision turns");
            var provenance=Json.map(result.get("generation"));check(IMAGE.equals(provenance.get("baseModel"))&&Boolean.FALSE.equals(provenance.get("ownWeights"))&&Boolean.FALSE.equals(Json.map(provenance.get("planning")).get("translated")),"reply preserves honest base model and original-prompt fallback metadata");
            Path job=f.data.resolve("generation-jobs").resolve(Json.str(provenance,"id",""));var request=Json.map(Json.read(Files.readString(job.resolve("image-request.json"))));check(prompt.equals(request.get("prompt"))&&Json.integer(request,"width",0)==512&&Json.integer(request,"steps",0)==20,"worker receives original text as JSON with unchanged quality parameters");
            check(f.calls.size()==1&&f.calls.get(0).get(0).equals(java())&&f.calls.get(0).contains("--job")&&f.environments.get(0).get("HF_HUB_OFFLINE").equals("1"),"supervisor launches fixed program arguments in offline mode without a shell");
            check(events.stream().anyMatch(e->Json.integer(Json.map(e.get("generation")),"step",0)==1)&&events.stream().noneMatch(e->Json.map(e.get("generation")).containsKey("percent")),"progress comes from measured worker steps and no invented percent");
            check(f.states().size()==1&&"completed".equals(f.states().get(0).get("state")),"completed state is persisted only with the validated artifact");
        }
        for(String mode:List.of("outside","badpng","wrongsize","wrongmodel","ownweights","noresult","malformed","ramerror"))try(var f=new Fixture(parent);var service=f.service()){
            f.mode.set(mode);rejects(()->service.generate(new MediaGeneration.Command("image","fixture scene"),e->{},new AtomicBoolean()),"worker "+mode+" cannot produce a false success");
            check(f.files.list().isEmpty()&&f.states().stream().noneMatch(s->"completed".equals(s.get("state"))),"failed "+mode+" leaves no completed attachment");
            if(mode.equals("ramerror"))check(f.calls.size()==1,"insufficient physical RAM does not trigger silent quality reduction or endless retry");
        }
        try(var f=new Fixture(parent);var service=f.service()){
            f.mode.set("video-audio-error");f.config.put("audioEnabled",true);f.saveConfig();rejects(()->service.generate(new MediaGeneration.Command("video","fixture scene"),e->{},new AtomicBoolean()),"required generated ambience failure does not silently return a silent video");check(f.files.list().isEmpty(),"failed audio pipeline imports no misleading video artifact");
        }
    }
    private static void validationChecks(Path parent)throws Exception{
        Path job=Files.createTempDirectory(parent,"media-paths-");Path output=job.resolve("image-output");Files.createDirectory(output);Path actual=output.resolve("generated-image.png");Files.writeString(actual,"fixture");
        check(MediaGeneration.validatedOutput(job,Json.obj("file",actual.toString()),"image").equals(actual.toAbsolutePath()),"only expected direct job-owned output paths are accepted");
        Path outside=job.resolve("generated-image.png");Files.writeString(outside,"fixture");rejects(()->MediaGeneration.validatedOutput(job,Json.obj("file",outside.toString()),"image"),"result path outside the stage output directory is rejected");rejects(()->MediaGeneration.validateImage(actual,512,512),"a PNG extension alone is not a valid image");
        try{Path link=output.resolve("linked.png");Files.createSymbolicLink(link,outside);rejects(()->MediaGeneration.noLinks(link),"symbolic output link is rejected");}catch(UnsupportedOperationException|FileSystemException noPrivilege){System.out.println("SKIP MEDIA symlink creation unavailable on this host");}
        var good=Json.obj("streams",List.of(Json.obj("codec_type","video","codec_name","h264","width",576,"height",320,"nb_read_frames","16"),Json.obj("codec_type","audio","codec_name","aac")));
        MediaGeneration.validateVideoInfo(good,16,576,320,true);check(true,"ffprobe contract requires actual H264 dimensions, frames and AAC for voiced output");
        rejects(()->MediaGeneration.validateVideoInfo(good,8,576,320,true),"wrong actual video frame count is rejected");rejects(()->MediaGeneration.validateVideoInfo(good,16,512,320,true),"wrong actual video width is rejected");
        var silent=Json.obj("streams",List.of(Json.obj("codec_type","video","codec_name","h264","width",576,"height",320,"nb_read_frames","16")));rejects(()->MediaGeneration.validateVideoInfo(silent,16,576,320,true),"missing AAC stream cannot be called video with audio");
        check(MediaGeneration.line(new BufferedReader(new StringReader("one\r\ntwo")),10).equals("one"),"JSON-line reader preserves protocol boundaries");rejects(()->MediaGeneration.line(new BufferedReader(new StringReader("x".repeat(100))),16),"oversized worker protocol line is bounded");
    }
    private static void lifecycleChecks(Path parent)throws Exception{
        ExecutorService executor=Executors.newCachedThreadPool();Process unrelated=new ProcessBuilder(fixtureCommand("hold-child")).start();
        try{
            try(var f=new Fixture(parent);var service=f.service()){
                f.mode.set("hold");AtomicBoolean cancel=new AtomicBoolean();CountDownLatch running=new CountDownLatch(1);var events=new CopyOnWriteArrayList<Map<String,Object>>();
                Future<?> first=executor.submit(()->{try{return service.generate(new MediaGeneration.Command("image","first"),event->{events.add(event);if("holding".equals(Json.map(event.get("generation")).get("stage")))running.countDown();},cancel);}catch(Exception e){throw new CompletionException(e);}});
                check(running.await(8,TimeUnit.SECONDS),"fixture owned process is observed running");Path job=f.data.resolve("generation-jobs").resolve(Json.str(Json.map(events.get(0).get("generation")),"id",""));waitUntil(()->Files.isRegularFile(job.resolve("child.pid")));long child=Long.parseLong(Files.readString(job.resolve("child.pid")));
                AtomicBoolean queuedCancel=new AtomicBoolean();CountDownLatch queued=new CountDownLatch(1);Future<?> second=executor.submit(()->{try{return service.generate(new MediaGeneration.Command("image","second"),event->{if("queued".equals(Json.map(event.get("generation")).get("state")))queued.countDown();},queuedCancel);}catch(Exception e){throw new CompletionException(e);}});
                check(queued.await(4,TimeUnit.SECONDS),"second media job queues instead of loading overlapping models");queuedCancel.set(true);check(cause(failed(second)) instanceof CancellationException&&f.calls.size()==1,"queued cancellation never starts another process");
                cancel.set(true);check(cause(failed(first)) instanceof CancellationException,"running media cancellation is returned as cancellation");waitUntil(()->ProcessHandle.of(child).map(p->!p.isAlive()).orElse(true));
                check(f.processes.stream().noneMatch(Process::isAlive)&&unrelated.isAlive(),"cancellation stops owned descendants and preserves unrelated processes");
                check(f.states().stream().allMatch(s->"cancelled".equals(s.get("state")))&&f.files.list().isEmpty(),"cancelled media records never retain completed attachments");
                f.mode.set("image");check("completed".equals(service.generate(new MediaGeneration.Command("image","after cancel"),e->{},new AtomicBoolean()).get("status")),"serialized slot is released after cancellation");
            }
            for(String mode:List.of("hold","eofhold"))try(var f=new Fixture(parent);var service=f.service()){
                f.mode.set(mode);f.config.put("maxJobSeconds",1);f.saveConfig();Future<?> task=executor.submit(()->{try{return service.generate(new MediaGeneration.Command("image","timeout"),e->{},new AtomicBoolean());}catch(Exception e){throw new CompletionException(e);}});check(cause(failed(task)) instanceof TimeoutException,"configured timeout stops "+mode+" without a false result");waitUntil(()->f.processes.stream().noneMatch(Process::isAlive));check(f.files.list().isEmpty(),"timed-out "+mode+" imports no files");
            }
            try(var f=new Fixture(parent);var service=f.service()){
                f.mode.set("hold");AtomicBoolean cancel=new AtomicBoolean();CountDownLatch running=new CountDownLatch(1);Future<?> task=executor.submit(()->{try{return service.generate(new MediaGeneration.Command("image","close"),e->{if("holding".equals(Json.map(e.get("generation")).get("stage")))running.countDown();},cancel);}catch(Exception e){throw new CompletionException(e);}});check(running.await(8,TimeUnit.SECONDS),"shutdown fixture starts");service.close();check(cause(failed(task)) instanceof CancellationException&&cancel.get(),"service shutdown cancels its own active media task");check(f.processes.stream().noneMatch(Process::isAlive)&&unrelated.isAlive(),"shutdown preserves external processes");rejects(()->service.generate(new MediaGeneration.Command("image","closed"),e->{},new AtomicBoolean()),"closed service cannot launch another worker");
            }
        }finally{executor.shutdownNow();unrelated.destroyForcibly();unrelated.waitFor(3,TimeUnit.SECONDS);}
    }
    private static Throwable cause(Throwable error){while(error instanceof CompletionException&&error.getCause()!=null)error=error.getCause();return error;}
    private static void plannerChecks(Path parent)throws Exception{
        for(boolean valid:List.of(true,false)){
            HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),4);var seen=new AtomicReference<Map<String,Object>>();
            server.createContext("/api/generate",x->{try{seen.set(Json.map(Json.read(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8))));String text=valid?Json.write(Json.obj("visualEnglish","A quiet house","soundEnglish","Gentle wind","narrationGerman","Ein ruhiges Haus im Wind.")):"not a JSON translation";byte[] bytes=(Json.write(Json.obj("response",text,"done",true))+"\n").getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);}finally{x.close();}});server.start();
            try(var f=new Fixture(parent)){f.config.put("plannerModel","fixture-planner");f.saveConfig();try(var service=f.service(new Ollama("http://127.0.0.1:"+server.getAddress().getPort()))){var reply=service.generate(new MediaGeneration.Command("image","Ein ruhiges Haus"),e->{},new AtomicBoolean());var generation=Json.map(reply.get("generation"));Path job=f.data.resolve("generation-jobs").resolve(Json.str(generation,"id",""));var request=Json.map(Json.read(Files.readString(job.resolve("image-request.json"))));
                    check(Json.bool(Json.map(generation.get("planning")),"translated",false)==valid&&Objects.equals(request.get("prompt"),valid?"A quiet house":"Ein ruhiges Haus"),valid?"typed local planner output becomes worker text":"invalid planner response falls back to exact original prompt");check(seen.get().get("format") instanceof Map<?,?>&&Json.integer(Json.map(seen.get().get("options")),"num_gpu",-1)==0,"planner uses a schema and avoids retaining competing GPU weights");}}
            finally{server.stop(0);}
        }
    }
    private static void recoveryChecks(Path parent)throws Exception{
        try(var f=new Fixture(parent)){
            Path jobs=f.data.resolve("generation-jobs");Files.createDirectories(jobs);for(String state:List.of("running","queued","cancelling","completed")){Path job=jobs.resolve(state);Files.createDirectory(job);Files.writeString(job.resolve("state.json"),Json.write(Json.obj("id",state,"state",state)));}Path broken=jobs.resolve("broken");Files.createDirectory(broken);Files.writeString(broken.resolve("state.json"),"truncated {");
            try(var service=f.service()){for(var state:f.states())check(Json.str(state,"id","").equals("completed")?"completed".equals(state.get("state")):"interrupted".equals(state.get("state")),"restart recovery leaves no queued or running zombie job");check(Json.list(service.status().get("recoveryWarnings")).size()==1,"damaged optional job metadata reports a recovery warning without blocking the backend");}
        }
    }
    private static void fixture(String[] args)throws Exception{
        String mode=args[1];if(mode.equals("hold-child")){Thread.sleep(Duration.ofSeconds(60).toMillis());return;}
        if(mode.equals("probe")){String path=args[2];System.out.println(Json.write(Json.obj("streams",path.endsWith("video-with-audio.mp4")?List.of(Json.obj("codec_type","video","codec_name","h264","width",576,"height",320,"nb_read_frames","16"),Json.obj("codec_type","audio","codec_name","aac")):List.of(Json.obj("codec_type","video","codec_name","h264","width",576,"height",320,"nb_read_frames","16")))));return;}
        if(mode.equals("mux")){Files.write(Path.of(args[2]),new byte[]{0,0,0,24,102,116,121,112,105,115,111,109});return;}
        var arguments=List.of(args);Path request=Path.of(arguments.get(arguments.indexOf("--job")+1)),output=Path.of(arguments.get(arguments.indexOf("--output")+1));var job=Json.map(Json.read(Files.readString(request)));String kind=Json.str(job,"kind","");
        if(mode.equals("hold")){Process child=new ProcessBuilder(fixtureCommand("hold-child")).start();Files.writeString(request.getParent().resolve("child.pid"),Long.toString(child.pid()));System.out.println(Json.write(Json.obj("type","progress","stage","holding","device","cpu","completed",1,"total",20)));System.out.flush();Thread.sleep(60000);return;}
        if(mode.equals("eofhold")){System.out.close();Thread.sleep(60000);return;}
        if(mode.equals("noresult"))return;if(mode.equals("malformed")){System.out.println("{malformed");return;}
        if(mode.equals("ramerror")||mode.equals("video-audio-error")&&kind.equals("audio")){System.out.println(Json.write(Json.obj("type","error","code","insufficient_cpu_ram","message","Fixture: insufficient physical RAM; quality unchanged")));return;}
        String extension=kind.equals("image")?"png":kind.equals("video")?"mp4":"wav";Path file=mode.equals("outside")?request.getParent().resolve("generated-"+kind+"."+extension):output.resolve("generated-"+kind+"."+extension);
        if(kind.equals("image")&&!mode.equals("badpng")){int size=mode.equals("wrongsize")?256:512;var image=new BufferedImage(size,size,BufferedImage.TYPE_INT_RGB);ImageIO.write(image,"PNG",file.toFile());image.flush();}else Files.write(file,new byte[]{0,0,0,24,102,116,121,112,105,115,111,109});
        System.out.println(Json.write(Json.obj("type","progress","stage","inference","device","cpu","completed",1,"total",20)));
        System.out.println(Json.write(Json.obj("type","result","kind",kind,"file",file.toString(),"modelId",mode.equals("wrongmodel")?"not-the-approved-model":kind.equals("image")?IMAGE:kind.equals("video")?VIDEO:AUDIO,"revision",kind.equals("image")?IMAGE_REV:kind.equals("video")?VIDEO_REV:AUDIO_REV,"license",kind.equals("image")?"creativeml-openrail-m":kind.equals("video")?"cc-by-nc-4.0":"cc-by-nc-sa-4.0","ownWeights",mode.equals("ownweights"),"actualDevice","cpu","fallback",false,"seed",job.get("seed"))));
    }
    public static void main(String[] args)throws Exception{if(args.length>0&&args[0].equals("--fixture")){fixture(args);return;}run(args.length>0?Path.of(args[0]):Files.createTempDirectory("adis-media-contract-tests-"));}
}
