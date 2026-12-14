package de.adis.ai;
import java.util.*;

/** Recovery reads the outcome of the original operation; it never executes it again. */
final class ResponseState {
    static String id(Map<String,Object> body){
        String id=Json.str(body,"requestId","");
        if(!id.isEmpty()&&!UUID.fromString(id).toString().equalsIgnoreCase(id))throw new IllegalArgumentException("Ungültige Auftrags-ID");
        return id;
    }
    static Map<String,Object> lookup(Map<String,Object> chat,String requestId,String active){
        if(!requestId.isBlank()&&requestId.equals(active))return Json.obj("state","running","requestId",requestId);
        var messages=Json.list(chat.get("messages"));boolean accepted=false, awaitingEvaluation=false;
        for(int i=messages.size()-1;i>=0;i--){
            var m=Json.map(messages.get(i));
            if(Json.list(m.get("responseRequestIds")).contains(requestId))accepted=true;
            if(requestId.equals(m.get("requestId"))){
                accepted=true;
                if("assistant".equals(m.get("role"))){
                    if(!"sandbox-result".equals(m.get("kind")))return Json.obj("state","completed","requestId",requestId,"message",m);
                    awaitingEvaluation=true;
                }
            }
            for(Object value:Json.list(m.get("approvals"))){
                var a=Json.map(value);
                if(requestId.equals(a.get("executionRequestId"))){
                    accepted=true;
                    if(Set.of("failed","cancelled","expired").contains(Json.str(a,"status","")))return Json.obj("state","failed","requestId",requestId,"error",Json.str(a,"error","Der Build wurde unterbrochen."));
                }
            }
        }
        if(awaitingEvaluation)return Json.obj("state","interrupted","requestId",requestId,
                "error","Das Skript lief erfolgreich. Die Auswertung wurde am Laptop unterbrochen. Gebaute Dateien findest du im Chat.");
        return Json.obj("state",accepted?"interrupted":"unknown","requestId",requestId,"error",accepted?"Der Auftrag wurde am Laptop unterbrochen. Vorhandene Ergebnisse prüfen; er wird nicht automatisch erneut ausgeführt.":"Der Auftrag wurde nicht bestätigt. Bitte die Verbindung prüfen.");
    }
}
