package de.adis.ai

import android.app.PendingIntent
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object TermuxControl {
    const val PERMISSION="com.termux.permission.RUN_COMMAND"
    private val waiting=ConcurrentHashMap<String,CompletableDeferred<JSONObject>>()
    fun ready(context:Context)=context.checkSelfPermission(PERMISSION)==PackageManager.PERMISSION_GRANTED
    fun deliver(id:String,result:JSONObject){waiting.remove(id)?.complete(result)}
    fun cancel(context:Context){
        val ids=waiting.keys.toList();waiting.values.forEach{it.cancel()};waiting.clear()
        if(ids.isEmpty()||!ready(context))return
        val cleanup=ids.filter{it.matches(Regex("[a-f0-9-]{36}"))}.joinToString("\n"){id->
            "f=\"\$HOME/.cache/adis-ki/$id.pid\"; if [ -f \"\$f\" ]; then read -r p < \"\$f\"; case \"\$p\" in ''|*[!0-9]*) ;; *) kill -TERM -- -\"\$p\" 2>/dev/null; sleep 0.2; kill -KILL -- -\"\$p\" 2>/dev/null ;; esac; rm -f -- \"\$f\"; fi"
        }
        try{context.startService(Intent("com.termux.RUN_COMMAND").setClassName("com.termux","com.termux.app.RunCommandService").putExtra("com.termux.RUN_COMMAND_PATH","/data/data/com.termux/files/usr/bin/bash").putExtra("com.termux.RUN_COMMAND_ARGUMENTS",arrayOf("-lc",cleanup)).putExtra("com.termux.RUN_COMMAND_BACKGROUND",true))}catch(_:Exception){}
    }
    suspend fun run(context:Context,scripts:List<String>,progress:(String)->Unit):JSONObject {
        check(ready(context)){"Termux-Berechtigung fehlt. In Handy-Steuerung freigeben."}
        require(scripts.size in 1..8&&scripts.all{it.isNotBlank()&&it.length<=20000})
        val combined=StringBuilder()
        for((index,script) in scripts.withIndex()){
            currentCoroutineContext().ensureActive();progress("Termux-Skript ${index+1}/${scripts.size}")
            val id=UUID.randomUUID().toString();val deferred=CompletableDeferred<JSONObject>();waiting[id]=deferred
            val callback=Intent(context,TermuxResultReceiver::class.java).setAction(context.packageName+".TERMUX_RESULT").setData(Uri.parse("adiski://termux/$id"))
            val flags=PendingIntent.FLAG_ONE_SHOT or if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0
            val pending=PendingIntent.getBroadcast(context,0,callback,flags)
            val quoted="'"+script.replace("'","'\\''")+"'"
            val bounded="mkdir -p \"\$HOME/.cache/adis-ki\"; timeout -k 5s 120s bash -lc $quoted & adis_pid=\$!; printf '%s\\n' \"\$adis_pid\" > \"\$HOME/.cache/adis-ki/$id.pid\"; wait \"\$adis_pid\"; adis_exit=\$?; rm -f -- \"\$HOME/.cache/adis-ki/$id.pid\"; exit \"\$adis_exit\""
            val intent=Intent("com.termux.RUN_COMMAND").setClassName("com.termux","com.termux.app.RunCommandService")
                .putExtra("com.termux.RUN_COMMAND_PATH","/data/data/com.termux/files/usr/bin/bash")
                .putExtra("com.termux.RUN_COMMAND_ARGUMENTS",arrayOf("-lc",bounded))
                .putExtra("com.termux.RUN_COMMAND_WORKDIR","/data/data/com.termux/files/home")
                .putExtra("com.termux.RUN_COMMAND_BACKGROUND",true)
                .putExtra("com.termux.RUN_COMMAND_COMMAND_DESCRIPTION","ADIS KI · ausdrücklich freigegebenes Skript ${index+1}")
                .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT",pending)
            val result=try{context.startService(intent);withTimeout(140000){deferred.await()}}finally{waiting.remove(id);pending.cancel()}
            combined.append("\n--- Skript ${index+1} ---\n").append(result.optString("output").take(12000))
            if(!result.optBoolean("ok"))return JSONObject().put("ok",false).put("output",combined.toString().take(48000))
        }
        return JSONObject().put("ok",true).put("output",combined.toString().take(48000))
    }
}
class TermuxResultReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=context.packageName+".TERMUX_RESULT")return
        val id=intent.data?.lastPathSegment?:return;val result=intent.getBundleExtra("result")?:return
        val exit=result.getInt("exitCode",-1);val error=result.getInt("err",android.app.Activity.RESULT_OK)
        TermuxControl.deliver(id,JSONObject().put("ok",exit==0&&error==android.app.Activity.RESULT_OK).put("output",(result.getString("stdout","")+"\n"+result.getString("stderr","")+"\n"+result.getString("errmsg","")+"\nExit: $exit").take(48000)))
    }
}
