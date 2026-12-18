package de.adis.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import android.os.SystemClock
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

@Composable fun ChatScreen(model:AppModel,onAttach:()->Unit,onSpeech:()->Unit,onRead:(String)->Unit,onDownload:(String,String)->Unit) {
    val s=model.state;val generationLabel=composerMediaProfile(s.input,s.generationProfile,s.streaming);val colors=MaterialTheme.colorScheme;val list=key(s.chatId){rememberLazyListState()}
    val showWelcome=s.messages.isEmpty()&&!s.streaming
    val nearEnd by remember(list){derivedStateOf {val info=list.layoutInfo;(info.visibleItemsInfo.lastOrNull()?.index?:0)>=info.totalItemsCount-3}}
    val visibleMessages=remember(s.messages){val summarized=s.messages.map{it.executionId}.filter{it.isNotBlank()}.toSet();s.messages.withIndex().filter{it.value.kind!="sandbox-result"||it.value.id !in summarized}}
    LaunchedEffect(s.chatId){
        delay(60)
        if(s.messages.isNotEmpty()&&list.layoutInfo.totalItemsCount>0)list.scrollToItem(list.layoutInfo.totalItemsCount-1)
        snapshotFlow{listOf(model.state.messages.size,model.state.partial.length,model.state.execution?.optString("phase"),model.state.androidQaPreview?.step, model.state.workSteps.lastOrNull())}.conflate().collect{
            if((model.state.messages.isNotEmpty()||model.state.streaming)&&nearEnd&&!list.isScrollInProgress){
                val count=list.layoutInfo.totalItemsCount
                if(count>0)list.scrollToItem(count-1)
            }
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,contentPadding=PaddingValues(horizontal=20.dp,vertical=14.dp),
            verticalArrangement=if(showWelcome)Arrangement.Center else Arrangement.spacedBy(22.dp),horizontalAlignment=Alignment.CenterHorizontally){
            if(showWelcome)item(key="chat-welcome"){
                ChatWelcome(s.connected,s.input.isBlank(),model::input){model.page("Verbindung")}
            }
            itemsIndexed(visibleMessages,key={_,entry->entry.chatRowKey()}){_,entry->
                val message=entry.value;val index=entry.index
                MessageView(model,message,isLast=index==s.messages.lastIndex,canAct=!s.streaming&&!s.sandboxBusy,onEdit={model.edit(index)},onRegenerate={model.send(true)},onRead={onRead(message.content)},onDownload=onDownload,onFileEdit={name->model.input("Bearbeite die Datei $name: ")},onApprove=model::executeSandbox,onRenew=model::renewSandbox,onRepair=model::repairSandbox)
            }
            if(s.streaming)item{Column(Modifier.fillMaxWidth().widthIn(max=840.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){SparkLogo(Modifier.size(18.dp));Spacer(Modifier.width(9.dp));Text(s.generationProfile.ifBlank{"ADIS KI"},fontSize=12.sp,fontWeight=FontWeight.SemiBold);Spacer(Modifier.width(12.dp));ThinkingDots()}
                s.generation?.takeIf{it.optInt("totalSteps")>0}?.let{LinearProgressIndicator(progress={it.optInt("step").toFloat().div(it.optInt("totalSteps")).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())}
                if(s.responseRecovering)Text(ui(s.activity).ifBlank{ui("Verbindung wird wiederhergestellt · Auftrag läuft am Laptop weiter …")},fontSize=12.sp,color=colors.primary)
                WorkTimeline(s.workSteps)
                AnimatedVisibility(s.execution!=null,enter=fadeIn(tween(160)),exit=fadeOut(tween(120))){s.execution?.let{ExecutionIndicator(it)}}
                s.androidQaPreview?.let { TestPreview(it) }
                AnimatedVisibility(s.partial.isNotEmpty(),enter=fadeIn(tween(190))){
                    StreamingAnswer(s.partial)
                }
                if(s.execution?.optString("phase")!="running"&&!s.responseRecovering&&s.activity!="Werkzeug wird ausgeführt …"&&s.workSteps.none{it.optString("phase")=="requested"&&s.activity.trimEnd(' ','…')==it.optString("label")}&&(s.activity.isNotBlank()||s.partial.isEmpty()&&s.execution==null))
                    Text(ui(s.activity).ifBlank { ui("Antwort wird vorbereitet …") },color=colors.onSurfaceVariant,fontSize=13.sp)
            }}
            if(!showWelcome)item(key="conversation-tail"){Spacer(Modifier.height(1.dp))}
        }
        Surface(color=colors.background) {
            Column(Modifier.widthIn(max=840.dp).fillMaxWidth().padding(horizontal=14.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                AnimatedVisibility(s.editIndex>=0){Row(verticalAlignment=Alignment.CenterVertically){Text(ui("Nachricht bearbeiten · spätere Antworten werden ersetzt"),Modifier.weight(1f),fontSize=11.sp,color=colors.primary);IconButton(onClick={model.cancelEdit()}){Icon(Icons.Outlined.Close,ui("Bearbeitung abbrechen"),Modifier.size(18.dp))}}}
                if(s.preparingMedia)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){CircularProgressIndicator(Modifier.size(15.dp),strokeWidth=2.dp);Text(ui("Anhang wird vorbereitet …"),fontSize=12.sp,color=colors.onSurfaceVariant)}
                if(s.mediaFrames.isNotEmpty())Text(ui("Video-Stichprobe · ")+s.mediaFrames.size+ui(" Einzelbilder · ohne Ton"),fontSize=11.sp,color=colors.onSurfaceVariant)
                if(s.attachments.isNotEmpty())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){s.attachments.forEach{name->InputChip(selected=true,onClick={model.removeAttachment(name)},label={Text(name.takeLast(22),fontSize=11.sp)},trailingIcon={Icon(Icons.Outlined.Close,ui("Anhang entfernen"),Modifier.size(14.dp))})}}
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    ContextMeter(s.contextUsage,s.settings.optInt("num_ctx",4096))
                    TextButton(onClick={model.page("Modelle")},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=4.dp)){
                        Text(generationLabel.ifBlank{s.model}.ifBlank{ui("Modell wählen")},maxLines=1,fontSize=12.sp,color=colors.onSurfaceVariant,
                            overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    if(generationLabel.isBlank())EffortControl(s.settings.optString("reasoningLevel","medium"),s.model,s.speedMode,!s.streaming,model::effort,model::speed)
                }
                Surface(color=colors.surfaceVariant,shape=RoundedCornerShape(29.dp),border=BorderStroke(1.dp,colors.outline.copy(alpha=.60f))){
                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp).animateContentSize(tween(160)),verticalAlignment=Alignment.CenterVertically){
                        IconButton(onClick=onAttach,enabled=!s.streaming&&!s.preparingMedia&&s.connected){Icon(Icons.Outlined.Add,ui("Datei, Bild oder Video anhängen"),Modifier.size(25.dp))}
                        TextField(value=s.input,onValueChange=model::input,modifier=Modifier.weight(1f),
                            placeholder={Text(ui("ADIS KI fragen"),Modifier.fillMaxWidth(),textAlign=androidx.compose.ui.text.style.TextAlign.Center,fontSize=16.sp,color=colors.onSurfaceVariant)},maxLines=5,
                            colors=TextFieldDefaults.colors(focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent))
                        if(!s.streaming)IconButton(onClick=onSpeech,modifier=Modifier.semantics{contentDescription=ui("Diktat")}){
                            VoiceMicIcon(false,colors.onSurface)
                        }
                        if(s.streaming||s.input.isNotBlank())FilledIconButton(onClick={if(s.streaming)model.cancel()else model.send()},
                            enabled=s.streaming||(!s.loading&&!s.sandboxBusy&&!s.preparingMedia&&s.connected)){
                            if(s.streaming)Icon(Icons.Outlined.Close,ui("Antwort abbrechen"),Modifier.size(21.dp))else Icon(Icons.AutoMirrored.Outlined.Send,ui("Nachricht senden"),Modifier.size(21.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun TestPreview(preview: AndroidQaPreview) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(ui("Android-Testvorschau"), style = MaterialTheme.typography.labelLarge)
            Text(
                if (preview.step == 0) ui("App gestartet") else "Testschritt ${preview.step} von ${preview.totalSteps} bestätigt",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
            )
            Image(
                bitmap = preview.image, contentDescription = ui("Bildschirm des isolierten Android-Testemulators"),
                modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)).background(colors.surface),
                contentScale = ContentScale.Fit
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ChatWelcome(connected:Boolean,showSuggestions:Boolean,onDraft:(String)->Unit,onConnect:()->Unit){
    val c=MaterialTheme.colorScheme
    val greeting=when(java.time.LocalTime.now().hour){
        in 5..10->ui("Guten Morgen")
        in 11..17->ui("Schönen guten Tag")
        else->ui("Guten Abend")
    }
    val shape=RoundedCornerShape(26.dp)
    Column(Modifier.widthIn(max=530.dp).fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
        Text("$greeting, Adis",fontWeight=FontWeight.SemiBold,fontSize=21.sp,letterSpacing=(-.5).sp)
        Text(ui("Wobei kann ich dir helfen?"),Modifier.padding(top=4.dp),fontWeight=FontWeight.Medium,fontSize=20.sp,color=c.onSurfaceVariant)
        Spacer(Modifier.height(26.dp))
        AnimatedVisibility(showSuggestions,enter=fadeIn(tween(220))+slideInVertically{it/5},exit=fadeOut(tween(120))){
            Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
                Box(Modifier.fillMaxWidth().padding(bottom=6.dp)){
                    Box(Modifier.matchParentSize().padding(horizontal=9.dp).offset(y=7.dp).background(c.surface,shape).border(1.dp,c.outline.copy(alpha=.32f),shape))
                    Surface(onClick={onDraft(ui("Hilf mir, meine App-Idee auszuarbeiten und umzusetzen: "))},color=c.surfaceContainer,shape=shape,border=BorderStroke(1.dp,c.outline.copy(alpha=.5f))){
                        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            AndroidView(factory={AdisOrbitView(it)},modifier=Modifier.size(47.dp),update={it.setAccent(c.primary.toArgb())})
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                Text(ui("App entwickeln"),fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                                Text(ui("Was soll deine App können?"),color=c.onSurfaceVariant,fontSize=14.sp)
                            }
                            LineIcon("chevron",Modifier.size(15.dp))
                        }
                    }
                }
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    TextButton(onClick={onDraft(ui("Erkläre mir Schritt für Schritt: "))}){Text(ui("Frage klären"),color=c.onSurfaceVariant,fontSize=13.sp)}
                    TextButton(onClick={onDraft(ui("Erstelle mir eine Datei mit folgendem Inhalt: "))}){Text(ui("Datei erstellen"),color=c.onSurfaceVariant,fontSize=13.sp)}
                }
            }
        }
        if(!connected)TextButton(onClick=onConnect){
            LineIcon("laptop",Modifier.size(17.dp),c.primary)
            Spacer(Modifier.width(8.dp))
            Text(ui("Laptop verbinden"))
        }
    }
}

@Composable private fun StreamingAnswer(text:String){
    val paragraphs=remember(text){text.split("\n\n")}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        paragraphs.forEachIndexed{index,paragraph->key(index){
            val transition=remember{MutableTransitionState(false).apply{targetState=true}}
            AnimatedVisibility(transition,enter=fadeIn(tween(180))+slideInVertically(tween(180)){it.coerceAtMost(32)/4}){
                if(paragraph.isNotEmpty())Text(paragraph,fontSize=16.sp,lineHeight=25.sp)
            }
        }}
    }
}

@Composable private fun ExecutionIndicator(execution:JSONObject){
    val c=MaterialTheme.colorScheme;val running=execution.optString("phase")=="running"
    var expanded by remember(execution.optString("script")){mutableStateOf(false)}
    var elapsed by remember{mutableLongStateOf(0)}
    LaunchedEffect(running){val start=SystemClock.elapsedRealtime();while(running){elapsed=SystemClock.elapsedRealtime()-start;delay(1000)}}
    Column(Modifier.fillMaxWidth().animateContentSize(tween(220)),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.fillMaxWidth().clickable{expanded=!expanded}.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
            LineIcon("terminal",Modifier.size(16.dp),c.onSurfaceVariant)
            val seconds=(if(running)elapsed else execution.optLong("durationMs"))/1000
            Text((if(running)ui("Befehl wird ausgeführt") else if(execution.optString("phase")=="failed")ui("Befehl fehlgeschlagen") else ui("Befehl beendet"))+" · "+seconds+" s",Modifier.weight(1f),fontSize=12.sp,color=c.onSurfaceVariant)
            if(running)CircularProgressIndicator(Modifier.size(13.dp),strokeWidth=1.5.dp,color=c.onSurfaceVariant)
            LineIcon(if(expanded)"back" else "chevron",Modifier.size(14.dp),c.onSurfaceVariant)
        }
        AnimatedVisibility(expanded){Surface(color=c.surfaceVariant.copy(alpha=.55f),shape=RoundedCornerShape(16.dp)){
            SelectionContainer{Text(execution.optString("script"),Modifier.fillMaxWidth().heightIn(max=280.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(14.dp),fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=19.sp)}
        }}
    }
}

@Composable private fun ThinkingDots(){
    val motion=rememberInfiniteTransition(label="Denkanzeige")
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){repeat(3){i->
        val alpha by motion.animateFloat(.25f,1f,infiniteRepeatable(tween(500,delayMillis=i*140),RepeatMode.Reverse),label="Punkt $i")
        Box(Modifier.size(4.dp).alpha(alpha).background(MaterialTheme.colorScheme.primary,RoundedCornerShape(8.dp)))
    }}
}

@Composable private fun MessageView(model:AppModel,m:Message,isLast:Boolean,canAct:Boolean,onEdit:()->Unit,onRegenerate:()->Unit,onRead:()->Unit,onDownload:(String,String)->Unit,onFileEdit:(String)->Unit,onApprove:(String)->Unit,onRenew:(String)->Unit,onRepair:(String)->Unit){
    val clipboard=LocalClipboardManager.current;val user=m.role=="user";val c=MaterialTheme.colorScheme
    Column(Modifier.widthIn(max=840.dp).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp),horizontalAlignment=if(user)Alignment.End else Alignment.Start){
        if(!user)Row(verticalAlignment=Alignment.CenterVertically){SparkLogo(Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text(if(m.kind=="sandbox-result")ui("Sandbox-Ergebnis") else "ADIS KI",fontSize=12.sp,fontWeight=FontWeight.Bold);if(m.model.isNotBlank())Text("  ·  "+m.model,fontSize=10.sp,color=c.onSurfaceVariant)}
        if(!user)WorkTimeline(m.workSteps)
        if(!user)m.execution?.takeIf{it.optString("script").isNotBlank()}?.let{ExecutionIndicator(it)}
        if(user)Surface(color=if(c.background.luminance()<.5f)Color(0xFF0C203C)else c.secondaryContainer,shape=RoundedCornerShape(23.dp),modifier=Modifier.widthIn(max=680.dp)){
            SelectionContainer{Text(m.content,Modifier.padding(16.dp),fontSize=15.sp,lineHeight=23.sp)}
        }else Markdown(m.content)
        val downloads=m.artifacts.filter{file->file.optString("name").substringAfterLast('.').lowercase() in setOf("apk","zip","exe")}
        if(downloads.isNotEmpty())BuildDownloads(downloads,canAct,onDownload,onFileEdit)
        m.artifacts.filterNot{it in downloads}.forEach{file->val name=file.optString("name");if(generatedMediaMime(name)!=null)GeneratedMediaArtifact(model,file,m.generation,onDownload)else Panel{
            Text(name,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
            Text(formatBytes(file.optLong("size")),fontSize=11.sp,color=c.onSurfaceVariant)
            Row{Button(onClick={onDownload("/files/$name",name)}){Text(ui("Speichern"))};InstallApkButton(name);if(!name.endsWith(".apk",true)&&!name.endsWith(".exe",true))TextButton(onClick={onFileEdit(name)},enabled=canAct){Text(ui("Mit KI bearbeiten"))}}
        }}
        m.approvals.filter{it.optString("status")!="completed"}.forEach{approval->AnimatedVisibility(canAct){SandboxApprovalCard(approval,canAct,onApprove,onRenew,onRepair)}}
        if(m.sources.isNotEmpty())SourcesButton(m.sources)
        if(m.remembered>0)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){LineIcon("memory",Modifier.size(14.dp),c.primary);Text(ui("Erinnerung gespeichert"),color=c.onSurfaceVariant,fontSize=11.sp)}
        if(m.status!="completed")Text("Antwortstatus: ${m.status}",color=c.onSurfaceVariant,fontSize=10.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
            TextButton(onClick={clipboard.setText(AnnotatedString(m.content))},contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text(ui("Kopieren"),fontSize=10.sp,color=c.onSurfaceVariant)}
            if(user&&canAct)TextButton(onClick=onEdit,contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text(ui("Bearbeiten"),fontSize=10.sp,color=c.onSurfaceVariant)}
            if(!user){TextButton(onClick=onRead,contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text(ui("Vorlesen"),fontSize=10.sp,color=c.onSurfaceVariant)};if(isLast&&canAct)TextButton(onClick=onRegenerate,contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text(ui("Neu generieren"),fontSize=10.sp,color=c.onSurfaceVariant)}}
        }
    }
}

@Composable private fun BuildDownloads(files:List<JSONObject>,canAct:Boolean,onDownload:(String,String)->Unit,onEdit:(String)->Unit){
    val c=MaterialTheme.colorScheme
    val sorted=files.sortedBy{it.optString("name").endsWith(".zip",true)}
    Surface(color=c.surfaceContainer,shape=RoundedCornerShape(20.dp),border=BorderStroke(1.dp,c.outline.copy(alpha=.45f))){
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            sorted.forEachIndexed{index,file->
                val name=file.optString("name")
                val extension=name.substringAfterLast('.').uppercase()
                if(index>0)HorizontalDivider(color=c.outline.copy(alpha=.4f))
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    if(extension=="ZIP")LineIcon("folder",Modifier.size(24.dp),c.primary)else SparkLogo(Modifier.size(32.dp))
                    Column(Modifier.weight(1f)){
                        Text(name,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
                        Text(formatBytes(file.optLong("size")),fontSize=12.sp,color=c.onSurfaceVariant)
                    }
                }
                val save={onDownload("/files/$name",name)}
                if(extension=="ZIP"){
                    OutlinedButton(onClick=save,modifier=Modifier.fillMaxWidth()){Text(ui("ZIP herunterladen"))}
                    TextButton(onClick={onEdit(name)},enabled=canAct){Text(ui("Mit KI bearbeiten"))}
                }else{
                    Button(onClick=save,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=c.onSurface,contentColor=c.surface)){
                        Text("$extension herunterladen")
                    }
                    InstallApkButton(name)
                }
            }
        }
    }
}

