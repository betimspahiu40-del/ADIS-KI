package de.adis.ai;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** Single-process transactional snapshot store, schema v1. */
public final class Store implements AutoCloseable {
    private final Path file; private final java.nio.channels.FileChannel lockChannel;
    private final java.nio.channels.FileLock lock; private Map<String,Object> root;
    public Store(Path dir) throws IOException {
        Files.createDirectories(dir); file=dir.resolve("database.json");
        lockChannel=java.nio.channels.FileChannel.open(dir.resolve("database.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
        lock=lockChannel.tryLock();if(lock==null)throw new IOException("Ein Backend verwendet dieses Datenverzeichnis bereits");
        if(Files.exists(file))root=Json.map(Json.read(Files.readString(file))); else {
            root=Json.obj("schemaVersion",1,"chats",new ArrayList<>(),"jobs",new ArrayList<>(),"memory",new ArrayList<>(),
                "schedules",new ArrayList<>(),"settings",Json.obj(),"audit",new ArrayList<>());
            save(root);
        }
        if(Json.integer(root,"schemaVersion",0)!=1)throw new IOException("Unbekanntes Datenbankschema – Abbruch ohne Datenänderung");
        // Interrupted tasks must never be displayed as still running after a restart.
        for(Object j:Json.list(root.get("jobs"))) {var m=Json.map(j);if(List.of("running","queued","cancelling").contains(m.get("status"))) {
            m.put("status","interrupted");m.put("error","Backend wurde während des Auftrags beendet");}}
        for(Object value:Json.list(root.get("chats")))for(Object message:Json.list(Json.map(value).get("messages")))for(Object entry:Json.list(Json.map(message).get("approvals"))){var approval=Json.map(entry);if(List.of("running","pending").contains(Json.str(approval,"status",""))){approval.put("status","expired");approval.put("error","Freigabe nach Backend-Neustart erneuern");}}
        save(root);
    }
    @SuppressWarnings("unchecked") private static <T> T copy(T value){return (T)Json.read(Json.write(value));}
    public synchronized <T> T read(Function<Map<String,Object>,T> f){return copy(f.apply(root));}
    public synchronized <T> T change(Function<Map<String,Object>,T> f) {
        var next=copy(root); T out=f.apply(next);
        try{save(next);root=next;return copy(out);}catch(IOException e){throw new UncheckedIOException(e);}
    }
    private void save(Map<String,Object> value)throws IOException {
        byte[] bytes=Json.write(value).getBytes(StandardCharsets.UTF_8);
        if(bytes.length>64*1024*1024)throw new IOException("Datenbanklimit erreicht. Alte Chats exportieren und löschen.");
        Path tmp=file.resolveSibling("database.tmp");
        try(var c=java.nio.channels.FileChannel.open(tmp,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE)){
            var buffer=java.nio.ByteBuffer.wrap(bytes);while(buffer.hasRemaining())c.write(buffer);c.force(true);
        }
        if(Files.exists(file))Files.copy(file,file.resolveSibling("database.backup.json"),StandardCopyOption.REPLACE_EXISTING);
        try{Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException e){Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);}
    }
    public void audit(String action,String id){change(r->{var a=Json.list(r.get("audit"));a.add(Json.obj("at",now(),"action",action,"id",id));
        while(a.size()>1000)a.remove(0);return null;});}
    public static String id(){return UUID.randomUUID().toString();}
    public static String now(){return Instant.now().toString();}
    public static Map<String,Object> find(List<Object> list,String id){return list.stream().map(Json::map).filter(x->id.equals(x.get("id"))).findFirst().orElseThrow(()->new NoSuchElementException("Eintrag nicht gefunden"));}
    public void close()throws IOException{lock.release();lockChannel.close();}
}
