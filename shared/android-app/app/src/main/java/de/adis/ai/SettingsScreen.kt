package de.adis.ai

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

private enum class SettingsSection(val title:String,val detail:String,val icon:ImageVector?=null,val search:String=""){
    CONNECTION("Verbindung","Laptop und Zugangsdaten",search="Backend Adresse Token Zertifikat Tailscale"),
    MEDIA("Stimme, Medien & Geräte","Vorlesen, Bilder, Videos und Handy-Steuerung",Icons.Outlined.Phone,"Piper Speicher Dateien Shizuku Termux Diktat"),
    AGENT("KI & Agent","Modell, Systemprompt und Erinnerungen",Icons.Outlined.Settings,"System Prompt Reasoning Temperatur Kontext Training Daten Freigabe"),
    EXECUTION("Ausführung","Isolierte App-Builds",Icons.Outlined.Build,"APK Container Sandbox Tests"),
    APPEARANCE("Design","Farben und Hell- oder Dunkelmodus",Icons.Outlined.Edit,"Erscheinungsbild Akzent Violett Blau Mint Thema System");

    fun matches(query:String)=query.split(Regex("\\s+")).all{word->
        listOf(title,detail,search).any { it.contains(word,ignoreCase=true) || ui(it).contains(word,ignoreCase=true) }
    }
}

@Composable private fun SettingsOverview(query:String,onQuery:(String)->Unit,navigate:(String)->Unit,open:(SettingsSection)->Unit){
    val c=MaterialTheme.colorScheme
    val scroll=rememberScrollState()
    LaunchedEffect(query){scroll.scrollTo(0)}
    val sections=SettingsSection.entries.filter{it.matches(query.trim())}
    val links=listOf(
        Triple("Phone Connect","Phone Connect",Icons.Outlined.Phone),
        Triple("Modelle","Modelle",Icons.Outlined.Star),
        Triple("Speicher","Speicher",Icons.AutoMirrored.Outlined.List),
        Triple("Erinnerungen","Memory",Icons.Outlined.FavoriteBorder),
        Triple("Daten & Freigabe","Training",Icons.Outlined.Lock)
    ).filter{it.first.contains(query.trim(),ignoreCase=true)||ui(it.first).contains(query.trim(),ignoreCase=true)}
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal=18.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(vertical=10.dp)){
            if(sections.isEmpty()&&links.isEmpty())Text(ui("Keine passenden Einstellungen"),color=c.onSurfaceVariant)
            else Surface(shape=RoundedCornerShape(28.dp),color=c.surfaceVariant,contentColor=c.onSurface,border=BorderStroke(1.dp,c.outline.copy(alpha=.6f))){
                Column(Modifier.animateContentSize(tween(190))){
                    sections.forEachIndexed{index,item->
                        if(index>0)HorizontalDivider(color=c.outline.copy(alpha=.46f))
                        SettingAction(ui(item.title),"",item.icon,lineIcon="laptop"){open(item)}
                    }
                    links.forEachIndexed{index,(title,page,icon)->
                        if(index>0||sections.isNotEmpty())HorizontalDivider(color=c.outline.copy(alpha=.46f))
                        SettingAction(ui(title),"",icon){navigate(page)}
                    }
                }
            }
        }
        TextField(query,onQuery,Modifier.fillMaxWidth(),placeholder={Text(ui("Einstellungen durchsuchen"),maxLines=1,fontSize=15.sp)},
            leadingIcon={Icon(Icons.Outlined.Search,null)},trailingIcon={
                if(query.isNotEmpty())IconButton(onClick={onQuery("")}){Icon(Icons.Outlined.Close,ui("Suche leeren"))}
            },singleLine=true,shape=RoundedCornerShape(50),
            colors=TextFieldDefaults.colors(focusedContainerColor=c.surfaceVariant,unfocusedContainerColor=c.surfaceVariant,
                focusedIndicatorColor=androidx.compose.ui.graphics.Color.Transparent,unfocusedIndicatorColor=androidx.compose.ui.graphics.Color.Transparent))
    }
}

