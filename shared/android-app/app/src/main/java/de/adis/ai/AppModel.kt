package de.adis.ai

import android.app.Application
import android.content.Context
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.AtomicFile
import android.util.Base64
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Chat(val id: String, val title: String, val pinned: Boolean = false)
data class Message(val role: String, val content: String, val model: String = "", val status: String = "completed",
    val artifacts: List<JSONObject> = emptyList(), val approvals: List<JSONObject> = emptyList(), val kind: String = "",
    val id: String = "", val executionId: String = "", val execution: JSONObject? = null, val remembered: Int = 0, val imageFiles:List<String> = emptyList(), val mediaFrames:List<JSONObject> = emptyList(), val sources:List<JSONObject> = emptyList())
data class AppState(
    val page: String = "Chat", val connected: Boolean = false, val status: String = "Nicht verbunden",
    val chats: List<Chat> = emptyList(), val chatId: String? = null, val messages: List<Message> = emptyList(),
    val models: List<JSONObject> = emptyList(), val model: String = "", val input: String = "",
    val streaming: Boolean = false, val partial: String = "", val editIndex: Int = -1,
    val activity: String = "", val sandboxBusy: Boolean = false, val execution: JSONObject? = null,
    val contextUsage:JSONObject?=null, val speedMode:String="normal",
    val attachments: List<String> = emptyList(), val mediaFrames:List<JSONObject> = emptyList(), val preparingMedia:Boolean=false, val files: List<JSONObject> = emptyList(),
    val jobs: List<JSONObject> = emptyList(), val memory: List<JSONObject> = emptyList(),
    val schedules: List<JSONObject> = emptyList(), val tools: List<JSONObject> = emptyList(),
    val settings: JSONObject = JSONObject(), val integrations: JSONObject = JSONObject(),
    val storage: JSONObject = JSONObject(), val training: JSONObject = JSONObject(),
    val download: String = "", val notice: String? = null, val loading: Boolean = false,
    val theme: String = "Dunkel", val accent: String = "Mint"
)

