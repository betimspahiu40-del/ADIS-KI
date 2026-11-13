package de.adis.ai

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable fun SettingsScreen(model:AppModel){
    val s=model.state;val c=MaterialTheme.colorScheme
    val appContext=LocalContext.current
    var connectionOpen by remember{mutableStateOf(!s.connected&&!model.automaticPairingAvailable)}
    var advanced by remember{mutableStateOf(false)};var trainingConsent by remember{mutableStateOf(false)}
    var url by remember(model.connection){mutableStateOf(model.connection.url)};var token by remember(model.connection){mutableStateOf(model.connection.token)};var pin by remember(model.connection){mutableStateOf(model.connection.fingerprint)}
    var prompt by remember(s.settings.optString("systemPrompt")){mutableStateOf(s.settings.optString("systemPrompt","Du bist ADIS KI. Antworte hilfreich auf Deutsch."))}
    var temperature by remember(s.settings.optDouble("temperature",.7)){mutableFloatStateOf(s.settings.optDouble("temperature",.7).toFloat())}
    var context by remember(s.settings.optInt("num_ctx",4096)){mutableStateOf(s.settings.optInt("num_ctx",4096).toString())}
    PageColumn{
        PageTitle("Persönlich","Einfach deins.","Dein Laptop. Dein Wissen. Dein Workspace.")
        Text("Dateien senden und empfangen: bis 920 MiB pro Datei. Große Chat-Bilder werden für das Modell verkleinert; das Original bleibt im Workspace.",fontSize=12.sp,color=c.onSurfaceVariant)
        Panel{Text("Handy-Steuerung",fontWeight=FontWeight.SemiBold);Text("Overlay, Shizuku und Termux · jede Aktion mit Freigabe",fontSize=12.sp);TextButton(onClick={model.page("Handy-Steuerung")}){Text("Steuerung einrichten")}}
        Surface(onClick={model.page("Speicher")},color=c.surface,shape=RoundedCornerShape(20.dp),border=BorderStroke(1.dp,c.outline.copy(alpha=.25f))){Row(Modifier.fillMaxWidth().padding(20.dp),verticalAlignment=Alignment.CenterVertically){LineIcon("storage",Modifier.size(26.dp),c.primary);Spacer(Modifier.width(16.dp));Column(Modifier.weight(1f)){Text("Speicher",fontSize=17.sp,fontWeight=FontWeight.SemiBold);Text("Dateien, Bilder und Container-Ergebnisse",fontSize=12.sp,color=c.onSurfaceVariant)};LineIcon("chevron",Modifier.size(17.dp))}}
        Panel{
            Row(verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(8.dp).background(if(s.connected)c.primary else c.outline,RoundedCornerShape(8.dp)));Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text(if(s.connected)"Laptop verbunden" else if(s.loading)"Verbindung wird vorbereitet" else "Dein Laptop",fontWeight=FontWeight.SemiBold);Text(if(s.connected)"Privat und verschlüsselt" else s.status,fontSize=12.sp,color=c.onSurfaceVariant)};if(s.loading)CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)}
            if(!s.connected&&(model.automaticPairingAvailable||model.connection.url.isNotBlank()))Button(onClick={model.connectAutomatically()},enabled=!s.loading){Text("Automatisch verbinden")}
            if(model.remoteAccessPrepared){
                HorizontalDivider(color=c.outline.copy(alpha=.2f))
                Text("Unterwegs verbinden",fontWeight=FontWeight.SemiBold,fontSize=15.sp)
                Text(if(model.remoteSetupPending)"Vorbereitet. Die Tailscale-Einrichtung am Laptop muss noch abgeschlossen werden." else "Tailscale auf Handy und Laptop mit demselben Konto verbinden. Danach funktioniert die Verbindung auch über mobile Daten.",fontSize=12.sp,lineHeight=19.sp,color=c.onSurfaceVariant)
                Text("Dein Laptop muss eingeschaltet und mit dem Internet verbunden sein.",fontSize=11.sp,lineHeight=17.sp,color=c.onSurfaceVariant)
                OutlinedButton(onClick={try{val intent=appContext.packageManager.getLaunchIntentForPackage("com.tailscale.ipn")?:Intent(Intent.ACTION_VIEW,Uri.parse("https://tailscale.com/download/android"));appContext.startActivity(intent)}catch(_:Exception){model.notice("Tailscale auf dem Handy installieren und verbinden.")}}){Text("Tailscale öffnen / installieren")}
            }
            TextButton(onClick={connectionOpen=!connectionOpen}){Text(if(connectionOpen)"Verbindungsdaten ausblenden" else "Verbindungsdaten")}
            AnimatedVisibility(connectionOpen){Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                OutlinedTextField(url,{url=it},Modifier.fillMaxWidth(),label={Text("Backend-Adresse")},singleLine=true)
                OutlinedTextField(token,{token=it},Modifier.fillMaxWidth(),label={Text("Zugriffstoken")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                OutlinedTextField(pin,{pin=it},Modifier.fillMaxWidth(),label={Text("Zertifikat · SHA-256")},minLines=2,maxLines=3)
                Button(onClick={if(token.isBlank()&&model.automaticPairingAvailable)model.pairAutomatically()else model.connect(Connection(url.trim(),token.trim(),pin.trim()))},enabled=!s.loading){Text("Verbinden")}
            }}
        }
        Panel{
            Text("KI & Agent",fontWeight=FontWeight.SemiBold,fontSize=17.sp)
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Dein Modell",fontSize=12.sp,color=c.onSurfaceVariant);Text(s.model.ifBlank{"Noch nicht ausgewählt"},fontWeight=FontWeight.Medium)};TextButton(onClick={model.page("Modelle")}){Text("Ändern")}}
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Gründlich nachdenken",fontWeight=FontWeight.Medium,fontSize=14.sp);Text("Für Reasoning-Modelle. Antworten können länger dauern.",fontSize=11.sp,lineHeight=17.sp,color=c.onSurfaceVariant)};Switch(s.settings.optBoolean("reasoningEnabled"),{model.saveSettings(JSONObject().put("reasoningEnabled",it))},enabled=s.connected)}
            HorizontalDivider(color=c.outline.copy(alpha=.2f))
            OutlinedTextField(prompt,{prompt=it},Modifier.fillMaxWidth(),label={Text("Systemprompt")},minLines=3,maxLines=7)
            Text("Gilt für jede neue Antwort.",fontSize=11.sp,color=c.onSurfaceVariant)
            TextButton(onClick={advanced=!advanced}){Text(if(advanced)"Weniger Einstellungen" else "Erweiterte Einstellungen")}
            AnimatedVisibility(advanced){Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Temperatur · ${"%.2f".format(temperature)}",fontSize=12.sp);Slider(temperature,{temperature=it},valueRange=0f..2f)
                OutlinedTextField(context,{context=it.filter(Char::isDigit)},Modifier.fillMaxWidth(),label={Text("Kontext · 512–16384 Tokens")},singleLine=true)
                Text("Kein festes Schrittbudget. Kontext wird bei 90% automatisch komprimiert.",fontSize=12.sp,color=c.onSurfaceVariant)
            }}
            Button(onClick={model.saveSettings(JSONObject().put("systemPrompt",prompt).put("temperature",temperature.toDouble()).put("num_ctx",context.toIntOrNull()?:0))},enabled=s.connected){Text("Antwortverhalten speichern")}
            HorizontalDivider(color=c.outline.copy(alpha=.2f))
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Erinnerungen",fontWeight=FontWeight.Medium,fontSize=14.sp);Text("Persönliche Angaben über Chats hinweg merken.",fontSize=11.sp,lineHeight=17.sp,color=c.onSurfaceVariant)};Switch(s.settings.optBoolean("memoryEnabled",true),{model.saveSettings(JSONObject().put("memoryEnabled",it))},enabled=s.connected)}
            TextButton(onClick={model.page("Memory")}){Text("Erinnerungen verwalten")}
            HorizontalDivider(color=c.outline.copy(alpha=.2f))
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Die Modelle für alle verbessern lassen",fontWeight=FontWeight.Medium,fontSize=14.sp,lineHeight=21.sp);Text("Geeignete Dialoge für spätere Trainingsläufe freigeben.",fontSize=11.sp,lineHeight=17.sp,color=c.onSurfaceVariant)};Switch(s.settings.optBoolean("improveModels"),{if(it)trainingConsent=true else model.saveSettings(JSONObject().put("improveModels",false))},enabled=s.connected)}
            TextButton(onClick={model.page("Training")}){Text("Daten & Freigabe")}
        }
        Panel{
            Text("Dein Design",fontWeight=FontWeight.SemiBold,fontSize=17.sp)
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp)){listOf("Dunkel","Hell","System").forEach{theme->FilterChip(selected=s.theme==theme,onClick={model.appearance(theme,s.accent)},label={Text(theme,fontSize=12.sp)})}}
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp)){listOf("Mint","Violett","Blau").forEach{accent->FilterChip(selected=s.accent==accent,onClick={model.appearance(s.theme,accent)},label={Text(accent,fontSize=12.sp)})}}
        }
        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),horizontalArrangement=Arrangement.SpaceBetween){Text("ADIS KI ${BuildConfig.VERSION_NAME}",fontSize=11.sp,color=c.onSurfaceVariant);Text("Dein privater Workspace",fontSize=11.sp,color=c.onSurfaceVariant)}
    }
    if(trainingConsent)ConfirmDialog("Dialoge freigeben?","Geeignete neue Dialoge werden in deinem eigenen Backend als Trainingsdaten gesammelt. Die Sammlung bleibt auf deinem Laptop. Du kannst sie prüfen, exportieren und löschen. Ein Modelltraining wird dadurch noch nicht gestartet.",{model.saveSettings(JSONObject().put("improveModels",true));trainingConsent=false},{trainingConsent=false})
}