@Composable fun SettingsScreen(model:AppModel,connectionOnly:Boolean=false){
    val s=model.state;val c=MaterialTheme.colorScheme
    val appContext=LocalContext.current
    var selected by rememberSaveable{mutableStateOf<SettingsSection?>(if(connectionOnly)SettingsSection.CONNECTION else null)}
    var query by rememberSaveable{mutableStateOf("")}
    BackHandler(enabled=!connectionOnly&&selected!=null){selected=null}
    var connectionOpen by remember{mutableStateOf(false)}
    var advanced by remember{mutableStateOf(false)};var trainingConsent by remember{mutableStateOf(false)};var mediaOpen by remember{mutableStateOf(false)}
    var voiceOpen by remember{mutableStateOf(false)}
    var url by remember(model.connection){mutableStateOf("")}
    var token by remember(model.connection){mutableStateOf("")}
    var pin by remember(model.connection){mutableStateOf("")}
    var prompt by remember(s.settings.optString("systemPrompt")){mutableStateOf(s.settings.optString("systemPrompt","Du bist ADIS KI. Antworte hilfreich auf Deutsch."))}
    var temperature by remember(s.settings.optDouble("temperature",.7)){mutableFloatStateOf(s.settings.optDouble("temperature",.7).toFloat())}
    var context by remember(s.settings.optInt("num_ctx",4096)){mutableStateOf(s.settings.optInt("num_ctx",4096).toString())}
    AnimatedContent(selected,transitionSpec={
        (fadeIn(tween(190))+slideInHorizontally(tween(220)){width->if(targetState==null)-width/12 else width/12}) togetherWith fadeOut(tween(100))
    },label="Einstellungsbereich"){section->
    if(section==null)SettingsOverview(query,{query=it},model::page){selected=it}
    else PageColumn{
        if(!connectionOnly)TextButton(onClick={selected=null}){
            LineIcon("back",Modifier.size(16.dp),c.primary)
            Spacer(Modifier.width(6.dp))
            Text(ui("Alle Einstellungen"))
        }
        if(section==SettingsSection.CONNECTION)Panel{
            Row(verticalAlignment=Alignment.CenterVertically){
                Box(Modifier.size(42.dp).background(c.primary.copy(alpha=.13f),RoundedCornerShape(14.dp)),contentAlignment=Alignment.Center){LineIcon("laptop",Modifier.size(20.dp),c.primary)}
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)){
                    Text(ui("Dein Laptop"),fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                    Text(if(s.connected)ui("Verbunden") else ui(s.status),fontSize=12.sp,color=if(s.connected)c.primary else c.onSurfaceVariant)
                }
                if(s.loading)CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
            }
            if(!s.connected&&(model.automaticPairingAvailable||model.connection.url.isNotBlank()))Button(onClick={model.connectAutomatically()},enabled=!s.loading){Text(ui("Automatisch verbinden"))}
            if(model.remoteAccessPrepared){
                HorizontalDivider(color=c.outline.copy(alpha=.2f))
                Text(ui("Unterwegs verbinden"),fontWeight=FontWeight.SemiBold,fontSize=15.sp)
                Text(if(model.remoteSetupPending)ui("Vorbereitet. Die Tailscale-Einrichtung am Laptop muss noch abgeschlossen werden.") else ui("Tailscale auf Handy und Laptop mit demselben Konto verbinden. Danach funktioniert die Verbindung auch über mobile Daten."),fontSize=12.sp,lineHeight=19.sp,color=c.onSurfaceVariant)
                Text(ui("Dein Laptop muss eingeschaltet und mit dem Internet verbunden sein."),fontSize=11.sp,lineHeight=17.sp,color=c.onSurfaceVariant)
                OutlinedButton(onClick={try{val intent=appContext.packageManager.getLaunchIntentForPackage("com.tailscale.ipn")?:Intent(Intent.ACTION_VIEW,Uri.parse("https://tailscale.com/download/android"));appContext.startActivity(intent)}catch(_:Exception){model.notice(ui("Tailscale auf dem Handy installieren und verbinden."))}}){Text(ui("Tailscale öffnen / installieren"))}
            }
            if(model.connectionLocked)Text(ui("Verbindung geschützt · automatische Wiederverbindung"),fontSize=13.sp,color=c.onSurfaceVariant)
            if(s.connected && model.connectionLocked){
                Text(if(model.recoveryVerified)ui("Lokale Verbindungssicherung bestätigt") else ui("Verbindungssicherung noch unbestätigt"),
                    fontSize=12.sp,color=if(model.recoveryVerified)c.primary else c.onSurfaceVariant)
                Text(ui("Für die Neuinstallation derselben APK-Variante muss die Android-Sicherung aktiv sein."),
                    fontSize=12.sp,color=c.onSurfaceVariant)
            }
            if(!s.connected && !s.loading && !model.connectionLocked && !model.automaticPairingAvailable)BackendQrButton(model)
            if(!model.connectionLocked&&!model.automaticPairingAvailable){
            TextButton(onClick={connectionOpen=!connectionOpen}){Text(if(connectionOpen)ui("Verbindungsdaten ausblenden") else ui("Verbindungsdaten"))}
            AnimatedVisibility(connectionOpen){Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                OutlinedTextField(url,{url=it},Modifier.fillMaxWidth(),label={Text(ui("Backend-Adresse"))},singleLine=true)
                OutlinedTextField(token,{token=it},Modifier.fillMaxWidth(),label={Text(ui("Zugriffstoken"))},singleLine=true,visualTransformation=PasswordVisualTransformation())
                OutlinedTextField(pin,{pin=it},Modifier.fillMaxWidth(),label={Text(ui("Zertifikat · SHA-256"))},minLines=2,maxLines=3)
                Button(onClick={model.connect(Connection(url.trim(),token.trim(),pin.trim()))},enabled=!s.loading){Text(ui("Verbinden"))}
            }}
            }
        }
        if(section==SettingsSection.MEDIA)Surface(color=c.surface,shape=RoundedCornerShape(22.dp),border=BorderStroke(1.dp,c.outline.copy(alpha=.3f)),modifier=Modifier.fillMaxWidth()){
            Column{
                SettingAction(ui("Stimme ändern"),ui("Vorlesen und Sprachgespräche"),Icons.Outlined.Phone,expanded=voiceOpen){voiceOpen=!voiceOpen}
                AnimatedVisibility(voiceOpen){Box(Modifier.padding(12.dp)){VoicePreferencesPanel(model.connection,s.connected)}}
                HorizontalDivider(Modifier.padding(horizontal=16.dp),color=c.outline.copy(alpha=.25f))
                SettingAction(ui("Bilder & Videos"),ui("Qualität und Generierung"),Icons.Outlined.PlayArrow,expanded=mediaOpen){mediaOpen=!mediaOpen}
                AnimatedVisibility(mediaOpen){Box(Modifier.padding(12.dp)){MediaPreferencesPanel(model)}}
                HorizontalDivider(Modifier.padding(horizontal=16.dp),color=c.outline.copy(alpha=.25f))
                SettingAction(ui("Speicher"),ui("Dateien, Bilder und Build-Ergebnisse")){model.page("Speicher")}
                HorizontalDivider(Modifier.padding(horizontal=16.dp),color=c.outline.copy(alpha=.25f))
                SettingAction(ui("Handy-Steuerung"),ui("Overlay, Shizuku und Termux"),Icons.Outlined.Build){model.page("Handy-Steuerung")}
            }
        }
        if(section==SettingsSection.AGENT)Panel{
            Text(ui("KI & Agent"),fontWeight=FontWeight.SemiBold,fontSize=17.sp)
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(ui("Dein Modell"),fontSize=12.sp,color=c.onSurfaceVariant);Text(s.model.ifBlank{ui("Noch nicht ausgewählt")},fontWeight=FontWeight.Medium)};TextButton(onClick={model.page("Modelle")}){Text(ui("Ändern"))}}
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(ui("Gründlich nachdenken"),fontWeight=FontWeight.Medium,fontSize=14.sp);Text(ui("Für Reasoning-Modelle. Antworten können länger dauern."),fontSize=11.sp,lineHeight=17.sp,color=c.onSurfaceVariant)};Switch(s.settings.optBoolean("reasoningEnabled"),{model.saveSettings(JSONObject().put("reasoningEnabled",it))},enabled=s.connected)}
            HorizontalDivider(color=c.outline.copy(alpha=.2f))
            OutlinedTextField(prompt,{prompt=it},Modifier.fillMaxWidth(),label={Text(ui("Systemprompt"))},minLines=3,maxLines=7,isError=prompt.length>8000)
            if(prompt.length>8000)Text(ui("Maximal 8.000 Zeichen"),color=c.error,fontSize=12.sp)
            Text(ui("Gilt für jede neue Antwort."),fontSize=11.sp,color=c.onSurfaceVariant)
            TextButton(onClick={advanced=!advanced}){Text(if(advanced)ui("Weniger Einstellungen") else ui("Erweiterte Einstellungen"))}
            AnimatedVisibility(advanced){Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Temperatur · ${"%.2f".format(temperature)}",fontSize=12.sp);Slider(temperature,{temperature=it},valueRange=0f..2f)
                OutlinedTextField(context,{context=it.filter(Char::isDigit)},Modifier.fillMaxWidth(),label={Text(ui("Kontext · 512–16.384 Tokens"))},singleLine=true,isError=(context.toIntOrNull()?:0) !in 512..16384)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    listOf(4096,8192,16384).forEach { size ->
                        FilterChip(selected=context==size.toString(),onClick={context=size.toString()},label={Text(java.text.NumberFormat.getIntegerInstance(java.util.Locale.getDefault()).format(size))})
                    }
                }
                Text(ui("Kein festes Schrittbudget. Kontext wird bei 90% automatisch komprimiert."),fontSize=12.sp,color=c.onSurfaceVariant)
            }}
            val changes=answerChanges(s.settings,prompt,temperature,context)
            Button(onClick={changes?.let{model.saveSettings(it)}},enabled=s.connected&&(changes?.length()?:0)>0){Text(ui("Antwortverhalten speichern"))}
            HorizontalDivider(color=c.outline.copy(alpha=.2f))
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(ui("Erinnerungen"),fontWeight=FontWeight.Medium,fontSize=14.sp);Text(ui("Persönliche Angaben über Chats hinweg merken."),fontSize=11.sp,lineHeight=17.sp,color=c.onSurfaceVariant)};Switch(s.settings.optBoolean("memoryEnabled",true),{model.saveSettings(JSONObject().put("memoryEnabled",it))},enabled=s.connected)}
            TextButton(onClick={model.page("Memory")}){Text(ui("Erinnerungen verwalten"))}
            HorizontalDivider(color=c.outline.copy(alpha=.2f))
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(ui("Die Modelle für alle verbessern lassen"),fontWeight=FontWeight.Medium,fontSize=14.sp,lineHeight=21.sp);Text(ui("Geeignete Dialoge für spätere Trainingsläufe freigeben."),fontSize=11.sp,lineHeight=17.sp,color=c.onSurfaceVariant)};Switch(s.settings.optBoolean("improveModels"),{if(it)trainingConsent=true else model.saveSettings(JSONObject().put("improveModels",false))},enabled=s.connected)}
            TextButton(onClick={model.page("Training")}){Text(ui("Daten & Freigabe"))}
        }
        if(section==SettingsSection.EXECUTION)Panel{
            Text(ui("Ausführung"),fontWeight=FontWeight.SemiBold,fontSize=17.sp)
            Row(verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){
                    Text(ui("Isolierte App-Builds automatisch starten"))
                    Text(ui("Android-Projekt-Builds laufen direkt im Container oder in Windows Sandbox."),fontSize=11.sp,color=c.onSurfaceVariant)
                }
                Switch(s.autoIsolatedBuild,model::automaticBuild)
            }
        }
        if(section==SettingsSection.APPEARANCE)Panel{
            Text(ui("Dein Design"),fontWeight=FontWeight.SemiBold,fontSize=17.sp)
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp)){listOf("Dunkel","Hell","System").forEach{theme->FilterChip(selected=s.theme==theme,onClick={model.appearance(theme,s.accent)},label={Text(ui(theme),fontSize=12.sp)})}}
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp)){listOf("Mint","Violett","Blau").forEach{accent->FilterChip(selected=s.accent==accent,onClick={model.appearance(s.theme,accent)},label={Text(ui(accent),fontSize=12.sp)})}}
        }
    }
    }
    if(trainingConsent)ConfirmDialog(ui("Dialoge freigeben?"),ui("Geeignete neue Dialoge werden in deinem eigenen Backend als Trainingsdaten gesammelt. Die Sammlung bleibt auf deinem Laptop. Du kannst sie prüfen, exportieren und löschen. Ein Modelltraining wird dadurch noch nicht gestartet."),{model.saveSettings(JSONObject().put("improveModels",true));trainingConsent=false},{trainingConsent=false})
}

