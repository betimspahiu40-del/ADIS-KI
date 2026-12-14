package de.adis.ai;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** A viewer association between clients already authenticated to the same backend. */
final class PhoneConnect {
    private record Invitation(String desktop,String code,String qr,long deadline){}
    private final Store store;
    private final SecureRandom random=new SecureRandom();
    private final Map<String,Live> live=new ConcurrentHashMap<>();
    private Invitation invitation;
    private int attempts;

    PhoneConnect(Store store){this.store=store;}

    void registerDesktopChats(String desktop,List<Object> entries){
        var names=new HashMap<String,String>();
        for(Object value:entries.stream().limit(180).toList()){
            var item=Json.map(value);
            String id=Json.str(item,"id","");
            if(id.matches("[a-f0-9-]{36}"))names.put(id,clip(Json.str(item,"project","Desktop"),80));
        }
        if(names.isEmpty())return;
        store.change(root->{
            for(Object value:Json.list(root.get("chats"))){
                var chat=Json.map(value);
                String id=Json.str(chat,"id","");
                if(names.containsKey(id)&&(!chat.containsKey("desktopOwner")||desktop.equals(chat.get("desktopOwner")))){
                    chat.put("desktopOwner",desktop);chat.put("desktopProject",names.get(id));
                }
            }
            return null;
        });
    }

    synchronized Map<String,Object> issue(String desktop){
        byte[] nonce=new byte[24];
        random.nextBytes(nonce);
        String qr="adis-phone:"+Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        String code=String.format(Locale.ROOT,"%03d",random.nextInt(1000));
        long deadline=System.currentTimeMillis()+120000;
        invitation=new Invitation(desktop,code,qr,deadline);
        attempts=0;
        return Json.obj("code",code,"qr",qr,"expires",Instant.ofEpochMilli(deadline).toString());
    }

    synchronized Map<String,Object> claim(String owner,String input){
        var current=invitation;
        if(current==null||System.currentTimeMillis()>=current.deadline())
            throw new SecurityException("Kopplung abgelaufen. In ADIS KI Desktop einen neuen Code anzeigen.");
        boolean longCode=input.startsWith("adis-phone:");
        if(!longCode&&++attempts>5)throw new SecurityException("Zu viele Codeversuche. Scanne den QR-Code oder erstelle einen neuen Code am Laptop.");
        if(!MessageDigest.isEqual((longCode?current.qr():current.code()).getBytes(java.nio.charset.StandardCharsets.UTF_8),input.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            throw new SecurityException("Kopplungscode stimmt nicht.");
        String id=Store.id();
        var response=store.change(root->{
            var links=Json.list(root.computeIfAbsent("phoneLinks",key->new ArrayList<>()));
            links.removeIf(value->owner.equals(Json.map(value).get("owner"))&&current.desktop().equals(Json.map(value).get("desktop")));
            if(links.size()>=12)throw new IllegalArgumentException("Zu viele gekoppelte Geräte. Entferne eine Kopplung am Laptop.");
            links.add(Json.obj("id",id,"owner",owner,"desktop",current.desktop(),"created",Store.now()));
            return Json.obj("id",id,"name","ADIS KI Desktop");
        });
        invitation=null;
        return response;
    }

    List<Object> links(String desktop){
        return store.read(root->Json.list(root.get("phoneLinks")).stream().map(Json::map)
                .filter(link->desktop.equals(link.get("desktop")))
                .map(link->(Object)Json.obj("id",link.get("id"),"created",link.get("created"))).toList());
    }

    void unlink(String owner,String id){
        store.change(root->{
            var links=Json.list(root.get("phoneLinks"));
            if(!links.removeIf(value->{
                var link=Json.map(value);
                return id.equals(link.get("id"))&&(owner.equals(link.get("owner"))||owner.equals(link.get("desktop")));
            }))throw new NoSuchElementException("Kopplung nicht gefunden.");
            return null;
        });
    }

    private static String desktop(Map<String,Object> root,String owner,String id){
        for(Object value:Json.list(root.get("phoneLinks"))){
            var link=Json.map(value);
            if(id.equals(link.get("id"))&&owner.equals(link.get("owner")))return Json.str(link,"desktop","");
        }
        throw new SecurityException("Phone Connect ist getrennt.");
    }

    List<Object> chats(String owner,String link){
        return store.read(root->{
            String desktop=desktop(root,owner,link);
            return Json.list(root.get("chats")).stream().map(Json::map).filter(chat->desktop.equals(chat.get("desktopOwner")))
                    .sorted(Comparator.<Map<String,Object>,Boolean>comparing(chat->live.containsKey(Json.str(chat,"id",""))).reversed()
                            .thenComparing(chat->Json.str(chat,"updated",""),Comparator.reverseOrder()))
                    .limit(50).map(chat->(Object)Json.obj("id",chat.get("id"),"title",chat.get("title"),"project",chat.get("desktopProject"),
                            "running",live.containsKey(Json.str(chat,"id","")))).toList();
        });
    }

    Map<String,Object> chat(String owner,String link,String id){
        var result=store.read(root->{
            String desktop=desktop(root,owner,link);
            var chat=Store.find(Json.list(root.get("chats")),id);
            if(!desktop.equals(chat.get("desktopOwner")))throw new NoSuchElementException("Desktop-Chat nicht gefunden.");
            var history=Json.list(chat.get("messages"));
            var messages=new ArrayList<Object>();
            for(Object value:history.subList(Math.max(0,history.size()-24),history.size())){
                var item=Json.map(value);
                var steps=Json.list(item.get("workSteps"));
                messages.add(Json.obj("role",item.get("role"),"content",clip(Json.str(item,"content",""),6000),
                        "workSteps",steps.subList(Math.max(0,steps.size()-4),steps.size())));
            }
            return Json.obj("id",id,"title",chat.get("title"),"project",chat.get("desktopProject"),"messages",messages);
        });
        var active=live.get(id);
        result.put("live",active==null?null:active.snapshot());
        return result;
    }

    void begin(String id){live.put(id,new Live());}
    void event(String id,Map<String,Object> event){var active=live.get(id);if(active!=null)active.update(event);}
    void end(String id){live.remove(id);}
    static String clip(String text,int max){return text.length()>max?text.substring(0,max)+"\n[… gekürzt]":text;}

    private static final class Live {
        private String activity="";
        private final StringBuilder text=new StringBuilder();
        private final LinkedHashMap<String,Object> steps=new LinkedHashMap<>();
        synchronized void update(Map<String,Object> event){
            if(event.containsKey("activity"))activity=Json.str(event,"activity","");
            if(event.get("delta") instanceof String delta&&text.length()<18000)text.append(clip(delta,18000-text.length()));
            if(event.get("workStep") instanceof Map<?,?>){
                var step=Json.map(event.get("workStep"));
                steps.put(Json.str(step,"id",""),step);
                if(steps.size()>16)steps.remove(steps.keySet().iterator().next());
            }
        }
        synchronized Map<String,Object> snapshot(){
            return Json.obj("activity",activity,"text",text.toString(),"workSteps",new ArrayList<>(steps.values()));
        }
    }
}
