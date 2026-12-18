package de.adis.ai;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Expiring, install-bound bootstrap grants; the APK never contains the master access token. */
public final class PairingService {
    private final Store store;private final byte[] secret;
    private final Map<String,long[]> attempts=new ConcurrentHashMap<>();
    public PairingService(Store store,String master){this.store=store;this.secret=master.getBytes(StandardCharsets.UTF_8);}
    public List<Object> devices(){return store.read(root->Json.list(root.get("deviceTokens")).stream().map(Json::map).map(device->(Object)Json.obj("id",device.get("id"),"label",device.get("label"),"created",device.get("created"),"expires",device.get("expires"))).toList());}
    public void revoke(String value){String id=UUID.fromString(value).toString();store.change(root->{var devices=Json.list(root.get("deviceTokens"));if(!devices.removeIf(item->id.equals(Json.map(item).get("id"))))throw new NoSuchElementException();Json.list(root.get("pairingGrants")).removeIf(item->id.equals(Json.map(item).get("deviceId")));return null;});}
    public Map<String,Object> issue(){return issue(Duration.ofDays(7),false);}
    public Map<String,Object> issueMobile(){return issue(Duration.ofMinutes(5),true);}
    private Map<String,Object> issue(Duration validity,boolean mobile){
        byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);String code=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String expires=Instant.now().plus(validity).toString(),id=Store.id();
        store.change(root->{var grants=Json.list(root.computeIfAbsent("pairingGrants",key->new ArrayList<>()));grants.removeIf(value->{
            var old=Json.map(value);
            return Instant.parse(Json.str(old,"expires",Instant.EPOCH.toString())).isBefore(Instant.now())
                ||(mobile&&Json.bool(old,"mobile",false)&&!old.containsKey("installationId"));
        });if(grants.size()>=16)throw new IllegalArgumentException("Zu viele offene Kopplungen");grants.add(Json.obj("id",id,"hash",hash(code),"expires",expires,"mobile",mobile));return null;});
        return Json.obj("id",id,"code",code,"expires",expires);
    }
    public boolean authorized(String credential){
        if(credential.length()<32||credential.length()>200)return false;String digest=hash(credential);
        return store.read(root->Json.list(root.get("deviceTokens")).stream().map(Json::map).anyMatch(device->equal(digest,Json.str(device,"hash",""))&&Instant.parse(Json.str(device,"expires",Instant.EPOCH.toString())).isAfter(Instant.now())));
    }
    // Refresh only an existing live device. Check expiry and revocation atomically.
    // Renewal never creates a credential and never changes the pairing grant.
    Map<String,Object> renew(String credential){
        if(credential.length()!=43)throw new SecurityException("Gerätezugriff erforderlich");
        String digest=hash(credential);
        return store.change(root->{
            var device=Json.list(root.get("deviceTokens")).stream().map(Json::map)
                .filter(row->equal(digest,Json.str(row,"hash",""))).findFirst()
                .orElseThrow(()->new SecurityException("Gerätezugriff erforderlich"));
            Instant expiry=Instant.parse(Json.str(device,"expires",Instant.EPOCH.toString()));
            Instant now=Instant.now();
            if(!expiry.isAfter(now))throw new SecurityException("Gerätezugriff abgelaufen");
            if(expiry.isBefore(now.plus(Duration.ofDays(45)))){
                expiry=now.plus(Duration.ofDays(180));
                device.put("expires",expiry.toString());
            }
            return Json.obj("expires",expiry.toString());
        });
    }
    public Map<String,Object> exchange(String code,String installationId,String label,String address){
        if(code.length()!=43||label.length()>80)throw new SecurityException("Kopplung ungültig");
        try{installationId=UUID.fromString(installationId).toString();}catch(IllegalArgumentException e){throw new SecurityException("Installation ungültig");}
        rateLimit(address);String installation=installationId,digest=hash(code);
        return store.change(root->{Map<String,Object> grant=null;
            for(Object value:Json.list(root.get("pairingGrants"))){var candidate=Json.map(value);if(equal(digest,Json.str(candidate,"hash",""))){grant=candidate;break;}}
            if(grant==null||!Instant.parse(Json.str(grant,"expires",Instant.EPOCH.toString())).isAfter(Instant.now()))throw new SecurityException("Automatische Kopplung ist abgelaufen. Eine neue persönliche Kopplung erstellen.");
            if(grant.containsKey("installationId")&&!installation.equals(grant.get("installationId")))throw new SecurityException("Diese Kopplung wurde bereits von einer anderen Installation verwendet");
            String deviceToken=derive(digest+"/"+installation);var devices=Json.list(root.computeIfAbsent("deviceTokens",key->new ArrayList<>()));
            if(!grant.containsKey("installationId")){
                devices.removeIf(value->!Instant.parse(Json.str(Json.map(value),"expires",Instant.EPOCH.toString())).isAfter(Instant.now()));
                if(devices.size()>=16)throw new SecurityException("Gerätelimit erreicht");
                String deviceId=Store.id();grant.put("installationId",installation);grant.put("deviceId",deviceId);grant.put("usedAt",Store.now());
                devices.add(Json.obj("id",deviceId,"hash",hash(deviceToken),"label",label.isBlank()?"Android":label,"created",Store.now(),"expires",Instant.now().plus(Duration.ofDays(180)).toString()));
            }
            return Json.obj("token",deviceToken,"deviceId",grant.get("deviceId"));
        });
    }
    private void rateLimit(String address){
        long now=System.currentTimeMillis();if(attempts.size()>256)attempts.entrySet().removeIf(e->now-e.getValue()[0]>60000);
        long[] count=attempts.compute(address,(key,value)->value==null||now-value[0]>60000?new long[]{now,1}:new long[]{value[0],value[1]+1});
        if(count[1]>10)throw new SecurityException("Zu viele Kopplungsversuche. Bitte eine Minute warten.");
    }
    private String derive(String value){try{Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));}catch(GeneralSecurityException e){throw new IllegalStateException(e);}}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static boolean equal(String a,String b){return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),b.getBytes(StandardCharsets.US_ASCII));}
}
