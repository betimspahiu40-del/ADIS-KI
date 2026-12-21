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

data class Chat(val id: String, val title: String, val pinned: Boolean = false, val updated: String = "") {
    companion object {
        fun fromJson(value: JSONObject) = Chat(
            value.getString("id"), value.optString("title", "Chat"),
            value.optBoolean("pinned"), value.optString("updated")
        )
    }
}
data class Message(val role: String, val content: String, val model: String = "", val status: String = "completed",
    val artifacts: List<JSONObject> = emptyList(), val approvals: List<JSONObject> = emptyList(), val kind: String = "",
    val id: String = "", val executionId: String = "", val execution: JSONObject? = null, val remembered: Int = 0, val imageFiles:List<String> = emptyList(), val mediaFrames:List<JSONObject> = emptyList(), val sources:List<JSONObject> = emptyList(), val generation:JSONObject?=null,
    val workSteps:List<JSONObject> = emptyList())
data class AppState(
    val page: String = "Chat", val connected: Boolean = false, val status: String = "Nicht verbunden",
    val chats: List<Chat> = emptyList(), val chatId: String? = null, val messages: List<Message> = emptyList(),
    val models: List<JSONObject> = emptyList(), val model: String = "", val input: String = "",
    val streaming: Boolean = false, val responseRecovering:Boolean=false, val partial: String = "", val editIndex: Int = -1,
    val activity: String = "", val generationProfile:String="", val generation:JSONObject?=null, val sandboxBusy: Boolean = false, val execution: JSONObject? = null,
    val workSteps: List<JSONObject> = emptyList(),
    val contextUsage:JSONObject?=null, val speedMode:String="normal", val androidQaPreview:AndroidQaPreview?=null,
    val attachments: List<String> = emptyList(), val mediaFrames:List<JSONObject> = emptyList(), val preparingMedia:Boolean=false, val files: List<JSONObject> = emptyList(),
    val jobs: List<JSONObject> = emptyList(), val memory: List<JSONObject> = emptyList(),
    val schedules: List<JSONObject> = emptyList(), val tools: List<JSONObject> = emptyList(),
    val settings: JSONObject = JSONObject(), val integrations: JSONObject = JSONObject(),
    val storage: JSONObject = JSONObject(), val training: JSONObject = JSONObject(),
    val download: String = "", val notice: String? = null, val loading: Boolean = false,
    val theme: String = "Dunkel", val accent: String = "Mint", val autoIsolatedBuild:Boolean=true
)

private fun personalSetup(application: Application): JSONObject? = try {
    application.assets.open("connection.json").bufferedReader().use { JSONObject(it.readText()) }
} catch (_: Exception) { null }

