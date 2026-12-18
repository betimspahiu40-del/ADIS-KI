package de.adis.ai

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

@Composable fun ModelsScreen(model:AppModel){
    val s=model.state;var name by remember{mutableStateOf("qwen3:4b")};var confirmPull by remember{mutableStateOf(false)};var delete by remember{mutableStateOf<String?>(null)};var info by remember{mutableStateOf<JSONObject?>(null)}
    PageColumn{
        PageTitle("Ollama Model Hub",ui("Das passende Modell."),ui("Modelle werden auf deinem Laptop gespeichert. Für 6 GB VRAM starte mit einem kleinen quantisierten Modell und 4096 Kontext-Tokens."))
        Panel{Text(ui("Modell herunterladen"),fontWeight=FontWeight.Bold);OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),label={Text(ui("Ollama-Modellname"))},singleLine=true)
            Button(onClick={confirmPull=true},enabled=s.connected&&name.isNotBlank()&&s.download.isBlank()){Text(ui("Download auf dem Laptop starten"))}
            if(s.download.isNotBlank()){LinearProgressIndicator(Modifier.fillMaxWidth());Text(s.download,fontSize=12.sp)}
        }
        Row(verticalAlignment=Alignment.CenterVertically){Text(ui("Installierte Modelle"),Modifier.weight(1f),fontWeight=FontWeight.Bold);IconButton(onClick={model.refreshModels()}){Icon(Icons.Outlined.Refresh,ui("Aktualisieren"))}}
        if(s.models.isEmpty())Panel{Text(ui("Noch keine Modelle geladen."));Text(ui("Verbinde zuerst den Laptop und lade ein Modell herunter."),fontSize=12.sp)}
        s.models.forEach{m->val n=m.getString("name");Panel{
            Row(verticalAlignment=Alignment.CenterVertically){Text(n,Modifier.weight(1f),fontWeight=FontWeight.Bold);if(n==s.model)Icon(Icons.Outlined.Check,ui("Ausgewählt"),tint=MaterialTheme.colorScheme.primary)}
            Text("${"%.2f".format(m.optLong("size")/1_000_000_000.0)} GB · ${m.optJSONObject("details")?.optString("parameter_size")?:("Unbekannte Parameterzahl")}",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row{TextButton(onClick={model.selectModel(n)}){Text(ui("Verwenden"))};TextButton(onClick={model.call("/models/info",JSONObject().put("model",n)){info=it}}){Text(ui("Details"))};TextButton(onClick={delete=n}){Text(ui("Löschen"))}}
        }}
    }
    if(confirmPull)ConfirmDialog(ui("Modell herunterladen?"),"$name wird über Ollama auf deinen Laptop geladen. Dafür werden Internet und mehrere GB freier Speicher benötigt.",{model.pull(name.trim());confirmPull=false},{confirmPull=false})
    delete?.let{n->ConfirmDialog(ui("Modell löschen?"),n,{model.deleteModel(n);delete=null},{delete=null})}
    info?.let{j->AlertDialog(onDismissRequest={info=null},title={Text(ui("Modellinformationen"))},text={Text(j.toString(2).take(20000),Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),fontSize=11.sp,fontFamily=FontFamily.Monospace)},confirmButton={TextButton(onClick={info=null}){Text(ui("Schließen"))}})}
}