@Composable private fun SettingAction(title:String,detail:String,icon:ImageVector?=null,expanded:Boolean=false,lineIcon:String="storage",open:()->Unit){
    val c=MaterialTheme.colorScheme
    if(detail.isEmpty()){
        Row(Modifier.fillMaxWidth().heightIn(min=57.dp).clickable(onClick=open).padding(horizontal=19.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
            if(icon==null)LineIcon(lineIcon,Modifier.size(23.dp),c.onSurface) else Icon(icon,null,Modifier.size(23.dp))
            Text(title,Modifier.weight(1f),fontWeight=FontWeight.Medium,fontSize=17.sp)
            LineIcon("chevron",Modifier.size(16.dp),c.onSurfaceVariant)
        }
        return
    }
    Surface(onClick=open,color=c.surface){
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.size(35.dp).background(c.primary.copy(alpha=.13f),RoundedCornerShape(11.dp)),contentAlignment=Alignment.Center){
                if(icon==null)LineIcon(lineIcon,Modifier.size(18.dp),c.primary)else Icon(icon,null,Modifier.size(18.dp),tint=c.primary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(title,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                Text(detail,fontSize=12.sp,color=c.onSurfaceVariant)
            }
            LineIcon(if(expanded)"back" else "chevron",Modifier.size(15.dp),c.onSurfaceVariant)
        }
    }
}

@Composable fun TrainingScreen(model:AppModel,download:(String,String)->Unit){
    val s=model.state;val data=s.training;val c=MaterialTheme.colorScheme;var clear by remember{mutableStateOf(false)}
    PageColumn{
        PageTitle(ui("Deine Entscheidung"),ui("Modelle verbessern"),ui("Du bestimmst, welche Dialoge als Trainingsdaten gesammelt werden."))
        Panel{
            Text(ui("Dein privater Trainingsdaten-Dienst"),fontSize=17.sp,fontWeight=FontWeight.SemiBold)
            Text(if(data.optBoolean("enabled"))ui("Sammlung aktiviert") else ui("Sammlung pausiert"),color=if(data.optBoolean("enabled"))c.primary else c.onSurfaceVariant,fontSize=13.sp)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Column{Text(data.optInt("samples").toString(),fontSize=32.sp,fontWeight=FontWeight.SemiBold);Text(ui("freigegebene Dialoge"),fontSize=11.sp,color=c.onSurfaceVariant)};Column(horizontalAlignment=Alignment.End){Text(formatBytes(data.optLong("bytes")),fontSize=24.sp,fontWeight=FontWeight.Medium);Text(ui("auf deinem Laptop"),fontSize=11.sp,color=c.onSurfaceVariant)}}
            Text(ui("Es werden nur neue, geeignete Dialoge bei aktiver Freigabe gesammelt. Zugangsdaten und Datei-Anhänge werden ausgespart. Maximal 500 Dialoge."),fontSize=12.sp,color=c.onSurfaceVariant)
        }
        Panel{
            Text(ui("Prüfen und weiterverwenden"),fontWeight=FontWeight.SemiBold)
            Text(ui("Exportiere deinen Datensatz als JSONL für einen passenden Trainer. Automatische Trainingsläufe sind noch nicht eingerichtet."),fontSize=12.sp,color=c.onSurfaceVariant)
            Button(onClick={model.exportTraining{name->download("/files/$name",name)}},enabled=s.connected&&data.optInt("samples")>0){Text(ui("Trainingsdaten exportieren"))}
            TextButton(onClick={clear=true},enabled=data.optInt("samples")>0){Text(ui("Gesammelte Trainingsdaten löschen"),color=c.error)}
        }
    }
    if(clear)ConfirmDialog(ui("Trainingsdaten löschen?"),ui("Die lokale Sammlung wird entfernt. Deine Chats und Erinnerungen bleiben erhalten."),{model.clearTraining();clear=false},{clear=false})
}

