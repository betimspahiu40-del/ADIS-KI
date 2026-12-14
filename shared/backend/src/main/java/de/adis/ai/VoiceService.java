package de.adis.ai;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** One local Piper worker, private stdio, CPU only. No Android/Google TTS. */
public final class VoiceService implements AutoCloseable {
    private final Path data;private Process worker;private BufferedWriter input;private BufferedReader output;
    private final ExecutorService reader=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"piper-response");t.setDaemon(true);return t;});
    public VoiceService(Path data){this.data=data;if(ready()){var warm=new Thread(()->{try{synthesize("Tschüss! Bis bald.");}catch(Exception ignored){}},"piper-warmup");warm.setDaemon(true);warm.start();}}
    public boolean ready(){return Files.isRegularFile(data.resolve("voice-runtime.json"));}
    public synchronized Map<String,Object> preferences() throws IOException {
        Path path=data.resolve("voice-preferences.json");
        return Files.exists(path)?VoicePreferences.validate(Json.map(Json.read(Files.readString(path)))):VoicePreferences.defaults();
    }
    public synchronized Map<String,Object> savePreferences(Map<String,Object> value) throws IOException {
        var validated=VoicePreferences.validate(value);
        Path target=data.resolve("voice-preferences.json");
        Path temporary=Files.createTempFile(data,"voice-preferences-",".tmp");
        try {
            Files.writeString(temporary,Json.write(validated));
            Files.move(temporary,target,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temporary); }
        return validated;
    }
    public synchronized Map<String,Object> options() throws IOException {
        var available=new ArrayList<String>();
        boolean pitchAvailable=false;
        if(ready()){
            var runtime=Json.map(Json.read(Files.readString(data.resolve("voice-runtime.json"))));
            Path model=Path.of(Json.str(runtime,"model",""));
            if(voiceExists(model)) available.add("male");
            Path folder=model.toAbsolutePath().getParent();
            if(voiceExists(folder.resolve("de_DE-kerstin-medium.onnx")))available.add("female");
            if(voiceExists(folder.resolve("de_DE-thorsten_emotional-medium.onnx")))
                available.addAll(List.of("friendly","calm","angry"));
            String ffmpeg=Json.str(runtime,"ffmpeg","");
            pitchAvailable=!ffmpeg.isBlank()&&Files.isRegularFile(Path.of(ffmpeg));
        }
        return Json.obj("ready",available.contains("male"),"engine","Piper 1.8.0","voice","de_DE-thorsten-high",
            "local",true,"pitchAvailable",pitchAvailable,"available",available,"presets",VoicePreferences.OPTIONS,
            "preferences",preferences());
    }
    private boolean voiceExists(Path model){
        return Files.isRegularFile(model)&&Files.isRegularFile(model.resolveSibling(model.getFileName()+".json"));
    }
    public byte[] synthesize(String text)throws Exception {return synthesize(text,null);}
    public synchronized byte[] synthesize(String text,Map<String,Object> preview)throws Exception {
        if(text.isBlank()||text.length()>2000)throw new IllegalArgumentException("Sprachabschnitt: 1 bis 2000 Zeichen");
        if(!ready())throw new IOException("Lokale Piper-Stimme ist noch nicht eingerichtet");
        if(worker==null||!worker.isAlive()){
            var c=Json.map(Json.read(Files.readString(data.resolve("voice-runtime.json"))));
            var command=new ArrayList<>(List.of(Json.str(c,"python",""),Json.str(c,"worker",""),Json.str(c,"model",""),data.resolve("voice-cache").toString()));
            String ffmpeg=Json.str(c,"ffmpeg","");
            if(!ffmpeg.isBlank())command.add(ffmpeg);
            var process=new ProcessBuilder(command);
            process.environment().put("OMP_NUM_THREADS","2");process.environment().put("PYTHONIOENCODING","utf-8");process.redirectError(ProcessBuilder.Redirect.appendTo(data.resolve("voice-error.log").toFile()));worker=process.start();
            input=new BufferedWriter(new OutputStreamWriter(worker.getOutputStream(),StandardCharsets.UTF_8));output=new BufferedReader(new InputStreamReader(worker.getInputStream(),StandardCharsets.UTF_8));
        }
        var selected=preview==null?preferences():VoicePreferences.validate(preview);
        input.write(Json.write(Json.obj("text",text,"preferences",selected)));input.newLine();input.flush();
        Future<String> response=reader.submit(()->output.readLine());
        try{
            String line=response.get(90,TimeUnit.SECONDS);if(line==null)throw new IOException("Piper-Prozess wurde beendet");var result=Json.map(Json.read(line));
            if(!Json.bool(result,"ok",false))throw new IllegalArgumentException(Json.str(result,"error","Sprachausgabe fehlgeschlagen"));
            Path path=Path.of(Json.str(result,"file","")).toAbsolutePath().normalize(),cache=data.resolve("voice-cache").toAbsolutePath().normalize();
            if(!path.getParent().equals(cache)||Files.isSymbolicLink(path)||Files.size(path)>10*1024*1024)throw new IOException("Ungültige Sprachausgabe");return Files.readAllBytes(path);
        }catch(IllegalArgumentException e){throw e;}
        catch(Exception e){if(worker!=null)worker.destroyForcibly();worker=null;response.cancel(true);throw e;}
    }
    public synchronized void close(){if(worker!=null){worker.destroy();worker=null;}reader.shutdownNow();}
}
