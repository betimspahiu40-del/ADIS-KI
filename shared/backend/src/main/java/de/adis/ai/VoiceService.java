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
    public synchronized byte[] synthesize(String text)throws Exception {
        if(text.isBlank()||text.length()>2000)throw new IllegalArgumentException("Sprachabschnitt: 1 bis 2000 Zeichen");
        if(!ready())throw new IOException("Lokale Piper-Stimme ist noch nicht eingerichtet");
        if(worker==null||!worker.isAlive()){
            var c=Json.map(Json.read(Files.readString(data.resolve("voice-runtime.json"))));
            var process=new ProcessBuilder(Json.str(c,"python",""),Json.str(c,"worker",""),Json.str(c,"model",""),data.resolve("voice-cache").toString());
            process.environment().put("OMP_NUM_THREADS","2");process.environment().put("PYTHONIOENCODING","utf-8");process.redirectError(ProcessBuilder.Redirect.appendTo(data.resolve("voice-error.log").toFile()));worker=process.start();
            input=new BufferedWriter(new OutputStreamWriter(worker.getOutputStream(),StandardCharsets.UTF_8));output=new BufferedReader(new InputStreamReader(worker.getInputStream(),StandardCharsets.UTF_8));
        }
        input.write(Json.write(Json.obj("text",text)));input.newLine();input.flush();
        Future<String> response=reader.submit(()->output.readLine());
        try{
            String line=response.get(90,TimeUnit.SECONDS);if(line==null)throw new IOException("Piper-Prozess wurde beendet");var result=Json.map(Json.read(line));
            if(!Json.bool(result,"ok",false))throw new IOException(Json.str(result,"error","Sprachausgabe fehlgeschlagen"));
            Path path=Path.of(Json.str(result,"file","")).toAbsolutePath().normalize(),cache=data.resolve("voice-cache").toAbsolutePath().normalize();
            if(!path.getParent().equals(cache)||Files.isSymbolicLink(path)||Files.size(path)>10*1024*1024)throw new IOException("Ungültige Sprachausgabe");return Files.readAllBytes(path);
        }catch(Exception e){if(worker!=null)worker.destroyForcibly();worker=null;response.cancel(true);throw e;}
    }
    public synchronized void close(){if(worker!=null){worker.destroy();worker=null;}reader.shutdownNow();}
}