class AppModel internal constructor(
    application: Application,
    private val recovery: DeviceBackup,
    private val bootstrap: JSONObject?
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, DeviceRecovery(application), personalSetup(application))
    private val vault = Vault(application)
    private val installPrefs = application.getSharedPreferences("installation", Context.MODE_PRIVATE)
    private var restoring by mutableStateOf(false)
    private var refusedBootstrap = false
    private var nextPairAttempt = 0L
    private var recoverySavedFor by mutableStateOf<Connection?>(null)
    private var legacyDevice: Api? = null
    private var legacyMaster: Api? = null
    private var restoreJob: Job? = null
    private var recoveryJob: Job? = null
    private var restoreAttempts = 0
    private var retryRestoreAt = 0L
    private var renewAt = 0L
    private var retrySaveAt = 0L
    var connection by mutableStateOf(vault.load()); private set
    private var api: Api? = null
    private var connectionJob:Job?=null
    private var healthJob:Job?=null
    private var networkRegistered=false
    private var foreground=false
    private var lastConnectAttempt=0L
    private val connectivity=application.getSystemService(ConnectivityManager::class.java)
    private var reconnectFailures = 0
    private var networkChange: Job? = null
    private fun networkChanged() {
        viewModelScope.launch {
            networkChange?.cancel()
            networkChange = launch {
                delay(550)
                if (foreground && !state.streaming && !state.sandboxBusy && !state.preparingMedia && !state.loading) {
                    reconnectFailures = 0
                    lastConnectAttempt = 0
                    if (state.connected) checkConnectionHealth() else connectAutomatically(true)
                }
            }
        }
    }
    private val networkCallback=object:ConnectivityManager.NetworkCallback(){
        override fun onAvailable(network:Network) = networkChanged()
        override fun onLost(network:Network) = networkChanged()
    }
    val connectionLocked: Boolean get() = connection.token.isNotBlank()
    val recoveryVerified: Boolean get() = connectionLocked && recoverySavedFor == connection
    val automaticPairingAvailable: Boolean get() = bootstrap != null || restoring
    val remoteAccessPrepared:Boolean get()=bootstrap?.optString("remoteAccess")=="tailscale"
    val remoteSetupPending:Boolean get()=remoteAccessPrepared&&bootstrap?.optBoolean("remoteConfigured",false)!=true
    private fun bootstrapUrls():List<String> = bootstrap?.let{setup->setup.optJSONArray("urls")?.let{a->(0 until a.length()).map{a.getString(it)}}?:listOf(setup.optString("url"))}?:emptyList()
    private fun vpnActive():Boolean=try{connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true}catch(_:Exception){false}
    fun networkResume(){
        if (!foreground && !connectionLocked) retryRestoreAt = 0L
        foreground=true
        if(!networkRegistered)try{connectivity.registerDefaultNetworkCallback(networkCallback);networkRegistered=true}catch(_:Exception){}
        if(state.connected)viewModelScope.launch{if(!state.preparingMedia&&!state.streaming)checkConnectionHealth()}else connectAutomatically(true)
        healthJob?.cancel()
        healthJob=viewModelScope.launch{while(true){delay(if(state.connected)20_000L else ConnectionPolicy.retryDelay(reconnectFailures));if(!state.loading&&!state.streaming&&!state.sandboxBusy&&!state.preparingMedia){
            if(state.connected)checkConnectionHealth()
            else connectAutomatically(true)
        }}}
    }
    private suspend fun checkConnectionHealth(){
        val observed=api?:return
        try {
            val health = observed.json("/health") as JSONObject
            if (api === observed) {
                state = state.copy(status=if (health.optBoolean("ollama")) "Backend & Ollama bereit" else "Backend bereit · Ollama offline")
                rememberAuthenticatedDevice(connection, health)
                resumePendingResponse()
            }
        }
        catch(e:CancellationException){throw e}
        catch(_:Exception){if(api===observed && !state.streaming && !state.sandboxBusy && !state.loading){state=state.copy(connected=false,status="Verbindung unterbrochen");lastConnectAttempt=0;connectAutomatically(true)}}
    }
    fun networkPause(){foreground=false;healthJob?.cancel();networkChange?.cancel();if(networkRegistered){try{connectivity.unregisterNetworkCallback(networkCallback)}catch(_:Exception){};networkRegistered=false}}
    private val prefs = application.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var state by mutableStateOf(AppState(theme = prefs.getString("theme", "Dunkel") ?: "Dunkel", accent = prefs.getString("accent", "Mint") ?: "Mint",autoIsolatedBuild=prefs.getBoolean("autoIsolatedBuild",true))); private set
    fun automaticBuild(enabled:Boolean){prefs.edit().putBoolean("autoIsolatedBuild",enabled).apply();state=state.copy(autoIsolatedBuild=enabled)}
    private val cache = AtomicFile(File(application.filesDir, "chat-cache.json"))
    private val cachedChats = mutableMapOf<String, JSONObject>()
    private val responsePrefs=application.getSharedPreferences("pending_response",Context.MODE_PRIVATE)
    private var pendingResponse=PendingResponse.parse(responsePrefs.getString("value","")?:"")
    private fun rememberResponse(p:PendingResponse){pendingResponse=p;responsePrefs.edit().putString("value",p.json().toString()).commit()}
    private fun finishResponse(p:PendingResponse){if(pendingResponse?.requestId==p.requestId){pendingResponse=null;responsePrefs.edit().remove("value").commit()}}
    init {
        try { val a = JSONArray(cache.openRead().use { String(it.readBytes(), Charsets.UTF_8) }); a.objects().forEach { cachedChats[it.getString("id")] = it }
            state = state.copy(chats = cachedChats.values.map(Chat::fromJson))
        } catch (_: Exception) { }
        if (connectionLocked) connectAutomatically(true) else restoreConnection()
    }

    private fun restoreConnection() {
        if (restoreJob?.isActive == true || connectionLocked || connectionJob?.isActive == true ||
                SystemClock.elapsedRealtime() < retryRestoreAt) return
        val first = restoreAttempts == 0
        retryRestoreAt = SystemClock.elapsedRealtime() + ConnectionPolicy.retryDelay(restoreAttempts)
        restoreAttempts = (restoreAttempts + 1).coerceAtMost(3)
        // Only the first lookup owns the UI. Transient Play Services failures
        // can be retried without hiding manual setup or resetting an active form.
        if (first) {
            restoring = true
            state = state.copy(loading=true, status=ui("Verbindung wird wiederhergestellt …"))
        }
        restoreJob = viewModelScope.launch {
            try {
                val restored = recovery.restore()
                if (restored != null && !connectionLocked && connectionJob?.isActive != true) {
                    // Preserve a restored binding through temporary outages. A different server
                    // or a new installation code may never replace it automatically.
                    vault.save(restored)
                    connection = restored
                    recoverySavedFor = restored
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice(ui("Verbindung konnte nicht gespeichert werden"))
            } finally {
                if (first) {
                    restoring = false
                    state = state.copy(loading=false,status=ui("Nicht verbunden"))
                }
            }
            if (!state.connected && (connectionLocked || (bootstrap != null && !refusedBootstrap))) {
                lastConnectAttempt = 0L
                connectAutomatically(true)
            }
        }
    }
    // Called after authenticating on the pinned server. Never infer the token type
    // from a locally generated installation ID or persist a manually entered master key.
    private fun rememberAuthenticatedDevice(c: Connection, health: JSONObject, exchanged: Boolean = false) {
        val active = api ?: return
        val now = SystemClock.elapsedRealtime()
        val renew = health.optBoolean("pairedDevice") && now >= renewAt
        val confirmed = RecoveryRecord.canSave(health, exchanged)
        val legacy = !confirmed && legacyMaster !== active && RecoveryRecord.legacyProbe(health)
        val save = (confirmed || legacy) && recoverySavedFor != c && now >= retrySaveAt &&
            c.fingerprint.matches(Regex("[a-fA-F0-9]{64}"))
        if ((!save && !renew) || recoveryJob?.isActive == true || !c.url.startsWith("https://")) return
        recoveryJob = viewModelScope.launch {
            if (save) {
                retrySaveAt = now + 60_000L
                if (legacy && legacyDevice !== active) {
                    try {
                        active.json("/pairing/devices")
                        if (api === active) legacyMaster = active
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: ApiFailure) {
                        if (api === active && RecoveryRecord.legacyDevice(e)) legacyDevice = active
                    } catch (_: Exception) {
                        // A timeout or an unexpected response never authorizes backup.
                    }
                }
                if (confirmed || (legacy && legacyDevice === active)) {
                    // Play Services can still be starting just after installation.
                    // Retry in the background without delaying the chat or issuing a second grant.
                    for (attempt in 0..1) {
                        if (api !== active || connection != c) break
                        if (recovery.save(c)) {
                            if (api === active && connection == c) recoverySavedFor = c
                            break
                        }
                        if (attempt == 0) delay(1500L)
                    }
                }
            }
            if (renew && api === active) {
                renewAt = now + 300_000L
                try {
                    active.json("/pairing/renew","POST",JSONObject())
                    if (api === active) renewAt = now + 86_400_000L
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A missed lease refresh must not interrupt an active chat.
                }
            }
        }
    }
    fun notice(text: String?) { state = state.copy(notice = text) }
    fun input(text: String) { state = state.copy(input = text) }
    fun page(page: String) { if (page != "Chat") chatSelection++; state = state.copy(page = page); when(page) {
        "Setup", "Einstellungen" -> if(state.connected) action { val saved=client().json("/settings") as JSONObject;state=state.copy(settings=saved,model=saved.optString("model")) }
        "Modelle" -> refreshModels(); "Dateien", "Studio" -> refreshFiles(); "Work" -> refreshJobs(); "Memory" -> refreshMemory();
        "Speicher", "Speicher-Dateien", "Speicher-Bilder" -> refreshStorage(); "Training" -> refreshTraining();
        "Tools" -> refreshTools(); "Zeitpläne" -> refreshSchedules(); "Outlook" -> refreshIntegrations()
    } }
    fun appearance(theme: String, accent: String) { prefs.edit().putString("theme", theme).putString("accent", accent).apply(); state = state.copy(theme = theme, accent = accent) }
    private fun client(): Api = api ?: error(ui("Zuerst in den Einstellungen mit deinem Backend verbinden"))
    private fun action(block: suspend () -> Unit) { viewModelScope.launch { try { block() } catch (e: CancellationException) { throw e } catch(e: Exception) { if(e is ResponsePending||e is java.net.SocketException||e is java.net.SocketTimeoutException||e is java.net.UnknownHostException){state=state.copy(connected=false,status="Verbindung wird wiederhergestellt");notice(if(e is ResponsePending)e.message else ui("Verbindung unterbrochen. Bitte Laptop und Tailscale-Verbindung prüfen."))}else notice(e.message ?: ui("Unbekannter Fehler")) } } }
    private fun launchConnection(quiet:Boolean=false,block:suspend()->Unit){
        if(connectionJob?.isActive==true||state.streaming||state.sandboxBusy||state.preparingMedia)return
        connectionJob=viewModelScope.launch{
            try{block()}catch(e:CancellationException){throw e}catch(e:Exception){
                reconnectFailures = (reconnectFailures + 1).coerceAtMost(3)
                val text=when(e){is ApiFailure->e.message?:ui("Backend-Anfrage abgelehnt");is javax.net.ssl.SSLException->ui("Backend-Zertifikat konnte nicht bestätigt werden. Verbindungsdaten prüfen.");is java.io.IOException->ConnectionPolicy.unavailable(remoteAccessPrepared);else->e.message?:ui("Verbindung fehlgeschlagen")}
                val networkFailure=e is java.io.IOException&&e !is ApiFailure&&e !is javax.net.ssl.SSLException
                state=state.copy(connected=false,status=if(remoteSetupPending&&networkFailure)ui("Fernzugriff am Laptop noch einrichten") else text)
                if(!quiet)notice(text)
            }finally{state=state.copy(loading=false)}
        }
    }
    fun connect(c:Connection) {
        if (connectionLocked || automaticPairingAvailable) return
        launchConnection { connectNow(c,true) }
    }
    fun pairFromQr(value: String) {
        if (restoring) return
        if (state.connected) return
        val setup = try { ConnectionPolicy.readPairing(value, connection) }
        catch (_:Exception) { notice(ui("QR-Code ungültig, abgelaufen oder von einem anderen Laptop.")); return }
        val urls = setup.getJSONArray("urls")
        val ordered = ConnectionPolicy.routes("", emptyList(), (0 until urls.length()).map { urls.getString(it) },
            "", setup.getString("fingerprint"), vpnActive())
        // Returning from the camera can trigger an automatic connection check.
        viewModelScope.launch {
            connectionJob?.join()
            if (!state.connected && !state.streaming && !state.sandboxBusy && !state.preparingMedia) {
                val checked = runCatching { ConnectionPolicy.readPairing(value, connection) }.getOrNull()
                if (checked == null) { notice(ui("QR-Code ist nicht mehr gültig.")); return@launch }
                launchConnection { pairNow(ordered,checked) }
            }
        }
    }
    fun connectAutomatically(quiet:Boolean=false){
        if(quiet&&lastConnectAttempt!=0L&&SystemClock.elapsedRealtime()-lastConnectAttempt<ConnectionPolicy.retryDelay(reconnectFailures))return
        if(connectionJob?.isActive==true||state.streaming||state.sandboxBusy)return
        if (restoring) return
        if (!connectionLocked && (refusedBootstrap || SystemClock.elapsedRealtime() < nextPairAttempt ||
                (connection.url.isBlank() && bootstrap == null))) {
            if (foreground && !state.loading) restoreConnection()
            return
        }
        lastConnectAttempt=SystemClock.elapsedRealtime()
        launchConnection(quiet){
            state=state.copy(loading=true,status="Verbindung wird geprüft …")
            val candidates=ConnectionPolicy.routes(connection.url,connection.urls,bootstrapUrls(),connection.fingerprint,bootstrap?.optString("fingerprint")?:"",vpnActive())
            require(candidates.isNotEmpty()){ui("Keine gültige Backend-Adresse vorhanden")}
            if(connection.token.isBlank())pairNow(candidates)
            else{
                var failure:Exception?=null;var success=false
                for(url in candidates)try{connectNow(connection.copy(url=url,urls=candidates),true);success=true;break}catch(e:CancellationException){throw e}catch(e:Exception){failure=e}
                if(!success)throw(failure?:java.io.IOException(ui("Laptop nicht erreichbar")))
            }
        }
    }
    private suspend fun connectNow(c:Connection,save:Boolean, exchanged:Boolean=false) {
        state=state.copy(loading=true,status="Verbinde …");var candidate:Api?=null
        try {
            candidate=Api(c)
            val health=candidate.json("/health") as JSONObject;val settings=candidate.json("/settings") as JSONObject
            val changedServer=connection.url!=c.url&&(connection.fingerprint.isBlank()||!connection.fingerprint.equals(c.fingerprint,true))
            if(save && connection!=c)vault.save(c)
            reconnectFailures = 0
            api?.retire();api=candidate;candidate=null;connection=c
            legacyDevice=null;legacyMaster=null
            rememberAuthenticatedDevice(c,health,exchanged)
            if(changedServer){cachedChats.clear();cache.delete();state=state.copy(chats=emptyList(),chatId=null,messages=emptyList())}
            state=state.copy(connected=true,settings=settings,model=settings.optString("model"),status=if(health.optBoolean("ollama"))"Backend & Ollama bereit" else "Backend bereit · Ollama offline")
            // The chat and accepted jobs are available immediately. Optional model and
            // storage requests should never block sending or trigger a second pairing.
            val active = api
            resumePendingResponse()
            viewModelScope.launch {
                try { withTimeoutOrNull(12_000) {
                    val chats = (active?.json("/chats") as? JSONArray)?.objects()?.mapNotNull { item ->
                        item.nonEmptyText("id")?.let { Chat.fromJson(item) }
                    }
                    if (chats!=null && api===active) state=state.copy(chats=chats)
                } } catch (e:CancellationException) { throw e } catch (_:Exception) {}
            }
            viewModelScope.launch {
                try { withTimeoutOrNull(15_000) {
                    val models = (active?.json("/models") as? JSONObject)?.optJSONArray("models")?.objects()
                    if (models!=null && api===active) {
                        val selected = state.model.ifBlank { models.firstOrNull()?.optString("name").orEmpty() }
                        state=state.copy(models=models,model=selected)
                    }
                } } catch (e:CancellationException) { throw e } catch (_:Exception) {}
            }
            viewModelScope.launch {
                try { withTimeoutOrNull(15_000) {
                    if(api===active)refreshStorageNow()
                    if(api===active)refreshTrainingNow()
                } } catch (e:CancellationException) { throw e } catch (_:Exception) {}
            }
        }catch(e:Exception){state=state.copy(connected=false,status="Verbindung fehlgeschlagen");throw e}
        finally{candidate?.close();state=state.copy(loading=false)}
    }
    fun pairAutomatically()=connectAutomatically()
    private suspend fun pairNow(urls:List<String>,setup:JSONObject=bootstrap?:error(ui("Keine persönliche Kopplung vorhanden"))) {
        state=state.copy(loading=true,status="Dein Laptop wird sicher gekoppelt …")
        val installation=installPrefs.getString("id",null)?:UUID.randomUUID().toString().also{installPrefs.edit().putString("id",it).commit()}
        var failure: Exception? = null
        for (url in urls) {
            val temporary = Api(Connection(url, setup.getString("code"), setup.getString("fingerprint")))
            val paired = try {
                temporary.json("/pair", "POST", JSONObject().put("code", setup.getString("code"))
                    .put("installationId", installation)
                    .put("deviceName", (Build.MANUFACTURER+" "+Build.MODEL).take(80))) as JSONObject
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiFailure) {
                if (e.status in 400..499) {
                    // An already used grant cannot be exchanged by a new installation.
                    // Let late Play Services data recover the session, even in a personal build.
                    if (setup === bootstrap) {
                        refusedBootstrap = e.status == 403 &&
                            (e.message.orEmpty().contains("bereits von einer anderen Installation") ||
                             e.message.orEmpty().contains("Kopplung ist abgelaufen"))
                        nextPairAttempt = SystemClock.elapsedRealtime() + 60_000L
                    }
                    throw e
                }
                failure = e
                continue
            } catch (e: java.io.IOException) {
                failure = e
                continue
            } finally { temporary.close() }
            val device = Connection(url, paired.getString("token"), setup.getString("fingerprint"), urls)
            require(device.token.matches(Regex("[a-zA-Z0-9_-]{43}"))) { ui("Backend-Anfrage abgelehnt") }
            // The one-time exchange succeeded. Retry only reads if the network drops
            // before /settings. Keep an existing binding until replacement is verified.
            if (!connectionLocked) {
                vault.save(device)
                connection = device
            }
            connectNow(device, true, exchanged=true)
            return
        }
        throw failure ?: java.io.IOException(ui("Laptop nicht erreichbar"))
    }
    fun selectModel(model: String) { if(!state.streaming)state=state.copy(generationProfile="",generation=null);saveSettings(JSONObject().put("model", model)) }
    fun saveSettings(j: JSONObject) = action { val saved = client().json("/settings", "PUT", j) as JSONObject; state = state.copy(settings = saved, model = saved.optString("model")); notice(ui("Einstellungen gespeichert")) }
    private suspend fun refreshChatsNow() {
        val chats = client().json("/chats") as JSONArray
        state = state.copy(chats = chats.objects().map(Chat::fromJson))
    }
    fun refreshChats() = action { refreshChatsNow() }
    private var chatSelection = 0L
    fun newChat() { if (state.streaming || state.sandboxBusy || state.preparingMedia) { notice(ui("Laufenden Auftrag zuerst beenden")); return }; chatSelection++; state = state.copy(chatId = null, contextUsage=null, messages = emptyList(), input = "", partial = "", activity = "",generationProfile="",generation=null, attachments = emptyList(), mediaFrames=emptyList(), page = "Chat", editIndex = -1) }
    private fun showChat(chat: JSONObject) {
        val id = chat.nonEmptyText("id") ?: return
        state = state.copy(chatId=id, contextUsage=chat.optJSONObject("contextUsage"), messages=chat.chatMessages(),
            page="Chat",partial="",activity="",workSteps=emptyList(),generationProfile="",generation=null,editIndex=-1)
    }
    fun openChat(id: String) {
        if (state.streaming || state.sandboxBusy || state.preparingMedia) { notice(ui("Laufenden Auftrag zuerst beenden")); return }
        val selection = ++chatSelection
        val cached = cachedChats[id]
        if (cached != null) showChat(cached)
        if (!state.connected) {
            if (cached == null) notice(ui("Chat ist offline nicht verfügbar"))
            connectAutomatically(true)
            return
        }
        val current = api ?: return
        action {
            val chat = current.json("/chats/$id") as JSONObject
            if (current !== api || chat.nonEmptyText("id") != id || chat.optJSONArray("messages") == null) return@action
            if (selection != chatSelection || state.streaming || state.sandboxBusy || state.editIndex >= 0) return@action
            showChat(chat)
            cacheChat(chat)
        }
    }
    private fun cacheChat(chat: JSONObject) {
        val safe = JSONObject(chat.toString()); safe.optJSONArray("messages")?.let { a -> repeat(a.length()) { a.optJSONObject(it)?.remove("images") } }
        cachedChats[chat.getString("id")] = safe
        try { val stream = cache.startWrite(); try { stream.write(JSONArray(cachedChats.values.toList()).toString().toByteArray()); cache.finishWrite(stream) } catch (e: Exception) { cache.failWrite(stream); throw e } } catch (_: Exception) { notice(ui("Offline-Cache konnte nicht gespeichert werden")) }
    }
    fun rename(chat: Chat, title: String) = action { client().json("/chats/${chat.id}", "PUT", JSONObject().put("title", title)); cachedChats[chat.id]?.put("title", title); refreshChatsNow() }
    fun pin(chat: Chat) = action { client().json("/chats/${chat.id}", "PUT", JSONObject().put("pinned", !chat.pinned)); refreshChatsNow() }
    fun delete(chat: Chat) = action { if (state.streaming) error(ui("Antwort zuerst abbrechen")); client().json("/chats/${chat.id}", "DELETE"); cachedChats.remove(chat.id); if (state.chatId == chat.id) newChat(); refreshChatsNow(); persistCache() }
    private fun persistCache() { try { val out=cache.startWrite(); try { out.write(JSONArray(cachedChats.values.toList()).toString().toByteArray());cache.finishWrite(out) } catch(e:Exception){cache.failWrite(out)} } catch(_:Exception){} }
    fun edit(index: Int) { if(!state.streaming&&!state.preparingMedia&&state.messages.getOrNull(index)?.role=="user"){val m=state.messages[index];state=state.copy(input=m.content,editIndex=index,attachments=m.imageFiles,mediaFrames=m.mediaFrames)} }
    fun cancelEdit() { state = state.copy(editIndex = -1, input = "") }
    fun effort(level:String){ if(level !in listOf("light","medium","high","ultra")||state.settings.optString("reasoningLevel","medium")==level)return;state=state.copy(settings=JSONObject(state.settings.toString()).put("reasoningLevel",level));saveSettings(JSONObject().put("reasoningLevel",level)) }
    fun speed(mode:String){state=state.copy(speedMode=mode);notice(if(mode=="normal")ui("Standard angewendet") else ui("Schnellprojektmodus angewendet · nur nächster Auftrag"))}
    fun send(regenerate: Boolean = false) {
        chatSelection++
        if(state.loading||connectionJob?.isActive==true){notice(ui("Verbindung wird gerade aufgebaut. Bitte kurz warten."));return}
        if (state.streaming || state.sandboxBusy || state.preparingMedia || (!regenerate && state.input.isBlank())) return
        val command=if(regenerate)ChatCommand(state.input,state.speedMode)else parseChatCommand(state.input,state.speedMode)
        command.notice?.let{notice(it)};state=state.copy(speedMode=command.mode)
        if(!regenerate&&command.text.isBlank()){state=state.copy(input="");return}
        val text = command.text; val generationRequest=mediaCommand(text); val effort=state.settings.optString("reasoningLevel","medium"); val attachments = state.attachments; val frames=state.mediaFrames; val edit = state.editIndex
        if(generationRequest!=null&&(attachments.isNotEmpty()||frames.isNotEmpty())){notice(ui("Bild- und Videobefehle verwenden derzeit eine Textbeschreibung. Anhänge zuerst entfernen."));return}
        action {
            val api = client(); if (state.model.isBlank()&&generationRequest==null) error(ui("Zuerst im Model Hub ein installiertes Modell auswählen"))
            val id = state.chatId ?: (api.json("/chats", "POST", JSONObject()) as JSONObject).getString("id")
            state = state.copy(chatId = id, streaming = true, partial = "", activity = "", generationProfile=generationRequest?.profile?:"",generation=null, execution = null, input = "", editIndex = -1, attachments = emptyList(), mediaFrames=emptyList())
            if (!regenerate) { val prior = if (edit >= 0) state.messages.take(edit) else state.messages; state = state.copy(messages = prior + Message("user", text)) }
            else state = state.copy(messages = state.messages.dropLastWhile { it.role != "user" })
            var streamError: String? = null
            var requestFailed = false
            try {
                val body = JSONObject().put("content", text).put("model", state.model).put("reasoningLevel",effort).put("speedMode",command.mode).put("regenerate", regenerate).put("editIndex", edit).put("attachments", JSONArray(attachments)).put("mediaFrames",JSONArray(frames))
                if(PhoneControlState.active)body.put("deviceSession",PhoneControlState.sessionId)
                var reply:JSONObject?=null
                streamError = consumeStream("/chats/$id/message",body,onMessage={reply=it})
                if(streamError==null)streamError=runAutomaticBuilds(id,reply)
                streamError?.let { notice(it) }
            } catch (e: Exception) { requestFailed=pendingResponse==null&&!(e is ApiFailure&&e.status==409); throw e } finally {
                state = state.copy(streaming = false, responseRecovering=false, sandboxBusy=false,execution=null,activity = "", generationProfile="",generation=null,speedMode="normal")
                try { val chat = api.json("/chats/$id") as JSONObject; showChat(chat); cacheChat(chat); refreshChatsNow() }
                catch (_: Exception) { if(state.partial.isNotBlank()) state=state.copy(messages=state.messages+Message("assistant",state.partial,state.model,"interrupted"),partial="");notice(ui("Verbindung unterbrochen. Chat später erneut öffnen.")) }
                if(requestFailed&&!regenerate&&state.input.isBlank())state=state.copy(input=text,attachments=attachments,mediaFrames=frames,editIndex=edit)
            }
        }
    }
    fun cancel() = action { state.chatId?.let { client().json("/chats/$it/cancel", "POST") } }
    suspend fun voiceTurn(text:String):String{
        check(!state.streaming&&!state.sandboxBusy&&!state.loading){ui("Laufenden Auftrag oder Verbindungsaufbau zuerst beenden")}
        val active=client();check(state.model.isNotBlank()){ui("Zuerst ein Modell auswählen")}
        val id=state.chatId?:(active.json("/chats","POST",JSONObject()) as JSONObject).getString("id")
        state=state.copy(chatId=id,streaming=true,partial="",activity="",messages=state.messages+Message("user",text))
        try{
            val body=JSONObject().put("content",text).put("model",state.model).put("voice",true)
            if(PhoneControlState.active)body.put("deviceSession",PhoneControlState.sessionId)
            var reply:JSONObject?=null
            consumeStream("/chats/$id/message",body,onMessage={reply=it})?.let{error(it)}
            runAutomaticBuilds(id,reply)?.let{error(it)}
            val chat=active.json("/chats/$id") as JSONObject;showChat(chat);cacheChat(chat);refreshChatsNow()
            return state.messages.lastOrNull{it.role=="assistant"}?.content?:error(ui("Keine bestätigte Antwort"))
        }finally{state=state.copy(streaming=false,responseRecovering=false,sandboxBusy=false,execution=null,partial="",activity="")}
    }
    fun repairSandbox(approvalId:String){
        if(state.streaming||state.sandboxBusy)return
        val approval=state.messages.flatMap{it.approvals}.firstOrNull{it.optString("id")==approvalId}?:return
        val inputs=approval.optJSONArray("inputFiles")?.let{a->(0 until a.length()).map{a.getString(it)}}?:emptyList()
        input(SandboxRepair.prompt(approval.optString("error"),approval.optString("script"),approval.optString("language"),inputs,approval.optJSONObject("recovery")?.toString()?:""));send()
    }
    private fun resumePendingResponse(){
        val pending=pendingResponse?:return
        if(!state.connected||state.streaming||state.sandboxBusy||state.preparingMedia)return
        state=state.copy(chatId=pending.chatId,streaming=true,responseRecovering=true,sandboxBusy=pending.path.endsWith("sandbox/stream"),activity="Auftrag wird wieder geladen …",page="Chat",partial="")
        action{
            try{
                cachedChats[pending.chatId]?.let{showChat(it)}
                var reply:JSONObject?=null
                val error=consumeStream(pending.path,JSONObject(),pending){reply=it}
                (error?:runAutomaticBuilds(pending.chatId,reply))?.let{notice(it)}
            }
            catch(e:ApiFailure){if(e.status==404&&state.input.isBlank())state=state.copy(input=pending.draft);throw e}
            finally{state=state.copy(streaming=false,responseRecovering=false,sandboxBusy=false,activity="");try{val chat=client().json("/chats/${pending.chatId}") as JSONObject;showChat(chat);cacheChat(chat)}catch(_:Exception){}}
        }
    }
    private suspend fun runAutomaticBuilds(chatId:String,initial:JSONObject?):String?{
        var reply=initial
        val started=mutableSetOf<String>()
        while(true){
            if(!state.autoIsolatedBuild)return null
            val approval=reply?.optJSONArray("approvals")?.objects()?.firstOrNull{
                it.nonEmptyText("id")!=null&&!it.has("error")&&it.optBoolean("managedBuild")&&it.optString("status")=="pending"&&
                    it.optString("runner") in setOf("container","windows_sandbox")
            }?:return null
            val id=approval.optString("id")
            val revision=approval.optString("sourceRevision",id)
            if(id.isBlank()||!started.add(revision))return null
            state=state.copy(sandboxBusy=true,partial="",activity="Isolierter APK-Build wird gestartet …",
                execution=JSONObject().put("phase","running").put("label","Isolierter APK-Build").put("script",approval.optString("script")))
            reply=null
            val requestId=UUID.nameUUIDFromBytes("adis-build:$chatId:$id".toByteArray(Charsets.UTF_8)).toString()
            val error=consumeStream("/chats/$chatId/sandbox/stream",JSONObject().put("approvalId",id).put("automatic",true).put("requestId",requestId),onMessage={reply=it})
            if(error!=null)return error
        }
    }
    private suspend fun consumeStream(path:String,body:JSONObject,resume:PendingResponse?=null,onMessage:(JSONObject)->Unit={}):String? {
        var error:String?=null;var completed=false;val buffer=StringBuilder();var lastFrame=0L
        val sandboxStream=path.endsWith("/sandbox/stream")
        if(!sandboxStream&&resume==null)state=state.copy(workSteps=emptyList(),contextUsage=null)
        if(sandboxStream)body.put("androidQaPreview",true)
        val operation=resume?:PendingResponse.from(path,body.optString("requestId").ifBlank{UUID.randomUUID().toString()})?.copy(draft=state.messages.lastOrNull{it.role=="user"}?.content?:"")
        if(operation!=null){body.put("requestId",operation.requestId);rememberResponse(operation)}
        val active=client()
        suspend fun flush(){if(buffer.isNotEmpty()){val delta=buffer.toString();buffer.setLength(0);withContext(Dispatchers.Main){state=state.copy(partial=state.partial+delta)}}}
        val receive:suspend(JSONObject)->Unit={event->
            if(event.optBoolean("reconnecting"))withContext(Dispatchers.Main){state=state.copy(responseRecovering=true,androidQaPreview=null,activity=event.optString("activity","Verbindung wird wiederhergestellt …"))}
            if(event.optBoolean("reconnected"))withContext(Dispatchers.Main){if(api===active){if(connection.url!=active.activeUrl()){connection=connection.copy(url=active.activeUrl());vault.save(connection)};state=state.copy(connected=true,responseRecovering=false,status="Backend verbunden",activity=event.optString("activity","Verbunden · KI arbeitet am Laptop weiter …"))}}
            if(event.has("delta")){buffer.append(event.getString("delta"));val now=SystemClock.uptimeMillis();if(now-lastFrame>=65){flush();lastFrame=now}}
            if(event.has("workStep")||event.has("generation")||event.has("activity")||event.has("execution")||event.has("memorySaved")||event.has("notice")||event.has("contextUsage"))withContext(Dispatchers.Main){
                event.optJSONObject("workStep")?.let { step ->
                    val id=step.optString("id")
                    if(id.isNotBlank())state=state.copy(workSteps=(state.workSteps.filterNot{it.optString("id")==id}+step).takeLast(16))
                }
                if(event.has("contextUsage"))state=state.copy(contextUsage=event.optJSONObject("contextUsage"))
                if(event.has("generation"))state=state.copy(generation=event.optJSONObject("generation"),generationProfile=event.optJSONObject("generation")?.optString("profile")?:state.generationProfile)
                if(event.has("activity"))state=state.copy(activity=event.getString("activity"))
                if(event.has("execution")){
                    val execution=event.getJSONObject("execution")
                    state=state.copy(execution=execution,activity=if(event.has("activity"))state.activity else "")
                }
                if(event.has("memorySaved"))notice(ui("Erinnerung gespeichert"))
                if(event.has("notice"))notice(event.getString("notice"))
            }
            if(sandboxStream)event.optJSONObject("androidQaPreview")?.let { frame ->
                val preview=withContext(Dispatchers.Default){AndroidQaPreview.decode(frame)}
                if(preview!=null)withContext(Dispatchers.Main){
                    if(state.streaming&&state.sandboxBusy&&state.chatId==operation?.chatId)
                        state=state.copy(androidQaPreview=preview)
                }
            }
            if(event.has("error"))error=event.getString("error")
            if(event.optBoolean("done")){
                completed=true
                event.optJSONObject("message")?.let(onMessage)
            }
        }
        try{if(resume!=null)active.resumeResponse(resume,receive)else active.stream(path,body,receive)}
        catch(e:ApiFailure){if(operation!=null&&e.status in listOf(400,404,409))finishResponse(operation);throw e}
        finally{
            if(sandboxStream)state=state.copy(androidQaPreview=null)
            if(operation!=null&&(completed||error!=null))finishResponse(operation)
        }
        flush()
        if(!completed&&error==null)throw java.io.IOException(ui("Die Antwort wurde unterbrochen. Bitte erneut verbinden."))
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
                state=state.copy(sandboxBusy=false,streaming=false,responseRecovering=false,execution=null,activity="")
                try{val chat=client().json("/chats/$id") as JSONObject;showChat(chat);cacheChat(chat);refreshChatsNow();refreshStorageNow()}
                catch(_:Exception){notice(ui("Ergebnis später über den Chat erneut laden."))}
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
        if(state.download.isNotBlank())error(ui("Ein Download läuft bereits"))
        state=state.copy(download=ui("Starte Download …"))
        try { client().stream("/models/pull",JSONObject().put("model",name)){e->
            if(e.has("error"))error(e.getString("error"))
            val total=e.optLong("total");val progress=if(total>0) " · ${e.optLong("completed")*100/total}%" else ""
            withContext(Dispatchers.Main){state=state.copy(download=e.optString("status")+progress)}
        };refreshModelsNow();notice(ui("Model Hub aktualisiert")) } finally{state=state.copy(download="")}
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
    fun deleteFile(name:String) = action {client().json("/files/$name","DELETE");refreshStorageNow();notice(ui("Datei gelöscht"))}
    fun zipFiles() = action {client().json("/files/zip","POST",JSONObject().put("name","export-${System.currentTimeMillis()}.zip").put("files",JSONArray(state.files.map{it.getString("name")})));refreshFiles()}
    fun upload(uri:Uri,attach:Boolean)=action{
        if(state.preparingMedia||state.streaming)error(ui("Anhang oder Antwort zuerst beenden"))
        state=state.copy(preparingMedia=true)
        try{
            val app=getApplication<Application>();val resolver=app.contentResolver
            var original="datei.txt";var length=-1L
            resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use{if(it.moveToFirst()){original=it.getString(0)?:original;if(!it.isNull(1))length=it.getLong(1)}}
            require(length<0||length<=TransferLimits.FILE_BYTES){ui("Maximal 920 MiB pro Datei")}
            val video=attach&&((resolver.getType(uri)?:"").startsWith("video/")||original.substringAfterLast('.').lowercase() in listOf("mp4","webm","mkv","mov","m4v","3gp"))
            if(video){
                require(state.mediaFrames.isEmpty()&&state.attachments.size<=2){ui("Ein Video und maximal zwei weitere Anhänge pro Nachricht.")}
                val sample=withContext(Dispatchers.IO){MediaSamples.video(app,uri)}
                val batch=UUID.randomUUID().toString().take(8);val names=mutableListOf<String>();val notes=mutableListOf<JSONObject>()
                sample.frames.forEachIndexed{index,frame->
                    val name="video-"+batch+"-f"+(index+1)+"-"+frame.timestampMs+"ms.jpg"
                    client().json("/files/upload","POST",JSONObject().put("name",name).put("base64",Base64.encodeToString(frame.bytes,Base64.NO_WRAP)))
                    names.add(name);notes.add(JSONObject().put("name",name).put("source",original.take(120)).put("timestampMs",frame.timestampMs).put("durationMs",sample.durationMs))
                }
                state=state.copy(attachments=state.attachments+names,mediaFrames=notes)
                refreshStorageNow();notice(ui("Video: ")+names.size+ui(" Einzelbilder zur Analyse, ohne Ton."))
            }else{
                require(!attach||state.attachments.size<6){ui("Maximal sechs Anhänge.")}
                val safe=original.replace(Regex("[^A-Za-z0-9._-]"),"_").replace("..","_").takeLast(80);val name=UUID.randomUUID().toString().take(8)+"-"+safe
                client().upload(name,app,uri,length)
                if(attach)state=state.copy(attachments=state.attachments+name)
                refreshStorageNow();notice(ui("Hochgeladen: ")+original)
            }
        }finally{state=state.copy(preparingMedia=false)}
    }
    fun removeAttachment(name:String){state=state.copy(attachments=state.attachments-name,mediaFrames=state.mediaFrames.filter{it.optString("name")!=name})}
    fun saveGeneratedMedia(name:String)=action { GeneratedMediaGallery.save(getApplication(),name){output->client().download("/files/$name",output)};notice(ui("In Galerie gespeichert")) }
    fun download(path:String,uri:Uri) = action {withContext(Dispatchers.IO){getApplication<Application>().contentResolver.openOutputStream(uri)?.use{client().download(path,it)}?:error(ui("Datei konnte nicht gespeichert werden"))};notice(ui("Datei gespeichert"))}
    fun readFile(name:String,ready:(String)->Unit) = action {ready(String(client().bytes("/files/$name"),Charsets.UTF_8))}
    fun startAgent(task:String) = action {client().json("/jobs","POST",JSONObject().put("task",task).put("model",state.model));refreshJobs();notice(ui("Auftrag angelegt"))}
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
    override fun onCleared(){networkPause();api?.close(force=true);super.onCleared()}
}