@Composable fun MemoryScreen(model:AppModel){
    val s=model.state;val c=MaterialTheme.colorScheme;var text by remember{mutableStateOf("")};var removing by remember{mutableStateOf<JSONObject?>(null)}
    PageColumn{
        PageTitle(ui("Persönlich"),ui("Was ADIS sich merkt."),ui("Erinnerungen bleiben über Chats und Backend-Neustarts erhalten."))
        Panel{Row(verticalAlignment=Alignment.CenterVertically){LineIcon("memory",Modifier.size(24.dp),c.primary);Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text("${s.memory.size} "+ui("Erinnerungen"),fontWeight=FontWeight.SemiBold);Text(if(s.settings.optBoolean("memoryEnabled",true))ui("Speichern und Verwenden aktiviert") else ui("Im Chat deaktiviert"),fontSize=11.sp,color=c.onSurfaceVariant)}}}
        if(s.memory.isEmpty())Text(ui("Sag zum Beispiel: „Merke dir: Ich mag kurze Antworten.“"),fontSize=14.sp,color=c.onSurfaceVariant)
        s.memory.forEach{memory->Panel{
            Text(memory.getString("text"),fontSize=14.sp,lineHeight=23.sp)
            Row(verticalAlignment=Alignment.CenterVertically){Text(if(memory.optString("source")=="chat")ui("Aus deinem Gespräch gespeichert") else ui("Von dir gespeichert"),Modifier.weight(1f),fontSize=10.sp,color=c.onSurfaceVariant);IconButton(onClick={removing=memory}){LineIcon("trash",Modifier.size(18.dp),label=ui("Erinnerung löschen"))}}
        }}
        Panel{Text(ui("Erinnerung hinzufügen"),fontWeight=FontWeight.SemiBold);OutlinedTextField(text,{text=it.take(2000)},Modifier.fillMaxWidth(),label={Text(ui("Was soll ADIS wissen?"))},minLines=2,maxLines=5);Button(onClick={model.addMemory(text);text=""},enabled=s.connected&&text.isNotBlank()){Text(ui("Speichern"))}}
        Text(ui("Gelöschte Erinnerungen werden nicht mehr als gespeichertes Wissen verwendet. Bestehende Chatnachrichten bleiben erhalten."),fontSize=11.sp,color=c.onSurfaceVariant)
    }
    removing?.let{memory->ConfirmDialog(ui("Erinnerung löschen?"),memory.getString("text"),{model.deleteMemory(memory.getString("id"));removing=null},{removing=null})}
}