@Composable private fun WorkTimeline(steps:List<JSONObject>){
    if(steps.isEmpty())return
    val groups=remember(steps){workGroups(steps)}
    groups.forEachIndexed { index,group ->
        key(group.steps.first().optString("id",index.toString())) {
            WorkReceiptGroup(group.steps)
            if(group.note.isNotBlank())SelectionContainer{
                Text(group.note,Modifier.fillMaxWidth(),fontSize=15.sp,lineHeight=23.sp,color=MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable private fun WorkReceiptGroup(steps:List<JSONObject>){
    val colors=MaterialTheme.colorScheme
    val clipboard=LocalClipboardManager.current
    var expanded by remember { mutableStateOf(false) }
    val running=steps.lastOrNull{it.optString("phase")=="requested"}
    val started=remember(running){runCatching{java.time.Instant.parse(running?.optString("started")).toEpochMilli()}.getOrNull()}
    var elapsed by remember(started){mutableLongStateOf(0L)}
    LaunchedEffect(started){if(started!=null)while(true){elapsed=(System.currentTimeMillis()-started).coerceAtLeast(0L)/1000;delay(1000)}}
    val failed=steps.count{it.optString("phase")=="failed"}
    val summary=when{
        running!=null->ui(running.optString("label"))+(if(started!=null)" · $elapsed s" else "")
        failed>0->"${steps.size} "+ui("Schritte")+" · $failed "+ui("fehlgeschlagen")
        steps.size==1->ui(steps.first().optString("label"))+ui(" · erledigt")
        else->"${steps.size} "+ui("Arbeitsschritte")
    }
    Column(Modifier.fillMaxWidth()){
        Row(Modifier.fillMaxWidth().clickable{expanded=!expanded}.heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
            LineIcon("terminal",Modifier.size(16.dp),colors.onSurfaceVariant)
            Text(summary,Modifier.weight(1f),fontSize=14.sp,color=if(failed>0)colors.error else colors.onSurfaceVariant)
            if(running!=null)CircularProgressIndicator(Modifier.size(13.dp),strokeWidth=1.5.dp)
            Icon(if(expanded)Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,if(expanded)ui("Schritte ausblenden") else ui("Schritte anzeigen"),tint=colors.onSurfaceVariant)
        }
        AnimatedVisibility(expanded){
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start=7.dp)){
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.outline.copy(alpha=.55f)))
                Column(Modifier.padding(start=16.dp,end=8.dp,bottom=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    steps.forEach { step ->
                        val phase=step.optString("phase")
                        val status=when(phase){"finished"->ui("Erledigt");"failed"->ui("Fehler");else->ui("Läuft")}
                        val time=step.optLong("durationMs",-1)
                        Text(ui(step.optString("label"))+" · "+status+(if(time>=1000)" · ${time/1000} s" else ""),
                            fontSize=13.sp,color=if(phase=="failed")colors.error else colors.onSurfaceVariant)
                        step.optString("detail").takeIf{it.isNotBlank()}?.let{detail->
                            SelectionContainer{Text(detail,fontSize=12.sp,color=colors.onSurfaceVariant)}
                            if(phase=="failed")TextButton(onClick={clipboard.setText(AnnotatedString(detail))}){Text(ui("Fehler kopieren"))}
                        }
                        step.optString("script").takeIf{it.isNotBlank()}?.let{script->
                            SelectionContainer{Text(script,Modifier.heightIn(max=170.dp).verticalScroll(rememberScrollState()),fontFamily=FontFamily.Monospace,fontSize=12.sp)}
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun SandboxApprovalCard(approval:JSONObject,canAct:Boolean,onApprove:(String)->Unit,onRenew:(String)->Unit,onRepair:(String)->Unit){
    val approvalId = approval.nonEmptyText("id") ?: return
    var confirm by remember(approvalId){mutableStateOf(false)}
    val storedStatus=approval.optString("status","pending")
    val expired=try{java.time.Instant.parse(approval.getString("expires")).isBefore(java.time.Instant.now())}catch(_:Exception){false}
    val status=if(storedStatus=="pending"&&expired)"expired" else storedStatus
    Panel{
        Text(ui("Windows-Skript"),fontWeight=FontWeight.SemiBold)
        Text(when(status){"completed"->ui("Ausgeführt. Ergebnis steht im Chat.");"running"->ui("Ausführung läuft …");"failed","expired","cancelled"->approval.optString("error",ui("Freigabe erneuern und erneut prüfen."));else->ui("Vorbereitet. Wird erst nach deiner Freigabe ausgeführt.")},fontSize=12.sp)
        if(status=="pending"&&approval.nonEmptyText("script")!=null&&!approval.has("error"))OutlinedButton(onClick={confirm=true},enabled=canAct){Text(ui("Skript prüfen und freigeben"))}
        if(status=="failed")OutlinedButton(onClick={onRepair(approvalId)},enabled=canAct){Text(ui("KI korrigieren lassen"))}
        if(status in listOf("expired","cancelled"))OutlinedButton(onClick={onRenew(approvalId)},enabled=canAct){Text(ui("Freigabe erneuern"))}
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(ui("Windows-Code ausführen?"))},text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text(ui("Hyper-V · kein Netzwerk · ")+(if(approval.optString("runner")=="windows_sandbox")ui("Windows Sandbox · 8,5 GiB RAM") else ui("Container · 4 GiB RAM · 2 CPUs"))+ui(" · maximal 15 Minuten plus Start"),fontSize=12.sp)
        Text(ui("Sprache: ")+approval.optString("language","powershell")+ui(" · bis 920 MiB pro Datei"),fontSize=12.sp)
        Text(ui("Eingabedateien: ")+(approval.optJSONArray("inputFiles")?.let{a->(0 until a.length()).joinToString(", "){a.getString(it)}}?.ifBlank{ui("Keine")}?:ui("Keine")),fontSize=12.sp)
        Text(approval.optString("script"),fontFamily=FontFamily.Monospace,fontSize=12.sp)
    }},confirmButton={TextButton(onClick={confirm=false;onApprove(approvalId)}){Text(ui("Ausführung erlauben"))}},dismissButton={TextButton(onClick={confirm=false}){Text(ui("Abbrechen"))}})
}

@Composable fun Markdown(text:String){
    val blocks=remember(text){text.split("```")};val clipboard=LocalClipboardManager.current;val colors=MaterialTheme.colorScheme
    Column(verticalArrangement=Arrangement.spacedBy(10.dp),modifier=Modifier.fillMaxWidth()){
        blocks.forEachIndexed{index,block->if(index%2==1){
            val language=block.substringBefore('\n').trim();val code=block.substringAfter('\n',"").trimEnd()
            Surface(color=colors.surfaceVariant.copy(alpha=.7f),shape=RoundedCornerShape(15.dp),modifier=Modifier.fillMaxWidth()){
                Column{Row(Modifier.fillMaxWidth().padding(start=14.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically){Text(language.ifBlank{ui("Code")},Modifier.weight(1f),fontSize=11.sp,color=colors.primary);TextButton(onClick={clipboard.setText(AnnotatedString(code))}){Text(ui("Code kopieren"),fontSize=10.sp)}}
                    HorizontalDivider(color=colors.outline.copy(alpha=.3f));SelectionContainer{Text(highlightCode(code,colors.primary,colors.onSurface),Modifier.horizontalScroll(rememberScrollState()).padding(14.dp),fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=19.sp)}
                }
            }
        }else if(block.isNotBlank()){
            SelectionContainer{Column(verticalArrangement=Arrangement.spacedBy(5.dp)){block.trim().split('\n').forEach{line->
                val heading=line.startsWith("#");val content=if(heading)line.trimStart('#',' ')else line
                Text(inlineMarkdown(content),fontSize=if(heading)19.sp else 15.sp,lineHeight=if(heading)26.sp else 24.sp,fontWeight=if(heading)FontWeight.SemiBold else FontWeight.Normal)
            }}}
        }}
    }
}
private fun inlineMarkdown(text:String):AnnotatedString=buildAnnotatedString{
    val regex=Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`");var start=0
    regex.findAll(text).forEach{m->append(text.substring(start,m.range.first));val bold=m.groups[1];withStyle(if(bold!=null)SpanStyle(fontWeight=FontWeight.Bold)else SpanStyle(fontFamily=FontFamily.Monospace)){append(bold?.value?:m.groups[2]!!.value)};start=m.range.last+1};append(text.substring(start))
}
private fun highlightCode(text:String,accent:Color,normal:Color):AnnotatedString=buildAnnotatedString{
    append(text);addStyle(SpanStyle(color=normal),0,text.length)
    Regex("\\b(fun|val|var|class|object|return|if|else|for|while|import|package|public|private|void|def|const|let|function|true|false|null)\\b|\"[^\"\\n]*\"").findAll(text).forEach{addStyle(SpanStyle(color=accent),it.range.first,it.range.last+1)}
}
