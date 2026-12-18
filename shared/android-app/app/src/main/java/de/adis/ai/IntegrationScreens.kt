package de.adis.ai

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable fun OutlookScreen(model:AppModel){
    val s=model.state;val context=LocalContext.current
    var auth by remember{mutableStateOf<JSONObject?>(null)};var query by remember{mutableStateOf("")};var messages by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var to by remember{mutableStateOf("")};var subject by remember{mutableStateOf("")};var body by remember{mutableStateOf("")};var approval by remember{mutableStateOf<JSONObject?>(null)}
    PageColumn{
        PageTitle("Microsoft Outlook",ui("Dein Postfach verbinden."),ui("Anmeldung über Microsoft. Zugriffstokens bleiben nur im Arbeitsspeicher des Backends. Nach einem Neustart meldest du dich erneut an."))
        Panel{
            val status=s.integrations.optJSONObject("outlook");Text(if(status?.optBoolean("connected")==true)ui("Microsoft-Konto verbunden") else ui("Microsoft-Konto nicht verbunden"),fontWeight=FontWeight.Bold)
            Text(ui("Benötigt eine eigene öffentliche Microsoft-Entra-App mit Gerätecode-Anmeldung. Einrichtung: docs/OUTLOOK.md. E-Mail-Zugriff wird bei Microsoft bestätigt."),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Button(onClick={model.call("/outlook/begin"){auth=it}},enabled=s.connected){Text(ui("Anmelden"))}
                OutlinedButton(onClick={model.call("/outlook/disconnect"){auth=null;messages=emptyList();model.refreshIntegrations()}},enabled=s.connected){Text(ui("Trennen"))}
            }
            auth?.let{a->Text("Microsoft-Code: ${a.optString("user_code")}",fontFamily=FontFamily.Monospace,fontWeight=FontWeight.Bold)
                Text(ui("Öffne Microsoft und gib diesen Code dort ein. Teile ihn nicht mit anderen."),fontSize=12.sp)
                OutlinedButton(onClick={val uri=Uri.parse(a.optString("verification_uri"));if(uri.scheme=="https"&&(uri.host=="microsoft.com"||uri.host=="www.microsoft.com"||uri.host=="login.microsoftonline.com"))try{context.startActivity(Intent(Intent.ACTION_VIEW,uri))}catch(_:ActivityNotFoundException){model.notice(ui("Kein Browser installiert"))}else model.notice(ui("Unerwartete Microsoft-Anmeldeadresse"))}){Text(ui("Microsoft-Anmeldung öffnen"))}
                TextButton(onClick={model.call("/outlook/poll"){r->if(r.optBoolean("pending"))model.notice(ui("Anmeldung noch nicht abgeschlossen"))else{auth=null;model.refreshIntegrations();model.notice(ui("Microsoft-Konto verbunden"))}}}){Text(ui("Anmeldung prüfen"))}
            }
        }
        Panel{Text(ui("Postfach durchsuchen"),fontWeight=FontWeight.Bold);OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),label={Text(ui("Suchbegriff · leer für aktuelle E-Mails"))});Button(onClick={model.call("/outlook/search",JSONObject().put("query",query)){messages=it.optJSONArray("value")?.objects()?:emptyList()}}){Text(ui("E-Mails abrufen"))}}
        messages.forEach{mail->Panel{Text(mail.optString("subject",ui("Ohne Betreff")),fontWeight=FontWeight.Medium);Text(mail.optJSONObject("from")?.optJSONObject("emailAddress")?.optString("address")?:"",fontSize=11.sp,color=MaterialTheme.colorScheme.primary);Text(mail.optString("bodyPreview"),fontSize=12.sp)}}
        Panel{Text(ui("E-Mail vorbereiten"),fontWeight=FontWeight.Bold)
            OutlinedTextField(to,{to=it},Modifier.fillMaxWidth(),label={Text(ui("Empfänger"))},singleLine=true)
            OutlinedTextField(subject,{subject=it},Modifier.fillMaxWidth(),label={Text(ui("Betreff"))},singleLine=true)
            OutlinedTextField(body,{body=it},Modifier.fillMaxWidth(),label={Text(ui("Nachricht"))},minLines=4,maxLines=10)
            Button(onClick={model.call("/outlook/prepare",JSONObject().put("to",to).put("subject",subject).put("body",body)){approval=it}},enabled=to.isNotBlank()&&body.isNotBlank()){Text(ui("Versand prüfen …"))}
            OutlinedButton(onClick={model.call("/outlook/draft",JSONObject().put("to",to).put("subject",subject).put("body",body)){model.notice(ui("Entwurf im Outlook-Postfach erstellt"))}},enabled=to.isNotBlank()&&body.isNotBlank()){Text(ui("Nur als Outlook-Entwurf speichern"))}
        }
    }
    approval?.let{a->AlertDialog(onDismissRequest={approval=null},title={Text(ui("E-Mail wirklich senden?"))},text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){Text("An: ${a.getString("to")}",fontWeight=FontWeight.Bold);Text("Betreff: ${a.getString("subject")}");Text(a.getString("body"))}},confirmButton={TextButton(onClick={model.call("/outlook/send",JSONObject().put("approvalId",a.getString("id"))){model.notice(ui("Microsoft Graph hat den Versand angenommen"))};approval=null}){Text(ui("Jetzt senden"))}},dismissButton={TextButton(onClick={approval=null}){Text(ui("Abbrechen"))}})}
}