@Composable fun FilesScreen(model:AppModel,studio:Boolean,download:(String,String)->Unit,upload:()->Unit){
    val s=model.state;var name by remember(studio){mutableStateOf(if(studio)"main.kt" else "notizen.txt")};var content by remember(studio){mutableStateOf("")};var delete by remember{mutableStateOf<String?>(null)}
    PageColumn{
        PageTitle(if(studio)"Code Studio" else "File Factory",if(studio)ui("Ideen werden Dateien.") else ui("Deine Ergebnisse."),if(studio)ui("Quellcode ansehen, bearbeiten und als neue Version speichern. Kompilierung erfolgt separat und wird niemals vorgetäuscht.") else ui("Echte Dateien erstellen, hochladen, herunterladen und als ZIP exportieren."))
        Panel{Text(if(studio)ui("Datei-Editor") else ui("Datei erstellen"),fontWeight=FontWeight.Bold)
            OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),label={Text(ui("Dateiname"))},singleLine=true)
            OutlinedTextField(content,{content=it},Modifier.fillMaxWidth().heightIn(min=150.dp,max=360.dp),label={Text(ui("Inhalt"))},textStyle=LocalTextStyle.current.copy(fontFamily=if(studio)FontFamily.Monospace else FontFamily.Default,fontSize=13.sp))
            Text(ui("TXT, JSON, CSV, XML, PDF, DOCX, XLSX, PPTX und Quellcode. Office-Exporte enthalten einfachen Text. Neue Dateien überschreiben keine vorhandenen Dateien."),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Button(onClick={model.createFile(name.trim(),content)},enabled=s.connected&&name.isNotBlank()){Text(ui("Neu speichern"))};OutlinedButton(onClick=upload,enabled=s.connected){Text(ui("Hochladen"))}}
        }
        Row(verticalAlignment=Alignment.CenterVertically){Text("Workspace · ${s.files.size} Dateien",Modifier.weight(1f),fontWeight=FontWeight.Bold);TextButton(onClick={model.zipFiles()},enabled=s.files.isNotEmpty()){Text("ZIP")};IconButton(onClick={model.refreshFiles()}){Icon(Icons.Outlined.Refresh,ui("Aktualisieren"))}}
        if(s.files.isEmpty())Panel{Text(ui("Noch keine Dateien vorhanden."),fontSize=13.sp)}
        s.files.forEach{f->val n=f.getString("name");Panel{
            Text(n,fontWeight=FontWeight.Medium,fontFamily=FontFamily.Monospace,fontSize=13.sp);Text("${f.optLong("size")/1024} KiB",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row{TextButton(onClick={download("/files/$n",n)}){Text(ui("Download"))}
                if(n.substringAfterLast('.').lowercase() in listOf("txt","md","json","xml","csv","kt","java","cpp","py","js","ts","html","css","ps1"))TextButton(onClick={model.readFile(n){text->content=text;val ext=n.substringAfterLast('.',"");name=n.substringBeforeLast('.',n).take(80)+"-v${System.currentTimeMillis()}"+if(ext.isEmpty())"" else ".$ext"}}){Text(ui("Bearbeiten"))}
                TextButton(onClick={delete=n}){Text(ui("Löschen"))}
            }
        }}
        if(studio)Panel{Text(ui("Builds im Windows-Container"),fontWeight=FontWeight.Bold);Text(ui("Der erste Sandbox-Runner führt freigegebene PowerShell-Skripte aus. Compiler/SDK-Images und Git-Wiederherstellung sind noch nicht integriert."),fontSize=12.sp);OutlinedButton(onClick={model.page("Sandbox")}){Text(ui("Sandbox öffnen"))}}
    }
    delete?.let{n->ConfirmDialog(ui("Datei löschen?"),n,{model.deleteFile(n);delete=null},{delete=null})}
}

