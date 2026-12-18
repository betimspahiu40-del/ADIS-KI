package de.adis.ai

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.delay

/** Resolves labels to real launcher components; model text is never a shell command. */
object PhoneApps {
    private data class App(val label:String,val pkg:String,val activity:String)
    private val protected=setOf("com.android.settings","com.android.permissioncontroller","com.google.android.permissioncontroller","com.samsung.android.permissioncontroller","com.android.packageinstaller","com.google.android.packageinstaller")
    private fun installed(context:Context):List<App> = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
        .map{App(it.loadLabel(context.packageManager).toString(),it.activityInfo.packageName,it.activityInfo.name)}.distinctBy{it.pkg}.filter{it.pkg !in protected}.sortedBy{it.label.lowercase(Locale.ROOT)}
    private fun normal(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD).replace(Regex("\\p{M}"),"").lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"),"")
    fun list(context:Context)=JSONObject().put("ok",true).put("output",JSONArray(installed(context).take(180).map{JSONObject().put("name",it.label).put("package",it.pkg)}).toString())
    suspend fun launch(context:Context,target:String,via:String):JSONObject {
        val apps=installed(context);val query=normal(target)
        val exact=apps.filter{it.pkg==target||normal(it.label)==query}
        val candidates=if(exact.isNotEmpty())exact else apps.filter{normal(it.label).contains(query)||normal(it.pkg).contains(query)}
        check(candidates.size==1){if(candidates.isEmpty())"App nicht gefunden: $target. Mit apps verfügbare Apps abfragen." else ui("Mehrere Apps passen: ")+candidates.joinToString{it.label+" ("+it.pkg+")"}}
        val app=candidates.single();check(app.pkg !in protected){ui("Systemfreigaben selbst öffnen.")}
        val component=app.pkg+"/"+app.activity
        val result=when(via){
            "shizuku"->JSONObject(ShizukuControl.run(context,"/system/bin/am start -W -n '$component'"))
            "termux"->{
                val launcher=context.packageManager.getLaunchIntentForPackage("com.termux")?:error(ui("Termux ist nicht installiert"))
                (PhoneAccessibilityService.instance?:error(ui("Bedienungshilfe fehlt"))).startActivity(launcher.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                delay(600)
                TermuxControl.run(context,listOf("adis_am=/data/data/com.termux/files/usr/bin/am; if [ ! -x \"\$adis_am\" ]; then printf '%s\\n' 'Termux-Appstarter fehlt: in Termux pkg install termux-am ausführen.' >&2; exit 127; fi; \"\$adis_am\" start --user 0 -W -n '$component'")){}
            }
            "app"->{context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(app.pkg,app.activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));JSONObject().put("ok",true).put("output","Start an Android übergeben: ${app.label} (${app.pkg}). Die sichtbare Oberfläche kann anschließend mit observe geprüft werden.")}
            else->error(ui("Unbekannter App-Startweg"))
        }
        if(Regex("(?i)Error:|Permission Denial|SecurityException|not allowed").containsMatchIn(result.optString("output")))result.put("ok",false)
        if(via=="termux"&&result.optBoolean("ok")){
            var visible=false
            for(attempt in 0 until 25){delay(200);if(PhoneAccessibilityService.instance?.foregroundPackage()==app.pkg){visible=true;break}}
            if(visible)result.put("output",result.optString("output")+"\nIm Vordergrund bestätigt: ${app.label} (${app.pkg}).")
            else result.put("ok",false).put("output",result.optString("output")+"\nAndroid hat die Ziel-App nicht in den Vordergrund gebracht. Den direkten App-Start oder Shizuku verwenden.")
        }
        return result.put("app",app.label).put("package",app.pkg).put("via",via)
    }
}