class AppModel(application: Application) : AndroidViewModel(application) {
    private val vault = Vault(application)
    var connection by mutableStateOf(vault.load()); private set
    private var api: Api? = null
    private var connectionJob:Job?=null
    private var healthJob:Job?=null
    private var networkRegistered=false
    private var foreground=false
    private var lastConnectAttempt=0L
    private val connectivity=application.getSystemService(ConnectivityManager::class.java)
    private val networkCallback=object:ConnectivityManager.NetworkCallback(){override fun onAvailable(network:Network){viewModelScope.launch{delay(800);if(foreground)connectAutomatically(true)}};override fun onLost(network:Network){viewModelScope.launch{delay(800);if(foreground)connectAutomatically(true)}}}
    private val bootstrap: JSONObject? = try { JSONObject(application.assets.open("connection.json").use { String(it.readBytes(), Charsets.UTF_8) }) } catch (_: Exception) { null }
    val automaticPairingAvailable: Boolean get() = bootstrap != null
    val remoteAccessPrepared:Boolean get()=bootstrap?.optString("remoteAccess")=="tailscale"
    val remoteSetupPending:Boolean get()=remoteAccessPrepared&&bootstrap?.optBoolean("remoteConfigured",false)!=true
    private fun bootstrapUrls():List<String> = bootstrap?.let{setup->setup.optJSONArray("urls")?.let{a->(0 until a.length()).map{a.getString(it)}}?:listOf(setup.optString("url"))}?:emptyList()
    private fun vpnActive():Boolean=try{connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true}catch(_:Exception){false}
    fun networkResume(){
        foreground=true
        if(!networkRegistered)try{connectivity.registerDefaultNetworkCallback(networkCallback);networkRegistered=true}catch(_:Exception){}
        if(state.connected)viewModelScope.launch{if(!state.preparingMedia&&!state.streaming)checkConnectionHealth()}else connectAutomatically(true)
        healthJob?.cancel()
        healthJob=viewModelScope.launch{while(true){delay(30000);if(!state.loading&&!state.streaming&&!state.sandboxBusy&&!state.preparingMedia){
            if(state.connected)checkConnectionHealth()
            else connectAutomatically(true)
        }}}
    }
    private suspend fun checkConnectionHealth(){
        val observed=api?:return
        try{val h=observed.json("/health") as JSONObject;if(api===observed)state=state.copy(status=if(h.optBoolean("ollama"))"Backend & Ollama bereit" else "Backend bereit · Ollama offline")}
        catch(e:CancellationException){throw e}
        catch(_:Exception){if(api===observed){state=state.copy(connected=false,status="Verbindung unterbrochen");connectAutomatically(true)}}
    }
    fun networkPause(){foreground=false;healthJob?.cancel();if(networkRegistered){try{connectivity.unregisterNetworkCallback(networkCallback)}catch(_:Exception){};networkRegistered=false}}
    private val prefs = application.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var state by mutableStateOf(AppState(theme = prefs.getString("theme", "Dunkel") ?: "Dunkel", accent = prefs.getString("accent", "Mint") ?: "Mint")); private set
    private val cache = AtomicFile(File(application.filesDir, "chat-cache.json"))
    private val cachedChats = mutableMapOf<String, JSONObject>()
    init {
        try { val a = JSONArray(cache.openRead().use { String(it.readBytes(), Charsets.UTF_8) }); a.objects().forEach { cachedChats[it.getString("id")] = it }
            state = state.copy(chats = cachedChats.values.map { Chat(it.getString("id"), it.optString("title", "Chat"), it.optBoolean("pinned")) })
        } catch (_: Exception) { }
        if(connection.url.isNotBlank()||bootstrap!=null)connectAutomatically(true)
    }
    fun notice(text: String?) { state = state.copy(notice = text) }
    fun input(text: String) { state = state.copy(input = text) }
    fun page(page: String) { state = state.copy(page = page); when(page) {
        "Modelle" -> refreshModels(); "Dateien", "Studio" -> refreshFiles(); "Work" -> refreshJobs(); "Memory" -> refreshMemory();
        "Speicher", "Speicher-Dateien", "Speicher-Bilder" -> refreshStorage(); "Training" -> refreshTraining();
        "Tools" -> refreshTools(); "Zeitpläne" -> refreshSchedules(); "Outlook" -> refreshIntegrations()
    } }
    fun appearance(theme: String, accent: String) { prefs.edit().putString("theme", theme).putString("accent", accent).apply(); state = state.copy(theme = theme, accent = accent) }
    private fun client(): Api = api ?: error("Zuerst in den Einstellungen mit deinem Backend verbinden")
    private fun action(block: suspend () -> Unit) { viewModelScope.launch { try { block() } catch (e: CancellationException) { throw e } catch(e: Exception) { notice(e.message ?: "Unbekannter Fehler") } } }
    private fun launchConnection(quiet:Boolean=false,block:suspend()->Unit){
        if(connectionJob?.isActive==true||state.streaming||state.sandboxBusy||state.preparingMedia)return
        connectionJob=viewModelScope.launch{
            try{block()}catch(e:CancellationException){throw e}catch(e:Exception){
                val text=when(e){is ApiFailure->e.message?:"Backend-Anfrage abgelehnt";is javax.net.ssl.SSLException->"Backend-Zertifikat konnte nicht bestätigt werden. Verbindungsdaten prüfen.";is java.io.IOException->ConnectionPolicy.unavailable(remoteAccessPrepared);else->e.message?:"Verbindung fehlgeschlagen"}
                val networkFailure=e is java.io.IOException&&e !is ApiFailure&&e !is javax.net.ssl.SSLException
                state=state.copy(connected=false,status=if(remoteSetupPending&&networkFailure)"Fernzugriff am Laptop noch einrichten" else text)
                if(!quiet)notice(text)
            }finally{state=state.copy(loading=false)}
        }
    }
    fun connect(c:Connection,save:Boolean=true)=launchConnection{connectNow(c,save)}
    fun connectAutomatically(quiet:Boolean=false){
        if(quiet&&lastConnectAttempt!=0L&&SystemClock.elapsedRealtime()-lastConnectAttempt<5000)return
        if(connectionJob?.isActive==true||state.streaming||state.sandboxBusy)return
        if(connection.url.isBlank()&&bootstrap==null)return
        lastConnectAttempt=SystemClock.elapsedRealtime()
        launchConnection(quiet){
            state=state.copy(loading=true,status="Verbindung wird geprüft …")
            val candidates=ConnectionPolicy.routes(connection.url,connection.urls,bootstrapUrls(),connection.fingerprint,bootstrap?.optString("fingerprint")?:"",vpnActive())
            require(candidates.isNotEmpty()){"Keine gültige Backend-Adresse vorhanden"}
            if(connection.token.isBlank())pairNow(candidates)
            else{
                var failure:Exception?=null;var success=false
                for(url in candidates)try{connectNow(connection.copy(url=url,urls=candidates),true);success=true;break}catch(e:Exception){failure=e}
                if(!success)throw(failure?:java.io.IOException("Laptop nicht erreichbar"))
            }
        }
    }
    private suspend fun connectNow(c:Connection,save:Boolean) {
        state=state.copy(loading=true,status="Verbinde …");var candidate:Api?=null
        try {
            candidate=Api(c)
            val health=candidate.json("/health") as JSONObject;val settings=candidate.json("/settings") as JSONObject
            val changedServer=connection.url!=c.url&&(connection.fingerprint.isBlank()||!connection.fingerprint.equals(c.fingerprint,true))
            if(save)vault.save(c)
            api?.close();api=candidate;candidate=null;connection=c
            if(changedServer){cachedChats.clear();cache.delete();state=state.copy(chats=emptyList(),chatId=null,messages=emptyList())}
            state=state.copy(connected=true,settings=settings,model=settings.optString("model"),status=if(health.optBoolean("ollama"))"Backend & Ollama bereit" else "Backend bereit · Ollama offline")
            refreshChatsNow()
            try{refreshModelsNow()}catch(_:Exception){state=state.copy(status="Backend bereit · Ollama nicht verfügbar",models=emptyList())}
            try{refreshStorageNow();refreshTrainingNow()}catch(_:Exception){}
        }catch(e:Exception){state=state.copy(connected=false,status="Verbindung fehlgeschlagen");throw e}
        finally{candidate?.close();state=state.copy(loading=false)}
    }
    fun pairAutomatically()=connectAutomatically()
    private suspend fun pairNow(urls:List<String>) {
        val setup=bootstrap?:error("Keine persönliche Kopplung vorhanden")
        state=state.copy(loading=true,status="Dein Laptop wird sicher gekoppelt …")
        val installPrefs=getApplication<Application>().getSharedPreferences("installation",Context.MODE_PRIVATE)
        val installation=installPrefs.getString("id",null)?:UUID.randomUUID().toString().also{installPrefs.edit().putString("id",it).commit()}
        var failure:Exception?=null;var connected=false
        for(url in urls){
            var temporary:Api?=null
            try{
                temporary=Api(Connection(url,setup.getString("code"),setup.getString("fingerprint")))
                val paired=temporary.json("/pair","POST",JSONObject().put("code",setup.getString("code")).put("installationId",installation).put("deviceName",(Build.MANUFACTURER+" "+Build.MODEL).take(80))) as JSONObject
                connectNow(Connection(url,paired.getString("token"),setup.getString("fingerprint"),urls),true);connected=true;break
            }catch(e:Exception){failure=e}finally{temporary?.close()}
        }
        if(!connected)throw(failure?:java.io.IOException("Laptop nicht erreichbar"))
    }
    fun selectModel(model: String) { saveSettings(JSONObject().put("model", model)) }
    fun saveSettings(j: JSONObject) = action { val saved = client().json("/settings", "PUT", j) as JSONObject; state = state.copy(settings = saved, model = saved.optString("model")); notice("Einstellungen gespeichert") }
    private suspend fun refreshChatsNow() { val a = client().json("/chats") as JSONArray; state = state.copy(chats = a.objects().map { Chat(it.getString("id"), it.getString("title"), it.optBoolean("pinned")) }.sortedWith(compareByDescending<Chat> { it.pinned })); }
    fun refreshChats() = action { refreshChatsNow() }
    fun newChat() { if (state.streaming || state.sandboxBusy || state.preparingMedia) { notice("Laufenden Auftrag zuerst beenden"); return }; state = state.copy(chatId = null, contextUsage=null, messages = emptyList(), input = "", partial = "", activity = "", attachments = emptyList(), mediaFrames=emptyList(), page = "Chat", editIndex = -1) }
    private fun showChat(chat: JSONObject) { state = state.copy(chatId = chat.getString("id"), contextUsage=chat.optJSONObject("contextUsage"), messages = chat.getJSONArray("messages").objects().map { Message(it.getString("role"), it.optString("content"), it.optString("model"), it.optString("status", "completed"), it.optJSONArray("artifacts")?.objects()?:emptyList(), it.optJSONArray("approvals")?.objects()?:emptyList(), it.optString("kind"), it.optString("id"), it.optString("executionId"), it.optJSONObject("execution"), it.optJSONArray("memorySaved")?.length()?:0, it.optJSONArray("imageFiles")?.let{a->(0 until a.length()).map{a.getString(it)}}?:emptyList(), it.optJSONArray("mediaFrames")?.objects()?:emptyList(),it.optJSONArray("sources")?.objects()?:emptyList()) }, page = "Chat", partial = "", activity = "", editIndex = -1) }
    fun openChat(id: String) {
        if (state.streaming || state.sandboxBusy) { notice("Laufenden Auftrag zuerst beenden"); return }
        cachedChats[id]?.let { showChat(it) }
        if (state.connected) action { val chat = client().json("/chats/$id") as JSONObject; showChat(chat); cacheChat(chat) }
    }
    private fun cacheChat(chat: JSONObject) {
        val safe = JSONObject(chat.toString()); safe.getJSONArray("messages").objects().forEach { it.remove("images") }
        cachedChats[chat.getString("id")] = safe
        try { val stream = cache.startWrite(); try { stream.write(JSONArray(cachedChats.values.toList()).toString().toByteArray()); cache.finishWrite(stream) } catch (e: Exception) { cache.failWrite(stream); throw e } } catch (_: Exception) { notice("Offline-Cache konnte nicht gespeichert werden") }
    }
    fun rename(chat: Chat, title: String) = action { client().json("/chats/${chat.id}", "PUT", JSONObject().put("title", title)); cachedChats[chat.id]?.put("title", title); refreshChatsNow() }
    fun pin(chat: Chat) = action { client().json("/chats/${chat.id}", "PUT", JSONObject().put("pinned", !chat.pinned)); refreshChatsNow() }
    fun delete(chat: Chat) = action { if (state.streaming) error("Antwort zuerst abbrechen"); client().json("/chats/${chat.id}", "DELETE"); cachedChats.remove(chat.id); if (state.chatId == chat.id) newChat(); refreshChatsNow(); persistCache() }
    private fun persistCache() { try { val out=cache.startWrite(); try { out.write(JSONArray(cachedChats.values.toList()).toString().toByteArray());cache.finishWrite(out) } catch(e:Exception){cache.failWrite(out)} } catch(_:Exception){} }
    fun edit(index: Int) { if(!state.streaming&&!state.preparingMedia&&state.messages.getOrNull(index)?.role=="user"){val m=state.messages[index];state=state.copy(input=m.content,editIndex=index,attachments=m.imageFiles,mediaFrames=m.mediaFrames)} }
    fun cancelEdit() { state = state.copy(editIndex = -1, input = "") }
    fun effort(level:String){ if(level !in listOf("light","medium","high","ultra")||state.settings.optString("reasoningLevel","medium")==level)return;state=state.copy(settings=JSONObject(state.settings.toString()).put("reasoningLevel",level));saveSettings(JSONObject().put("reasoningLevel",level)) }
    fun speed(mode:String){state=state.copy(speedMode=mode);notice(if(mode=="normal")"Standard angewendet" else "Schnellprojektmodus angewendet · nur nächster Auftrag")}
    fun send(regenerate: Boolean = false) {
        if (state.streaming || state.sandboxBusy || state.preparingMedia || (!regenerate && state.input.isBlank())) return
        val command=if(regenerate)ChatCommand(state.input,state.speedMode)else parseChatCommand(state.input,state.speedMode)
        command.notice?.let{notice(it)};state=state.copy(speedMode=command.mode)
        if(!regenerate&&command.text.isBlank()){state=state.copy(input="");return}
        val text = command.text; val effort=state.settings.optString("reasoningLevel","medium"); val attachments = state.attachments; val frames=state.mediaFrames; val edit = state.editIndex
        action {
            val api = client(); if (state.model.isBlank()) error("Zuerst im Model Hub ein installiertes Modell auswählen")
            val id = state.chatId ?: (api.json("/chats", "POST", JSONObject()) as JSONObject).getString("id")
            state = state.copy(chatId = id, streaming = true, partial = "", activity = "", execution = null, input = "", editIndex = -1, attachments = emptyList(), mediaFrames=emptyList())
            if (!regenerate) { val prior = if (edit >= 0) state.messages.take(edit) else state.messages; state = state.copy(messages = prior + Message("user", text)) }
            else state = state.copy(messages = state.messages.dropLastWhile { it.role != "user" })
            var streamError: String? = null
            var requestFailed = false
            try {
                val body = JSONObject().put("content", text).put("model", state.model).put("reasoningLevel",effort).put("speedMode",command.mode).put("regenerate", regenerate).put("editIndex", edit).put("attachments", JSONArray(attachments)).put("mediaFrames",JSONArray(frames))
                if(PhoneControlState.active)body.put("deviceSession",PhoneControlState.sessionId)
                streamError = consumeStream("/chats/$id/message",body)
                streamError?.let { notice(it) }
            } catch (e: Exception) { requestFailed=true; throw e } finally {
                state = state.copy(streaming = false, activity = "", speedMode="normal")
                try { val chat = api.json("/chats/$id") as JSONObject; showChat(chat); cacheChat(chat); refreshChatsNow() }
                catch (_: Exception) { if(state.partial.isNotBlank()) state=state.copy(messages=state.messages+Message("assistant",state.partial,state.model,"interrupted"),partial="");notice("Verbindung unterbrochen. Chat später erneut öffnen.") }
                if(requestFailed&&!regenerate&&state.input.isBlank())state=state.copy(input=text,attachments=attachments,mediaFrames=frames,editIndex=edit)
            }
        }
    }
    fun cancel() = action { state.chatId?.let { client().json("/chats/$it/cancel", "POST") } }
    suspend fun voiceTurn(text:String):String{
        check(!state.streaming&&!state.sandboxBusy){"Laufenden Auftrag zuerst beenden"}
        val active=client();check(state.model.isNotBlank()){"Zuerst ein Modell auswählen"}
        val id=state.chatId?:(active.json("/chats","POST",JSONObject()) as JSONObject).getString("id")
        state=state.copy(chatId=id,streaming=true,partial="",activity="",messages=state.messages+Message("user",text))
        try{
            val body=JSONObject().put("content",text).put("model",state.model).put("voice",true)
            if(PhoneControlState.active)body.put("deviceSession",PhoneControlState.sessionId)
            consumeStream("/chats/$id/message",body)?.let{error(it)}
            val chat=active.json("/chats/$id") as JSONObject;showChat(chat);cacheChat(chat);refreshChatsNow()
            return state.messages.lastOrNull{it.role=="assistant"}?.content?:error("Keine bestätigte Antwort")
        }finally{state=state.copy(streaming=false,partial="",activity="")}
    }
    fun repairSandbox(approvalId:String){
        if(state.streaming||state.sandboxBusy)return
        val approval=state.messages.flatMap{it.approvals}.firstOrNull{it.optString("id")==approvalId}?:return
        input("Korrigiere das fehlgeschlagene Build-Skript. Erkläre kurz die Ursache und bereite ein neues, gültiges Skript zur Prüfung vor. Keine identische Wiederholung. Fehler: "+approval.optString("error").take(1800)+"\nSprache: "+approval.optString("language")+"\nVorheriges Skript:\n"+approval.optString("script").take(12000));send()
    }
    private suspend fun consumeStream(path:String,body:JSONObject):String? {
        var error:String?=null;var completed=false;val buffer=StringBuilder();var lastFrame=0L
        suspend fun flush(){if(buffer.isNotEmpty()){val delta=buffer.toString();buffer.setLength(0);withContext(Dispatchers.Main){state=state.copy(partial=state.partial+delta)}}}
        client().stream(path,body){event->
            if(event.has("delta")){buffer.append(event.getString("delta"));val now=SystemClock.uptimeMillis();if(now-lastFrame>=40){flush();lastFrame=now}}
            if(event.has("activity")||event.has("execution")||event.has("memorySaved")||event.has("notice")||event.has("contextUsage"))withContext(Dispatchers.Main){
                if(event.has("contextUsage"))state=state.copy(contextUsage=event.optJSONObject("contextUsage"))
                if(event.has("activity"))state=state.copy(activity=event.getString("activity"))
                if(event.has("execution"))state=state.copy(execution=event.getJSONObject("execution"))
                if(event.has("memorySaved"))notice("Erinnerung gespeichert")
                if(event.has("notice"))notice(event.getString("notice"))
            }
            if(event.has("error"))error=event.getString("error")
            if(event.optBoolean("done"))completed=true
        }
        flush()
        if(!completed&&error==null)throw java.io.IOException("Die Antwort wurde unterbrochen. Bitte erneut verbinden.")
        return error
    }
    fun executeSandbox(approvalId: String) {
        if(state.streaming||state.sandboxBusy||!state.connected)return
        val id=state.chatId?:return
        val script=state.messages.flatMap{it.approvals}.firstOrNull{it.optString("id")==approvalId}?.optString("script")?:""
        state=state.copy(sandboxBusy=true,streaming=true,partial="",activity="",execution=JSONObject().put("phase","running").put("script",script).put("label","Windows-Skript wird ausgeführt"))
        action {
            try{consumeStream("/chats/$id/sandbox/stream",JSONObject().put("approvalId",approvalId))?.let{notice(it)}}
            finally{
                state=state.copy(sandboxBusy=false,streaming=false,execution=null,activity="")
                try{val chat=client().json("/chats/$id") as JSONObject;showChat(chat);cacheChat(chat);refreshChatsNow();refreshStorageNow()}
                catch(_:Exception){notice("Ergebnis später über den Chat erneut laden.")}
            }
        }
    }
    fun renewSandbox(approvalId:String)=action {
        val id=state.chatId?:return@action
        client().json("/chats/$id/sandbox/renew","POST",JSONObject().put("approvalId",approvalId))
        val chat=client().json("/chats/$id") as JSONObject;showChat(chat);cacheChat(chat)
    }
    private suspend fun refreshModelsNow() { val a=(client().json("/models") as JSONObject).getJSONArray("models"); state=state.copy(models=a.objects());if(state.model.isBlank()&&a.length()>0)selectModel(a.getJSONObject(0).getString("name")) }
    fun refreshModels() = action { refreshModelsNow() }
    fun pull(name: String) = action {
        if(state.download.isNotBlank())error("Ein Download läuft bereits")
        state=state.copy(download="Starte Download …")
        try { client().stream("/models/pull",JSONObject().put("model",name)){e->
            if(e.has("error"))error(e.getString("error"))
            val total=e.optLong("total");val progress=if(total>0) " · ${e.optLong("completed")*100/total}%" else ""
            withContext(Dispatchers.Main){state=state.copy(download=e.optString("status")+progress)}
        };refreshModelsNow();notice("Model Hub aktualisiert") } finally{state=state.copy(download="")}
    }
    fun deleteModel(name: String) = action {client().json("/models/delete","POST",JSONObject().put("model",name));refreshModelsNow();if(state.model==name)state=state.copy(model="")}
    private suspend fun refreshStorageNow(){val data=client().json("/storage") as JSONObject;state=state.copy(storage=data,files=data.getJSONArray("items").objects())}
    fun refreshStorage()=action{refreshStorageNow()}
    fun refreshFiles()=action{refreshStorageNow()}
    suspend fun fileBytes(name:String):ByteArray{require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}"))&&!name.contains(".."));return client().bytes("/files/$name")}
    suspend fun filePreview(name:String):ByteArray{require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}"))&&!name.contains(".."));return client().bytes("/files/$name/preview")}
    suspend fun cacheFile(name:String):File=withContext(Dispatchers.IO){require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}"))&&!name.contains(".."));val directory=File(getApplication<Application>().cacheDir,"previews").apply{mkdirs()};val output=File(directory,name);try{output.outputStream().use{client().download("/files/$name",it)};output}catch(e:Exception){output.delete();throw e}}
    private suspend fun refreshTrainingNow(){state=state.copy(training=client().json("/training") as JSONObject)}
    fun refreshTraining()=action{refreshTrainingNow()}
    fun exportTraining(ready:(String)->Unit)=action{val file=client().json("/training/export","POST") as JSONObject;refreshStorageNow();ready(file.getString("name"))}
    fun clearTraining()=action{client().json("/training","DELETE");refreshTrainingNow()}
    fun createFile(name:String,content:String) = action {client().json("/files","POST",JSONObject().put("name",name).put("content",content));refreshFiles();notice("Datei erstellt: $name")}
    fun deleteFile(name:String) = action {client().json("/files/$name","DELETE");refreshStorageNow();notice("Datei gelöscht")}
    fun zipFiles() = action {client().json("/files/zip","POST",JSONObject().put("name","export-${System.currentTimeMillis()}.zip").put("files",JSONArray(state.files.map{it.getString("name")})));refreshFiles()}
    fun upload(uri:Uri,attach:Boolean)=action{
        if(state.preparingMedia||state.streaming)error("Anhang oder Antwort zuerst beenden")
        state=state.copy(preparingMedia=true)
        try{
            val app=getApplication<Application>();val resolver=app.contentResolver
            var original="datei.txt";var length=-1L
            resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use{if(it.moveToFirst()){original=it.getString(0)?:original;if(!it.isNull(1))length=it.getLong(1)}}
            require(length<0||length<=TransferLimits.FILE_BYTES){"Maximal 920 MiB pro Datei"}
            val video=attach&&((resolver.getType(uri)?:"").startsWith("video/")||original.substringAfterLast('.').lowercase() in listOf("mp4","webm","mkv","mov","m4v","3gp"))
            if(video){
                require(state.mediaFrames.isEmpty()&&state.attachments.size<=2){"Ein Video und maximal zwei weitere Anhänge pro Nachricht."}
                val sample=withContext(Dispatchers.IO){MediaSamples.video(app,uri)}
                val batch=UUID.randomUUID().toString().take(8);val names=mutableListOf<String>();val notes=mutableListOf<JSONObject>()
                sample.frames.forEachIndexed{index,frame->
                    val name="video-"+batch+"-f"+(index+1)+"-"+frame.timestampMs+"ms.jpg"
                    client().json("/files/upload","POST",JSONObject().put("name",name).put("base64",Base64.encodeToString(frame.bytes,Base64.NO_WRAP)))
                    names.add(name);notes.add(JSONObject().put("name",name).put("source",original.take(120)).put("timestampMs",frame.timestampMs).put("durationMs",sample.durationMs))
                }
                state=state.copy(attachments=state.attachments+names,mediaFrames=notes)
                refreshStorageNow();notice("Video: "+names.size+" Einzelbilder zur Analyse, ohne Ton.")
            }else{
                require(!attach||state.attachments.size<6){"Maximal sechs Anhänge."}
                val safe=original.replace(Regex("[^A-Za-z0-9._-]"),"_").replace("..","_").takeLast(80);val name=UUID.randomUUID().toString().take(8)+"-"+safe
                client().upload(name,app,uri,length)
                if(attach)state=state.copy(attachments=state.attachments+name)
                refreshStorageNow();notice("Hochgeladen: "+original)
            }
        }finally{state=state.copy(preparingMedia=false)}
    }
    fun removeAttachment(name:String){state=state.copy(attachments=state.attachments-name,mediaFrames=state.mediaFrames.filter{it.optString("name")!=name})}
    fun download(path:String,uri:Uri) = action {withContext(Dispatchers.IO){getApplication<Application>().contentResolver.openOutputStream(uri)?.use{client().download(path,it)}?:error("Datei konnte nicht gespeichert werden")};notice("Datei gespeichert")}
    fun readFile(name:String,ready:(String)->Unit) = action {ready(String(client().bytes("/files/$name"),Charsets.UTF_8))}
    fun startAgent(task:String) = action {client().json("/jobs","POST",JSONObject().put("task",task).put("model",state.model));refreshJobs();notice("Auftrag angelegt")}
    fun refreshJobs() = action {state=state.copy(jobs=(client().json("/jobs") as JSONArray).objects().reversed())}
    fun cancelJob(id:String) = action {client().json("/jobs/$id/cancel","POST");refreshJobs()}
    fun refreshMemory() = action {state=state.copy(memory=(client().json("/memory") as JSONArray).objects())}
    fun addMemory(text:String) = action {client().json("/memory","POST",JSONObject().put("text",text));refreshMemory()}
    fun deleteMemory(id:String) = action {client().json("/memory/$id","DELETE");refreshMemory()}
    fun refreshTools() = action {state=state.copy(tools=(client().json("/tools") as JSONArray).objects());refreshIntegrations()}
    fun refreshIntegrations() = action {state=state.copy(integrations=client().json("/integrations") as JSONObject)}
    fun refreshSchedules() = action {state=state.copy(schedules=(client().json("/schedules") as JSONArray).objects())}
    fun schedule(task:String,minutes:Int,repeat:Boolean) = action {client().json("/schedules","POST",JSONObject().put("task",task).put("model",state.model).put("nextRun",java.time.Instant.now().plusSeconds(minutes*60L).toString()).put("intervalMinutes",if(repeat)minutes else 0));refreshSchedules()}
    fun deleteSchedule(id:String) = action {client().json("/schedules/$id","DELETE");refreshSchedules()}
    fun call(path:String,body:JSONObject=JSONObject(),done:(JSONObject)->Unit) = action {done(client().json(path,"POST",body) as JSONObject)}
    override fun onCleared(){networkPause();api?.close();super.onCleared()}
}
