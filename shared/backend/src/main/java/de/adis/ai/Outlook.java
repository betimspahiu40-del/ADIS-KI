package de.adis.ai;

import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Microsoft identity platform device authorization grant. Tokens stay in process memory. */
public final class Outlook {
    private final String clientId;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private String deviceCode,accessToken,refreshToken;private Instant expires=Instant.EPOCH,nextPoll=Instant.EPOCH;
    private final Map<String,Map<String,Object>> approvals=new ConcurrentHashMap<>();
    public Outlook(String clientId){this.clientId=clientId;}
    public synchronized Map<String,Object> status(){return Json.obj("configured",!clientId.isBlank(),"connected",accessToken!=null,"tokens","memory-only");}
    private Map<String,Object> form(String path,Map<String,String> fields)throws Exception {
        String body=fields.entrySet().stream().map(e->enc(e.getKey())+"="+enc(e.getValue())).reduce((a,b)->a+"&"+b).orElse("");
        var req=HttpRequest.newBuilder(URI.create("https://login.microsoftonline.com/common/oauth2/v2.0/"+path)).timeout(Duration.ofSeconds(30)).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var res=client.send(req,HttpResponse.BodyHandlers.ofString());return Json.map(Json.read(res.body()));
    }
    private static String enc(String s){return URLEncoder.encode(s,java.nio.charset.StandardCharsets.UTF_8);}
    public synchronized Object begin()throws Exception {
        if(clientId.isBlank())throw new IllegalArgumentException("Eigene Microsoft-Entra-Client-ID fehlt. Einrichtung siehe docs/OUTLOOK.md");
        var r=form("devicecode",Map.of("client_id",clientId,"scope","offline_access https://graph.microsoft.com/Mail.ReadWrite https://graph.microsoft.com/Mail.Send"));
        if(r.containsKey("error"))throw new IOException("Microsoft-Anmeldung fehlgeschlagen: "+r.get("error"));
        deviceCode=Json.str(r,"device_code","");nextPoll=Instant.now().plusSeconds(Json.integer(r,"interval",5));
        return Json.obj("user_code",r.get("user_code"),"verification_uri",r.get("verification_uri"),"expires_in",r.get("expires_in"),"interval",Json.integer(r,"interval",5));
    }
    public synchronized Object poll()throws Exception {
        if(deviceCode==null)throw new IllegalArgumentException("Anmeldung zuerst starten");
        if(Instant.now().isBefore(nextPoll))return Json.obj("pending",true);
        nextPoll=Instant.now().plusSeconds(5);var r=form("token",Map.of("client_id",clientId,"grant_type","urn:ietf:params:oauth:grant-type:device_code","device_code",deviceCode));
        if(r.containsKey("error")){String error=r.get("error").toString();if(error.equals("slow_down"))nextPoll=Instant.now().plusSeconds(10);if(List.of("authorization_pending","slow_down").contains(error))return Json.obj("pending",true);deviceCode=null;throw new IOException("Microsoft: "+error);}
        acceptTokens(r);deviceCode=null;return status();
    }
    private void acceptTokens(Map<String,Object> r){accessToken=Json.str(r,"access_token",null);refreshToken=Json.str(r,"refresh_token",refreshToken);expires=Instant.now().plusSeconds(Json.integer(r,"expires_in",3600)-60);}
    private synchronized String token()throws Exception {
        if(accessToken==null)throw new SecurityException("Microsoft-Konto nicht verbunden");if(Instant.now().isAfter(expires)){
            if(refreshToken==null)throw new SecurityException("Anmeldung abgelaufen");var r=form("token",Map.of("client_id",clientId,"grant_type","refresh_token","refresh_token",refreshToken));
            if(r.containsKey("error")){disconnect();throw new SecurityException("Microsoft-Anmeldung erneuern");}acceptTokens(r);
        }return accessToken;
    }
    private Object graph(String method,String path,Object data)throws Exception {
        var b=HttpRequest.newBuilder(URI.create("https://graph.microsoft.com/v1.0/"+path)).timeout(Duration.ofSeconds(30)).header("Authorization","Bearer "+token()).header("Content-Type","application/json");
        var r=client.send(b.method(method,data==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(Json.write(data))).build(),HttpResponse.BodyHandlers.ofString());
        if(r.statusCode()/100!=2)throw new IOException("Microsoft Graph HTTP "+r.statusCode());return r.body().isBlank()?Json.obj("accepted",true):Json.read(r.body());
    }
    public Object search(String query)throws Exception {
        if(query.length()>200)throw new IllegalArgumentException("Suchtext zu lang");
        String path="me/messages?$top=20&$select=id,subject,from,receivedDateTime,bodyPreview";
        if(!query.isBlank())path+="&$search="+enc("\""+query.replace("\"","")+"\"");return graph("GET",path,null);
    }
    public Object prepare(String to,String subject,String body)throws Exception {
        if(!to.matches("[^\\s@<>]+@[^\\s@<>]+\\.[^\\s@<>]+")||subject.length()>200||body.length()>50000)throw new IllegalArgumentException("Empfänger, Betreff oder Nachricht ungültig");
        token();String id=Store.id();var p=Json.obj("id",id,"to",to,"subject",subject,"body",body,"expires",Instant.now().plusSeconds(300).toString());approvals.put(id,p);return p;
    }
    public Object draft(String to,String subject,String body)throws Exception {prepare(to,subject,body);return graph("POST","me/messages",message(to,subject,body));}
    private static Object message(String to,String subject,String body){return Json.obj("subject",subject,"body",Json.obj("contentType","Text","content",body),"toRecipients",List.of(Json.obj("emailAddress",Json.obj("address",to))));}
    public Object send(String approvalId)throws Exception {
        var a=approvals.remove(approvalId);if(a==null||Instant.parse(a.get("expires").toString()).isBefore(Instant.now()))throw new SecurityException("Versandfreigabe fehlt oder ist abgelaufen");
        return graph("POST","me/sendMail",Json.obj("message",message(a.get("to").toString(),a.get("subject").toString(),a.get("body").toString()),"saveToSentItems",true));
    }
    public synchronized void disconnect(){accessToken=null;refreshToken=null;deviceCode=null;approvals.clear();}
}
