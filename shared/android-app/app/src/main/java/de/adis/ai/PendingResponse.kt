package de.adis.ai
import org.json.JSONObject
import java.util.UUID

data class PendingResponse(val chatId:String,val requestId:String,val path:String,val draft:String=""){
    fun json()=JSONObject().put("chat",chatId).put("request",requestId).put("path",path).put("draft",draft.take(32000))
    companion object{
        fun from(path:String,id:String):PendingResponse?{
            val match=Regex("^/chats/([a-fA-F0-9-]{36})/(?:message|sandbox/stream)$").matchEntire(path)?:return null
            return try{if(UUID.fromString(id).toString()!=id.lowercase())null else PendingResponse(match.groupValues[1],id,path)}catch(_:Exception){null}
        }
        fun parse(text:String):PendingResponse?=try{val j=JSONObject(text);from(j.getString("path"),j.getString("request"))?.takeIf{it.chatId==j.getString("chat")}?.copy(draft=j.optString("draft").take(32000))}catch(_:Exception){null}
    }
}
