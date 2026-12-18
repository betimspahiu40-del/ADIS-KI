package de.adis.ai

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.*
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

object PhoneControlState {
    var active by mutableStateOf(false);internal set
    var sessionId by mutableStateOf("");internal set
    var status by mutableStateOf(ui("Steuerung pausiert"));internal set
    var output by mutableStateOf("");internal set
    var pending by mutableStateOf<JSONObject?>(null);internal set
    var executing by mutableStateOf(false);internal set
    var taskRunning by mutableStateOf(false);internal set
}

/** Explicitly started, visible foreground session. No boot receiver or covert restart. */
class DeviceControlService:Service(){
    companion object {
        @Volatile private var running = java.lang.ref.WeakReference<DeviceControlService>(null)
        val instance: DeviceControlService? get() = running.get()
    
        fun start(context:Context){val i=Intent(context,DeviceControlService::class.java);context.startForegroundService(i)}
    }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var api:Api?=null;private var session="";private var last="";private var jobChat=""
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action=="STOP"){stopSession();return START_NOT_STICKY}
        if(instance===this&&PhoneControlState.active)return START_NOT_STICKY
        running=java.lang.ref.WeakReference(this)
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("phone-control",ui("Handy-Steuerung"),NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("control",true),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,1,Intent(this,DeviceControlService::class.java).setAction("STOP"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification=NotificationCompat.Builder(this,"phone-control").setSmallIcon(R.drawable.ic_adis).setContentTitle(ui("ADIS KI · Handy-Steuerung aktiv")).setContentText(ui("Jede Aktion im Overlay prüfen · maximal 30 Minuten")).setContentIntent(open).setOngoing(true).addAction(0,ui("Stopp"),stop).build()
        if(Build.VERSION.SDK_INT>=34)startForeground(508,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)else startForeground(508,notification)
        scope.launch {
            try{
                check(PhoneAccessibilityService.instance!=null){ui("Bedienungshilfe zuerst aktivieren.")}
                val connection=Vault(this@DeviceControlService).load();check(connection.token.isNotBlank()){ui("Zuerst mit dem Backend verbinden.")}
                api=Api(connection);session=UUID.randomUUID().toString()
                api!!.json("/device/session","POST",JSONObject().put("sessionId",session))
                PhoneControlState.sessionId=session;PhoneControlState.active=true;status(ui("Bereit · jede Aktion braucht Freigabe"))
                val deadline=System.currentTimeMillis()+30*60*1000
                while(isActive&&System.currentTimeMillis()<deadline){
                    try{
                        val reply=api!!.json("/device/session/$session/poll") as JSONObject
                        val command=reply.optJSONObject("command")
                        if(command!=null&&command.optString("id")!=last&&!PhoneControlState.executing){PhoneControlState.pending=command;status(ui("Aktion prüfen und erlauben"))}
                        else if(command==null&&!PhoneControlState.executing&&PhoneControlState.pending!=null){PhoneControlState.pending=null;status(ui("Aktion beendet oder abgebrochen"))}
                    }catch(e:CancellationException){throw e}catch(e:ApiFailure){if(e.status in listOf(401,403))throw e;status(ui("Verbindung wird erneut geprüft"))}
                    catch(_:Exception){status(ui("Laptop nicht erreichbar · warte auf Verbindung"))}
                    delay(1500)
                }
                stopSession()
            }catch(e:CancellationException){throw e}catch(e:Exception){PhoneControlState.output=e.message?:ui("Steuerung fehlgeschlagen");status(PhoneControlState.output);stopSession()}
        }
        return START_NOT_STICKY
    }
    private fun status(text:String){PhoneControlState.status=text;PhoneAccessibilityService.instance?.render()}
    fun approve(){
        val command=PhoneControlState.pending?:return;if(PhoneControlState.executing)return
        PhoneControlState.executing=true;status(ui("Freigegebene Aktion läuft …"))
        scope.launch{
            val result=try {
                val args=command.getJSONObject("arguments")
                when(args.getString("action")){
                    "apps"->PhoneApps.list(this@DeviceControlService)
                    "launch"->PhoneApps.launch(this@DeviceControlService,args.getString("target"),args.optString("via","app"))
                    "install_apk"->{val file=ApkInstaller.prepare(this@DeviceControlService,args.getString("target"));val access=PhoneAccessibilityService.instance?:error(ui("Bedienungshilfe wurde beendet"));access.startActivity(Intent(this@DeviceControlService,ApkInstallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("file",file.absolutePath));JSONObject().put("ok",true).put("output","Android-Installer geöffnet. Der Nutzer muss die Installation selbst bestätigen; noch kein Installationserfolg bestätigt.")}
                    "shizuku"->JSONObject(ShizukuControl.run(this@DeviceControlService,args.getString("text")))
                    "termux"->{val scripts=args.getJSONArray("scripts");TermuxControl.run(this@DeviceControlService,(0 until scripts.length()).map{scripts.getString(it)}){status(it)}}
                    else->(PhoneAccessibilityService.instance?:error(ui("Bedienungshilfe wurde beendet"))).execute(args)
                }
            }catch(e:CancellationException){throw e}catch(e:Exception){JSONObject().put("ok",false).put("output",e.message?:ui("Aktion fehlgeschlagen"))}
            deliver(command,result)
        }
    }
    fun decline(){val command=PhoneControlState.pending?:return;if(PhoneControlState.executing)return;scope.launch{deliver(command,JSONObject().put("ok",false).put("output","Vom Nutzer abgelehnt. Nicht erneut versuchen, sondern nachfragen."))}}
    private suspend fun deliver(command:JSONObject,result:JSONObject){
        last=command.getString("id");PhoneControlState.output=result.optString("output");PhoneControlState.pending=null
        try{api?.json("/device/session/$session/result","POST",result.put("commandId",last));status(if(result.optBoolean("ok"))ui("Aktion abgeschlossen") else ui("Aktion abgelehnt oder fehlgeschlagen"))}
        catch(e:Exception){if(e is CancellationException)throw e;status(ui("Ergebnis konnte nicht übertragen werden"))}
        finally{PhoneControlState.executing=false;PhoneAccessibilityService.instance?.render()}
    }
    fun task(text:String){
        if(!PhoneControlState.active||PhoneControlState.taskRunning||text.isBlank())return
        PhoneControlState.taskRunning=true
        scope.launch{
            try{
                val client=api?:error(ui("Nicht verbunden"));jobChat=(client.json("/chats","POST",JSONObject().put("title","Handy-Auftrag")) as JSONObject).getString("id")
                val answer=StringBuilder();var done=false;PhoneControlState.output="";status(ui("KI plant den Handy-Auftrag …"))
                client.stream("/chats/$jobChat/message",JSONObject().put("content",text.take(16000)).put("deviceSession",session)){event->withContext(Dispatchers.Main){
                    if(event.has("delta")){answer.append(event.getString("delta"));PhoneControlState.output=answer.toString().takeLast(12000);PhoneAccessibilityService.instance?.render()}
                    if(event.has("error"))error(event.getString("error"))
                    if(event.optBoolean("done")){done=true;status(ui("Handy-Auftrag abgeschlossen · Verlauf im Chat"))}
                }}
                check(done){ui("Keine bestätigte Abschlussmeldung vom Backend")}
            }catch(e:CancellationException){throw e}catch(e:Exception){PhoneControlState.output=e.message?:ui("Auftrag fehlgeschlagen");status(ui("Handy-Auftrag fehlgeschlagen"))}
            finally{jobChat="";PhoneControlState.taskRunning=false}
        }
    }
    fun stopSession(){stopSelf()}
    override fun onDestroy(){
        val client=api;val id=session;val chat=jobChat
        TermuxControl.cancel(this);scope.cancel();ShizukuControl.close()
        PhoneControlState.active=false;PhoneControlState.sessionId="";PhoneControlState.pending=null;PhoneControlState.executing=false;PhoneControlState.taskRunning=false
        if(PhoneControlState.status.startsWith(ui("Bereit"))||PhoneControlState.status.contains(ui("läuft"))||PhoneControlState.status.contains(ui("prüfen")))PhoneControlState.status=ui("Steuerung pausiert")
        PhoneAccessibilityService.instance?.render();if(instance===this)running.clear()
        CoroutineScope(Dispatchers.IO).launch{try{withTimeout(10000){if(id.isNotBlank())client?.json("/device/session/$id","DELETE");if(chat.isNotBlank())client?.json("/chats/$chat/cancel","POST")}}catch(_:Exception){}finally{client?.close()}}
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()
    }
}
