package de.adis.ai;

import java.io.File;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** Expected hashes from this turn's verified workspace operations. The client still enforces the hash on write. */
final class DesktopFileRevisions {
    private static final Pattern SHA256=Pattern.compile("[a-fA-F0-9]{64}");
    private final Map<String,String> observed=new HashMap<>();

    Map<String,Object> bind(Map<String,Object> request){
        String action=Json.str(request,"action","");
        if(!Set.of("file.write","file.writeBatch").contains(action))return request;
        var args=Json.map(request.get("arguments"));
        if(action.equals("file.write"))return Json.obj("action",action,"arguments",bindFile(args));
        if(!(args.get("files") instanceof List<?> files))return request;
        var bound=new LinkedHashMap<>(args);
        bound.put("files",files.stream().map(file->bindFile(Json.map(file))).toList());
        return Json.obj("action",action,"arguments",bound);
    }

    private Map<String,Object> bindFile(Map<String,Object> file){
        String hash=observed.get(key(Json.str(file,"path","")));
        if(hash==null)return file;
        var bound=new LinkedHashMap<>(file);
        bound.put("expectedHash",hash);
        return bound;
    }

    void observe(Map<String,Object> request,Map<String,Object> receipt){
        String action=Json.str(request,"action","");
        if(!Set.of("file.read","file.write","file.writeBatch").contains(action))return;
        var args=Json.map(request.get("arguments"));
        var payload=DesktopIntent.payload(receipt);
        if(action.equals("file.read")){
            String path=Json.str(args,"path","");
            // The desktop runner hashes the entire file even when it returns a text range.
            if(Json.bool(receipt,"ok",false)&&payload.get("content") instanceof String){
                remember(path,Json.str(payload,"sha256",""));
            }else observed.remove(key(path));
        }else if(action.equals("file.write")){
            observeWrite(Json.str(args,"path",""),Json.bool(receipt,"ok",false),payload);
        }else{
            for(Object entry:Json.list(payload.get("files"))){
                var file=Json.map(entry);
                var result=file.get("result") instanceof Map<?,?>?Json.map(file.get("result")):Json.obj();
                observeWrite(Json.str(file,"path",""),Json.bool(file,"ok",false),result);
            }
        }
    }

    private void observeWrite(String path,boolean ok,Map<String,Object> result){
        if(ok&&observed.containsKey(key(path)))remember(path,Json.str(result,"sha256",""));
        else observed.remove(key(path));
    }

    private void remember(String path,String hash){
        String key=key(path);
        if(!key.isEmpty()&&SHA256.matcher(hash).matches())observed.put(key,hash.toLowerCase(Locale.ROOT));
        else observed.remove(key);
    }

    private static String key(String path){
        String normalized=Path.of(path).normalize().toString();
        return File.separatorChar=='\\'?normalized.toLowerCase(Locale.ROOT):normalized;
    }
}
