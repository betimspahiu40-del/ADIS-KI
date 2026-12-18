package de.adis.ai

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/** Instantiated only by Shizuku after its own permission grant. Never a normal exported service. */
class ControlShellService : IControlShell.Stub() {
    @Volatile private var process:Process?=null
    @Volatile private var group=0
    private fun killGroup(){val id=group;if(id>1)try{android.system.Os.kill(-id,android.system.OsConstants.SIGKILL)}catch(_:Exception){}}
    override fun run(script:String,timeoutSeconds:Int):String {
        require(script.isNotBlank()&&script.length<=20000)
        val limit=timeoutSeconds.coerceIn(1,120)
        check(java.io.File("/system/bin/setsid").canExecute()&&java.io.File("/system/bin/timeout").canExecute()){ui("Android stellt keinen begrenzten Shell-Runner bereit.")}
        val wrapper="echo ADIS_GROUP:"+'$'+'$'+"; exec /system/bin/timeout -k 5 $limit /system/bin/sh -c \""+'$'+"1\""
        val p=ProcessBuilder("/system/bin/setsid","/system/bin/sh","-c",wrapper,"adis-shell",script).redirectErrorStream(true).start();process=p
        val output=StringBuilder();val stream=p.inputStream.bufferedReader(Charsets.UTF_8)
        val prefix=stream.readLine()?:"";group=prefix.removePrefix("ADIS_GROUP:").toIntOrNull()?:0
        if(group<=1){p.destroyForcibly();error(ui("Shell-Prozessgruppe konnte nicht geprüft werden"))}
        val reader=Thread{try{stream.use{input->val buffer=CharArray(4096);while(true){val n=input.read(buffer);if(n<0)break;synchronized(output){val remaining=48000-output.length;if(remaining>0)output.append(buffer,0,minOf(n,remaining))}}}}catch(_:Exception){}}.apply{start()}
        return try {
            val ended=p.waitFor((limit+6).toLong(),TimeUnit.SECONDS)
            if(!ended){killGroup();p.destroyForcibly()};reader.join(1500)
            JSONObject().put("ok",ended&&p.exitValue()==0).put("output",synchronized(output){output.toString()}+if(ended)"\nExit: ${p.exitValue()}" else "\nZeitlimit erreicht").toString()
        }finally{killGroup();if(p.isAlive)p.destroyForcibly();group=0;process=null}
    }
    override fun destroy(){killGroup();process?.destroyForcibly();kotlin.system.exitProcess(0)}
}