@Composable fun WorkScreen(model:AppModel){
    val s=model.state;var task by remember{mutableStateOf("")}
    LaunchedEffect(s.connected){while(s.connected){model.refreshJobs();delay(3000)}}
    PageColumn{
        PageTitle("Mission Control",ui("Von der Idee zum Ergebnis."),ui("Ein Agent, echte Tools und ein nachvollziehbares Protokoll. Nutze ein Modell mit Tool-Calling-Unterstützung."))
        Panel{OutlinedTextField(task,{task=it},Modifier.fillMaxWidth(),label={Text(ui("Was soll ADIS erledigen?"))},placeholder={Text(ui("Erstelle eine TXT-Datei mit einem Lernplan und exportiere sie als ZIP."))},minLines=3,maxLines=6)
            Text(ui("Freigegebene Werkzeuge: Dateien lesen/erstellen, ZIP, Memory-Suche und vom Host freigegebene MCP-Tools. E-Mails und Container werden hier nicht automatisch ausgeführt."),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick={model.startAgent(task);task=""},enabled=s.connected&&task.isNotBlank()&&s.model.isNotBlank()){Text(ui("Auftrag starten"))}}
        if(s.jobs.isEmpty())Panel{Text(ui("Keine Aufträge vorhanden."))}
        s.jobs.forEach{job->var expanded by remember(job.getString("id")){mutableStateOf(false)};val status=job.optString("status");Panel(Modifier.animateContentSize()){
            Row(verticalAlignment=Alignment.CenterVertically){Text(status.uppercase(),Modifier.weight(1f),fontSize=10.sp,letterSpacing=1.sp,color=MaterialTheme.colorScheme.primary);TextButton(onClick={expanded=!expanded}){Text(if(expanded)ui("Weniger") else ui("Protokoll"))}}
            Text(job.optString("task"),fontWeight=FontWeight.Medium,fontSize=14.sp)
            Row(verticalAlignment=Alignment.CenterVertically){ContextMeter(job.optJSONObject("contextUsage"),s.settings.optInt("num_ctx",4096));Text(ui("Kontext · automatisch verwaltet"),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            if(status in listOf("queued","running","cancelling")){LinearProgressIndicator(Modifier.fillMaxWidth());TextButton(onClick={model.cancelJob(job.getString("id"))}){Text(ui("Abbrechen"))}}
            if(job.optString("result").isNotBlank())Markdown(job.optString("result"))
            if(job.has("error"))Text(job.optString("error"),color=MaterialTheme.colorScheme.error,fontSize=12.sp)
            if(expanded){Text("Auftrag ${job.getString("id")}",fontSize=9.sp,fontFamily=FontFamily.Monospace);job.optJSONArray("steps")?.objects()?.forEach{step->Text("${step.optString("kind")} · ${step.optString("text").take(3000)}",fontSize=11.sp,fontFamily=FontFamily.Monospace)}}
        }}
    }
}

@Composable fun ToolsScreen(model:AppModel){
    val s=model.state
    PageColumn{PageTitle("Tools & MCP",ui("Gezielt erweitert."),ui("Hier siehst du die Werkzeuge, die der Agent tatsächlich aufrufen darf."))
        s.tools.forEach{tool->val f=tool.getJSONObject("function");Panel{Text(f.getString("name"),fontFamily=FontFamily.Monospace,fontSize=13.sp,color=MaterialTheme.colorScheme.primary);Text(f.optString("description"),fontSize=12.sp)}}
        Panel{Text(ui("MCP-Verbindungen"),fontWeight=FontWeight.Bold);val servers=s.integrations.optJSONArray("mcp")?.objects()?:emptyList();if(servers.isEmpty())Text(ui("Keine MCP-Server konfiguriert."),fontSize=12.sp)
            servers.forEach{m->Text("${m.optString("id")} · ${m.optString("status")}",fontSize=13.sp);if(m.has("error"))Text(m.optString("error"),fontSize=11.sp,color=MaterialTheme.colorScheme.error)}
            Text(ui("Lokale STDIO- und HTTPS-Server konfigurierst du am Laptop in config/server.json. Nur explizit freigegebene Tools werden registriert. MCP-OAuth und Installation unbekannten Plugin-Codes sind noch nicht verfügbar."),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick={model.refreshTools()}){Text(ui("Verbindungen aktualisieren"))}
        }
    }
}

@Composable fun SchedulesScreen(model:AppModel){
    val s=model.state;var task by remember{mutableStateOf("")};var minutes by remember{mutableStateOf("60")};var repeat by remember{mutableStateOf(false)}
    PageColumn{PageTitle(ui("Scheduler"),ui("Später weiterarbeiten."),ui("Diese Aufträge laufen im Backend. Dein Laptop und ADIS KI müssen dafür eingeschaltet bleiben."))
        Panel{OutlinedTextField(task,{task=it},Modifier.fillMaxWidth(),label={Text(ui("Agent-Aufgabe"))},minLines=2);OutlinedTextField(minutes,{minutes=it.filter(Char::isDigit)},Modifier.fillMaxWidth(),label={Text(ui("Start in Minuten"))},singleLine=true)
            Row(verticalAlignment=Alignment.CenterVertically){Text(ui("Im gleichen Abstand wiederholen"),Modifier.weight(1f),fontSize=12.sp);Switch(repeat,{repeat=it})}
            Button(onClick={val m=minutes.toIntOrNull();if(m==null||m<1||m>525600)model.notice(ui("Bitte 1 bis 525600 Minuten wählen"))else{model.schedule(task,m,repeat);task=""}},enabled=s.connected&&task.isNotBlank()&&s.model.isNotBlank()){Text(ui("Zeitplan erstellen"))}}
        s.schedules.forEach{j->Panel{Text(j.getString("task"),fontSize=14.sp);Text(if(j.optBoolean("enabled"))ui("Nächster Lauf: ")+DateFormat.getDateTimeInstance().format(Date(j.optLong("nextRun")))else ui("Beendet"),fontSize=11.sp);TextButton(onClick={model.deleteSchedule(j.getString("id"))}){Text(ui("Entfernen"))}}}
    }
}
