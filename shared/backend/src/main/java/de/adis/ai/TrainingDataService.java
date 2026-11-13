package de.adis.ai;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Private opt-in training-data intake. Collection is distinct from running a trainer. */
public final class TrainingDataService {
    private final Store store;private final FileService files;
    public TrainingDataService(Store store,FileService files){this.store=store;this.files=files;}
    public void capture(String user,String assistant,String chatId,boolean optedInAtStart){
        if(!optedInAtStart||user.isBlank()||assistant.isBlank()||MemoryService.sensitive(user)||MemoryService.sensitive(assistant))return;
        store.change(root->{if(!Json.bool(Json.map(root.get("settings")),"improveModels",false))return null;
            var data=Json.list(root.computeIfAbsent("trainingData",key->new ArrayList<>()));
            var messages=List.of(Json.obj("role","user","content",user.substring(0,Math.min(8000,user.length()))),Json.obj("role","assistant","content",assistant.substring(0,Math.min(16000,assistant.length()))));
            data.add(Json.obj("id",Store.id(),"created",Store.now(),"sourceChatId",chatId,"messages",messages));
            while(data.size()>500||Json.write(data).getBytes(StandardCharsets.UTF_8).length>4*1024*1024)data.remove(0);
            return null;});
    }
    public Map<String,Object> status(){return store.read(root->{var data=Json.list(root.get("trainingData"));return Json.obj("enabled",Json.bool(Json.map(root.get("settings")),"improveModels",false),"samples",data.size(),"bytes",Json.write(data).getBytes(StandardCharsets.UTF_8).length,"location","Dein privater Laptop","trainerConfigured",false,"mode","private-training-dataset");});}
    public Map<String,Object> export()throws IOException{
        var data=store.read(root->Json.list(root.get("trainingData")));if(data.isEmpty())throw new IllegalArgumentException("Noch keine freigegebenen Trainingsdialoge vorhanden");
        var text=new StringBuilder();for(Object value:data)text.append(Json.write(Json.obj("messages",Json.map(value).get("messages")))).append('\n');
        return files.write("ADIS-Trainingsdaten-"+Store.id().substring(0,8)+".jsonl",text.toString().getBytes(StandardCharsets.UTF_8));
    }
    public void clear(){store.change(root->{root.put("trainingData",new ArrayList<>());return null;});}
}