@Composable fun TrainingScreen(model:AppModel,download:(String,String)->Unit){
    val s=model.state;val data=s.training;val c=MaterialTheme.colorScheme;var clear by remember{mutableStateOf(false)}
    PageColumn{
        PageTitle("Deine Entscheidung","Modelle verbessern","Du bestimmst, welche Dialoge als Trainingsdaten gesammelt werden.")
        Panel{
            Text("Dein privater Trainingsdaten-Dienst",fontSize=17.sp,fontWeight=FontWeight.SemiBold)
            Text(if(data.optBoolean("enabled"))"Sammlung aktiviert" else "Sammlung pausiert",color=if(data.optBoolean("enabled"))c.primary else c.onSurfaceVariant,fontSize=13.sp)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Column{Text(data.optInt("samples").toString(),fontSize=32.sp,fontWeight=FontWeight.SemiBold);Text("freigegebene Dialoge",fontSize=11.sp,color=c.onSurfaceVariant)};Column(horizontalAlignment=Alignment.End){Text(formatBytes(data.optLong("bytes")),fontSize=24.sp,fontWeight=FontWeight.Medium);Text("auf deinem Laptop",fontSize=11.sp,color=c.onSurfaceVariant)}}
            Text("Es werden nur neue, geeignete Dialoge bei aktiver Freigabe gesammelt. Zugangsdaten und Datei-Anhänge werden ausgespart. Maximal 500 Dialoge.",fontSize=12.sp,color=c.onSurfaceVariant)
        }
        Panel{
            Text("Prüfen und weiterverwenden",fontWeight=FontWeight.SemiBold)
            Text("Exportiere deinen Datensatz als JSONL für einen passenden Trainer. Automatische Trainingsläufe sind noch nicht eingerichtet.",fontSize=12.sp,color=c.onSurfaceVariant)
            Button(onClick={model.exportTraining{name->download("/files/$name",name)}},enabled=s.connected&&data.optInt("samples")>0){Text("Trainingsdaten exportieren")}
            TextButton(onClick={clear=true},enabled=data.optInt("samples")>0){Text("Gesammelte Trainingsdaten löschen",color=c.error)}
        }
    }
    if(clear)ConfirmDialog("Trainingsdaten löschen?","Die lokale Sammlung wird entfernt. Deine Chats und Erinnerungen bleiben erhalten.",{model.clearTraining();clear=false},{clear=false})
}

