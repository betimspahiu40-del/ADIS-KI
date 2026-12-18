package de.adis.ai

import android.Manifest
import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

class HiddenTapGate {
    private var count=0;private var last=0L
    fun tap(now:Long):Boolean{if(now-last>2500||now<last)count=0;last=now;count++;if(count==5){count=0;return true};return false}
}
fun openPhoneAccessibility(context:Context){
    try{context.startActivity(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME,ComponentName(context,PhoneAccessibilityService::class.java)))}
    catch(_:Exception){context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}
}
@Composable fun PhoneControlScreen(model:AppModel){
    val context=LocalContext.current;val prefs=remember{context.getSharedPreferences("phone-control",Context.MODE_PRIVATE)}
    var consent by remember{mutableStateOf(!prefs.getBoolean("disclosure-v1",false))}
    var tick by remember{mutableIntStateOf(0)};LaunchedEffect(Unit){while(true){delay(1000);tick++}}
    val accessible=remember(tick){PhoneAccessibilityService.instance!=null};val shizuku=remember(tick){ShizukuControl.ready()}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(!granted)model.notice(ui("Berechtigung bitte in den Android-App-Einstellungen prüfen."))}
    var task by remember{mutableStateOf("")}
    PageColumn {
        PageTitle(ui("Dein Handy"),ui("Du gibst die Kontrolle."),ui("Ein verschiebbares Overlay zeigt jede Aktion. Du entscheidest vor der Ausführung."))
        Panel{
            Text(ui("Bedienungshilfe"),fontWeight=FontWeight.SemiBold)
            Text(if(accessible)ui("Verbunden · Overlay links am Bildschirm") else ui("Noch nicht aktiviert"),fontSize=13.sp)
            Text(ui("Nach deiner Freigabe kann ADIS sichtbare Texte und Bildschirmbilder an dein eigenes Laptop-Backend senden, tippen, wischen und Text einsetzen. Keine automatische Bildschirmaufzeichnung."),fontSize=12.sp)
            OutlinedButton(onClick={consent=true}){Text(ui("Bedienungshilfe einrichten"))}
        }
        Panel {
            Text("Shizuku & Termux",fontWeight=FontWeight.SemiBold)
            Text(if(shizuku)ui("Shizuku verbunden") else ui("Shizuku noch nicht freigegeben"),fontSize=13.sp)
            Button(onClick={try{ShizukuControl.request()}catch(e:Exception){model.notice(e.message?:ui("Shizuku zuerst starten"));context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(context::startActivity)}}){Text(ui("Mit Shizuku verbinden"))}
            Text(ui("Shizuku führt nur einzeln freigegebene Shellskripte aus. Berechtigungen und Installationsdialoge bestätigst du selbst."),fontSize=12.sp)
            OutlinedButton(onClick={permission.launch(TermuxControl.PERMISSION)}){Text(ui("Termux-Skripte erlauben"))}
            Text(ui("Termux muss eingerichtet sein und allow-external-apps=true erlauben. Bis acht Bash-Skripte laufen nacheinander, je maximal zwei Minuten; bei Fehlern stoppt die Reihe."),fontSize=12.sp)
            TextButton(onClick={try{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent")))}catch(_:Exception){}}){Text(ui("Termux-Einrichtung öffnen"))}
        }
        Panel {
            Text(ui("Sichtbare Hintergrund-Sitzung"),fontWeight=FontWeight.SemiBold)
            Text(PhoneControlState.status,fontSize=13.sp)
            Text(ui("Maximal 30 Minuten. Eine dauerhafte Benachrichtigung bietet Stopp. Android kann Hintergrunddienste bei Speicherdruck beenden."),fontSize=12.sp)
            if(PhoneControlState.active)Button(onClick={DeviceControlService.instance?.stopSession()}){Text(ui("Sitzung beenden"))}
            else Button(onClick={if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){permission.launch(Manifest.permission.POST_NOTIFICATIONS);model.notice(ui("Benachrichtigung freigeben, danach Sitzung starten."))}else try{DeviceControlService.start(context)}catch(e:Exception){model.notice(e.message?:ui("Sitzung konnte nicht starten"))}},enabled=accessible&&model.state.connected){Text(ui("Sitzung starten"))}
        }
        if(PhoneControlState.active)Panel {
            OutlinedTextField(task,{task=it.take(16000)},Modifier.fillMaxWidth(),label={Text(ui("Was soll ADIS auf dem Handy machen?"))},minLines=2,maxLines=5)
            Button(onClick={DeviceControlService.instance?.task(task);task=""},enabled=task.isNotBlank()&&!PhoneControlState.taskRunning){Text(if(PhoneControlState.taskRunning)ui("Auftrag läuft …") else ui("Handy-Auftrag starten"))}
            PhoneControlState.pending?.let{pending->Text(ui("Aktion wartet links im Overlay auf Freigabe."),fontSize=12.sp);Text(pending.getJSONObject("arguments").toString(2),fontSize=12.sp)}
            if(PhoneControlState.output.isNotBlank())Text(PhoneControlState.output.takeLast(5000),fontSize=12.sp)
        }
    }
    if(consent)AlertDialog(onDismissRequest={consent=false},title={Text(ui("Handy-Steuerung aktivieren?"))},text={Text("ADIS KI erhält über die Bedienungshilfe Zugriff auf sichtbare Bildschirmtexte, Screenshots und Bedienaktionen. Inhalte gehen nach deiner Freigabe ausschließlich an dein verbundenes Laptop-Backend. Jede Aktion wird im Overlay angezeigt und einzeln bestätigt. Passwörter, Android-Freigaben und Installationen bitte selbst bedienen. Du kannst jederzeit mit Stopp abbrechen oder den Dienst in Android deaktivieren.")},confirmButton={TextButton(onClick={prefs.edit().putBoolean("disclosure-v1",true).apply();consent=false;openPhoneAccessibility(context)}){Text(ui("Android-Einstellungen öffnen"))}},dismissButton={TextButton(onClick={consent=false}){Text(ui("Abbrechen"))}})
}