@Composable fun SandboxScreen(model:AppModel){
    var script by remember{mutableStateOf("Write-Output 'Hallo aus dem Windows-Container'\nGet-ComputerInfo | Select-Object WindowsProductName, OsName")}
    var approval by remember{mutableStateOf<JSONObject?>(null)};var output by remember{mutableStateOf("")};var exported by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    PageColumn{
        PageTitle("Windows Sandbox",ui("Ein eigener Arbeitsraum."),ui("Echte Windows-Container mit Hyper-V-Isolation. Diese Komponente muss auf Windows 11 Pro eingerichtet und geprüft werden."))
        Panel{Text(ui("Voraussetzungen"),fontWeight=FontWeight.Bold);Text(ui("Docker Desktop im Windows-Modus, Hyper-V, Windows-Containerfunktion und das gebaute Image adis-sandbox:ltsc2022. Standardmäßig ist die Ausführung deaktiviert."),fontSize=12.sp)
            Text("Begrenzung: 60 Sekunden, 2 GB RAM, 2 CPUs, kein Netzwerk. Dateien für den Download unter C:\\job\\output speichern. Die KI kann im Chat Skripte vorbereiten; du gibst jede Ausführung frei.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        Panel{Text(ui("PowerShell-Auftrag"),fontWeight=FontWeight.Bold);OutlinedTextField(script,{script=it},Modifier.fillMaxWidth().heightIn(min=220.dp,max=400.dp),label={Text(ui("Skript"))},textStyle=LocalTextStyle.current.copy(fontFamily=FontFamily.Monospace,fontSize=12.sp))
            Button(onClick={model.call("/sandbox/prepare",JSONObject().put("script",script)){approval=it}},enabled=model.state.connected&&script.isNotBlank()){Text(ui("Auftrag zur Freigabe vorbereiten"))}}
        if(output.isNotBlank())Panel{Text(ui("Container-Ergebnis"),fontWeight=FontWeight.Bold);Text(output,fontFamily=FontFamily.Monospace,fontSize=12.sp)}
        if(exported.isNotEmpty())Panel{Text("${exported.size} Ausgabedateien im Workspace",fontWeight=FontWeight.Bold);exported.forEach{Text(it.getString("name"),fontSize=12.sp)};OutlinedButton(onClick={model.page("Dateien")}){Text(ui("Dateien öffnen und herunterladen"))}}
    }
    approval?.let{a->AlertDialog(onDismissRequest={approval=null},title={Text(ui("Windows-Code ausführen?"))},text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){Text("Image: ${a.optString("image")}\nIsolation: ${a.optString("isolation")}\nNetzwerk: ${a.optString("network")}");Text(a.optString("script"),fontFamily=FontFamily.Monospace,fontSize=11.sp)}},confirmButton={TextButton(onClick={output=ui("Container wird gestartet …");exported=emptyList();model.call("/sandbox/execute",JSONObject().put("approvalId",a.getString("id"))){output=it.optString("output");exported=it.optJSONArray("files")?.objects()?:emptyList();model.refreshFiles()};approval=null}){Text(ui("Ausführung erlauben"))}},dismissButton={TextButton(onClick={approval=null}){Text(ui("Abbrechen"))}})}
}