@Composable fun MemoryScreen(model:AppModel){
    val s=model.state;val c=MaterialTheme.colorScheme;var text by remember{mutableStateOf("")};var removing by remember{mutableStateOf<JSONObject?>(null)}
    PageColumn{
        PageTitle("Persönlich","Was ADIS sich merkt.","Erinnerungen bleiben über Chats und Backend-Neustarts erhalten.")
        Panel{Row(verticalAlignment=Alignment.CenterVertically){LineIcon("memory",Modifier.size(24.dp),c.primary);Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text("${s.memory.size} Erinnerungen",fontWeight=FontWeight.SemiBold);Text(if(s.settings.optBoolean("memoryEnabled",true))"Speichern und Verwenden aktiviert" else "Im Chat deaktiviert",fontSize=11.sp,color=c.onSurfaceVariant)}}}
        if(s.memory.isEmpty())Text("Sag zum Beispiel: „Merke dir: Ich mag kurze Antworten.“",fontSize=14.sp,color=c.onSurfaceVariant)
        s.memory.forEach{memory->Panel{
            Text(memory.getString("text"),fontSize=14.sp,lineHeight=23.sp)
            Row(verticalAlignment=Alignment.CenterVertically){Text(if(memory.optString("source")=="chat")"Aus deinem Gespräch gespeichert" else "Von dir gespeichert",Modifier.weight(1f),fontSize=10.sp,color=c.onSurfaceVariant);IconButton(onClick={removing=memory}){LineIcon("trash",Modifier.size(18.dp),label="Erinnerung löschen")}}
        }}
        Panel{Text("Erinnerung hinzufügen",fontWeight=FontWeight.SemiBold);OutlinedTextField(text,{text=it.take(2000)},Modifier.fillMaxWidth(),label={Text("Was soll ADIS wissen?")},minLines=2,maxLines=5);Button(onClick={model.addMemory(text);text=""},enabled=s.connected&&text.isNotBlank()){Text("Speichern")}}
        Text("Gelöschte Erinnerungen werden nicht mehr als gespeichertes Wissen verwendet. Bestehende Chatnachrichten bleiben erhalten.",fontSize=11.sp,color=c.onSurfaceVariant)
    }
    removing?.let{memory->ConfirmDialog("Erinnerung löschen?",memory.getString("text"),{model.deleteMemory(memory.getString("id"));removing=null},{removing=null})}
}
