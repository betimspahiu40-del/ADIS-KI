package de.adis.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable fun ChatScreen(model:AppModel,onAttach:()->Unit,onSpeech:()->Unit,onVoice:()->Unit,onRead:(String)->Unit,onDownload:(String,String)->Unit) {
    val s=model.state;val colors=MaterialTheme.colorScheme;val list=key(s.chatId){rememberLazyListState()}
    val nearEnd by remember{derivedStateOf {val info=list.layoutInfo;(info.visibleItemsInfo.lastOrNull()?.index?:0)>=info.totalItemsCount-3}}
    val visibleMessages=remember(s.messages){val summarized=s.messages.map{it.executionId}.filter{it.isNotBlank()}.toSet();s.messages.withIndex().filter{it.value.kind!="sandbox-result"||it.value.id !in summarized}}
    LaunchedEffect(s.chatId){
        delay(60)
        if(s.messages.isNotEmpty()&&list.layoutInfo.totalItemsCount>0)list.scrollToItem(list.layoutInfo.totalItemsCount-1)
        snapshotFlow{Triple(model.state.messages.size,model.state.partial.length,model.state.execution?.optString("phase"))}.conflate().collect{
            if((model.state.messages.isNotEmpty()||model.state.streaming)&&nearEnd&&!list.isScrollInProgress){val count=list.layoutInfo.totalItemsCount;if(count>0)list.animateScrollToItem(count-1)}
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,contentPadding=PaddingValues(horizontal=20.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(22.dp),horizontalAlignment=Alignment.CenterHorizontally){
            if(s.messages.isEmpty()&&!s.streaming)item{
                Column(Modifier.widthIn(max=740.dp).fillMaxWidth().padding(top=24.dp),verticalArrangement=Arrangement.spacedBy(24.dp)){
                    Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(colors.primary.copy(alpha=.16f),colors.surface.copy(alpha=.3f))),RoundedCornerShape(28.dp)).border(1.dp,colors.primary.copy(alpha=.15f),RoundedCornerShape(28.dp)).padding(26.dp)){
                        Column(verticalArrangement=Arrangement.spacedBy(16.dp)){
                            Row(verticalAlignment=Alignment.CenterVertically){SparkLogo(Modifier.size(25.dp));Spacer(Modifier.width(9.dp));Text("DEIN RAUM FÜR IDEEN",fontSize=10.sp,letterSpacing=1.8.sp,color=colors.primary)}
                            Text("Was bauen\nwir heute?",fontWeight=FontWeight.Bold,fontSize=36.sp,lineHeight=42.sp)
                            Text("Denken. Entwickeln. Erschaffen.\nMit deiner KI auf deinem Laptop.",color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=21.sp)
                        }
                    }
                    Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                        Suggestion("01","Etwas verstehen","Erkläre mir einen schwierigen Begriff ganz einfach."){model.input("Erkläre mir Schritt für Schritt, wie ein KI-Sprachmodell funktioniert. Erkläre es anschließend wie für die 5. Klasse.")}
                        Suggestion("02","Code entwickeln","Eine Idee gemeinsam in Code verwandeln."){model.input("Hilf mir, ein kleines Programm zu planen. Frage mich zuerst, was es können soll und auf welchem Gerät es laufen soll.")}
                        Suggestion("03","Dateien erstellen","Direkt im Chat erstellen und herunterladen."){model.input("Erstelle mir eine Textdatei mit einem kurzen Lernplan und hänge sie zum Download an.")}
                    }
                    if(!s.connected)TextButton(onClick={model.page("Einstellungen")}){Text("Laptop verbinden und loslegen →")}
                }
            }
            itemsIndexed(visibleMessages,key={_,entry->entry.value.id.ifBlank{entry.index.toString()+entry.value.role}}){_,entry->
                val message=entry.value;val index=entry.index
                MessageView(message,isLast=index==s.messages.lastIndex,canAct=!s.streaming&&!s.sandboxBusy,onEdit={model.edit(index)},onRegenerate={model.send(true)},onRead={onRead(message.content)},onDownload=onDownload,onFileEdit={name->model.input("Bearbeite die Datei $name: ")},onApprove=model::executeSandbox,onRenew=model::renewSandbox,onRepair=model::repairSandbox)
            }
            if(s.streaming)item{Column(Modifier.fillMaxWidth().widthIn(max=840.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){SparkLogo(Modifier.size(18.dp));Spacer(Modifier.width(9.dp));Text("ADIS KI",fontSize=12.sp,fontWeight=FontWeight.SemiBold);Spacer(Modifier.width(12.dp));ThinkingDots()}
                AnimatedVisibility(s.execution!=null&&s.partial.isEmpty(),enter=fadeIn(tween(160)),exit=fadeOut(tween(120))){s.execution?.let{ExecutionIndicator(it)}}
                if(s.partial.isNotEmpty())Markdown(s.partial)
                else if(s.execution==null)Text(s.activity.ifBlank { "Antwort wird vorbereitet …" },color=colors.onSurfaceVariant,fontSize=13.sp)
            }}
            item(key="conversation-tail"){Spacer(Modifier.height(1.dp))}
        }
        Surface(color=colors.background) {
            Column(Modifier.widthIn(max=840.dp).fillMaxWidth().padding(horizontal=14.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                AnimatedVisibility(s.editIndex>=0){Row(verticalAlignment=Alignment.CenterVertically){Text("Nachricht bearbeiten · spätere Antworten werden ersetzt",Modifier.weight(1f),fontSize=11.sp,color=colors.primary);IconButton(onClick={model.cancelEdit()}){Icon(Icons.Outlined.Close,"Bearbeitung abbrechen",Modifier.size(18.dp))}}}
                if(s.preparingMedia)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){CircularProgressIndicator(Modifier.size(15.dp),strokeWidth=2.dp);Text("Anhang wird vorbereitet …",fontSize=12.sp,color=colors.onSurfaceVariant)}
                if(s.mediaFrames.isNotEmpty())Text("Video-Stichprobe · "+s.mediaFrames.size+" Einzelbilder · ohne Ton",fontSize=11.sp,color=colors.onSurfaceVariant)
                if(s.attachments.isNotEmpty())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){s.attachments.forEach{name->InputChip(selected=true,onClick={model.removeAttachment(name)},label={Text(name.takeLast(22),fontSize=11.sp)},trailingIcon={Icon(Icons.Outlined.Close,"Anhang entfernen",Modifier.size(14.dp))})}}
                Surface(color=colors.surface,shape=RoundedCornerShape(24.dp),border=BorderStroke(1.dp,colors.outline.copy(alpha=.6f)),modifier=Modifier.animateContentSize()){
                    Column {
                        TextField(value=s.input,onValueChange=model::input,modifier=Modifier.fillMaxWidth(),placeholder={Text("Frag ADIS KI …",fontSize=15.sp)},maxLines=5,enabled=true,
                            colors=TextFieldDefaults.colors(focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,disabledContainerColor=Color.Transparent,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent))
                        Row(Modifier.fillMaxWidth().padding(start=16.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically){Text(s.model,Modifier.weight(1f),fontSize=11.sp,color=colors.onSurfaceVariant,maxLines=1);EffortControl(s.settings.optString("reasoningLevel","medium"),s.model,s.speedMode,!s.streaming,model::effort,model::speed)}
                        Row(Modifier.fillMaxWidth().padding(start=4.dp,end=10.dp,bottom=7.dp),verticalAlignment=Alignment.CenterVertically){
                            IconButton(onClick=onAttach,enabled=!s.streaming&&!s.preparingMedia&&s.connected){Icon(Icons.Outlined.Add,"Datei, Bild oder Video anhängen",Modifier.size(23.dp))}
                            FilledIconButton(onClick=onVoice,enabled=s.connected&&!s.streaming&&!s.sandboxBusy,modifier=Modifier.size(36.dp).semantics{contentDescription="Sprachmodus öffnen"},colors=IconButtonDefaults.filledIconButtonColors(containerColor=colors.primary,contentColor=colors.onPrimary)){VoiceMicIcon(false,colors.onPrimary)}
                            TextButton(onClick=onSpeech,enabled=!s.streaming){Text("Diktat",fontSize=12.sp,color=colors.onSurfaceVariant)}
                            Spacer(Modifier.weight(1f))
                            FilledIconButton(onClick={if(s.streaming)model.cancel()else model.send()},enabled=s.streaming||(!s.sandboxBusy&&!s.preparingMedia&&s.input.isNotBlank()&&s.connected),shape=RoundedCornerShape(14.dp),modifier=Modifier.size(42.dp)){
                                if(s.streaming)Icon(Icons.Outlined.Close,"Antwort abbrechen",Modifier.size(21.dp))else Icon(Icons.AutoMirrored.Outlined.Send,"Nachricht senden",Modifier.size(21.dp))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){ContextMeter(s.contextUsage,s.settings.optInt("num_ctx",4096));Text("Lokale KI kann Fehler machen. Prüfe wichtige Angaben.",Modifier.weight(1f),fontSize=10.sp,color=colors.onSurfaceVariant)}
            }
        }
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
            Text((if(running)"Windows-Skript wird ausgeführt" else "Ausgeführt · Windows-Skript")+" · "+seconds+" s",Modifier.weight(1f),fontSize=12.sp,color=c.onSurfaceVariant)
            if(running)CircularProgressIndicator(Modifier.size(13.dp),strokeWidth=1.5.dp,color=c.onSurfaceVariant)
            LineIcon(if(expanded)"back" else "chevron",Modifier.size(14.dp),c.onSurfaceVariant)
        }
        AnimatedVisibility(expanded){Surface(color=c.surfaceVariant.copy(alpha=.55f),shape=RoundedCornerShape(16.dp)){
            SelectionContainer{Text(execution.optString("script"),Modifier.fillMaxWidth().heightIn(max=280.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(14.dp),fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=19.sp)}
        }}
    }
}

@Composable private fun Suggestion(number:String,title:String,description:String,onClick:()->Unit){
    val c=MaterialTheme.colorScheme
    Surface(onClick=onClick,color=c.surface,shape=RoundedCornerShape(18.dp),border=BorderStroke(1.dp,c.outline.copy(alpha=.3f))){Row(Modifier.fillMaxWidth().padding(17.dp),verticalAlignment=Alignment.CenterVertically){Text(number,color=c.primary,fontSize=11.sp,fontFamily=FontFamily.Monospace);Spacer(Modifier.width(16.dp));Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){Text(title,fontWeight=FontWeight.Medium,fontSize=14.sp);Text(description,color=c.onSurfaceVariant,fontSize=11.sp)};Text("↗",fontSize=19.sp,color=c.onSurfaceVariant)}}
}

@Composable private fun ThinkingDots(){
    val motion=rememberInfiniteTransition(label="Denkanzeige")
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){repeat(3){i->
        val alpha by motion.animateFloat(.25f,1f,infiniteRepeatable(tween(500,delayMillis=i*140),RepeatMode.Reverse),label="Punkt $i")
        Box(Modifier.size(4.dp).alpha(alpha).background(MaterialTheme.colorScheme.primary,RoundedCornerShape(8.dp)))
    }}
}

@Composable private fun MessageView(m:Message,isLast:Boolean,canAct:Boolean,onEdit:()->Unit,onRegenerate:()->Unit,onRead:()->Unit,onDownload:(String,String)->Unit,onFileEdit:(String)->Unit,onApprove:(String)->Unit,onRenew:(String)->Unit,onRepair:(String)->Unit){
    val clipboard=LocalClipboardManager.current;val user=m.role=="user";val c=MaterialTheme.colorScheme
    Column(Modifier.widthIn(max=840.dp).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp),horizontalAlignment=if(user)Alignment.End else Alignment.Start){
        if(!user)Row(verticalAlignment=Alignment.CenterVertically){SparkLogo(Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text(if(m.kind=="sandbox-result")"Sandbox-Ergebnis" else "ADIS KI",fontSize=12.sp,fontWeight=FontWeight.Bold);if(m.model.isNotBlank())Text("  ·  "+m.model,fontSize=10.sp,color=c.onSurfaceVariant)}
        if(user)Surface(color=c.surfaceVariant,shape=RoundedCornerShape(21.dp,21.dp,5.dp,21.dp),modifier=Modifier.widthIn(max=680.dp)){
            SelectionContainer{Text(m.content,Modifier.padding(16.dp),fontSize=15.sp,lineHeight=23.sp)}
        }else Markdown(m.content)
        m.artifacts.forEach{file->val name=file.getString("name");Panel{
            Text(name,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
            Text(formatBytes(file.optLong("size")),fontSize=11.sp,color=c.onSurfaceVariant)
            Row{Button(onClick={onDownload("/files/$name",name)}){Text("Speichern")};InstallApkButton(name);if(!name.endsWith(".apk",true)&&!name.endsWith(".exe",true))TextButton(onClick={onFileEdit(name)},enabled=canAct){Text("Mit KI bearbeiten")}}
        }}
        m.approvals.filter{it.optString("status")!="completed"}.forEach{approval->AnimatedVisibility(canAct){SandboxApprovalCard(approval,canAct,onApprove,onRenew,onRepair)}}
        if(m.sources.isNotEmpty())SourcesButton(m.sources)
        if(m.remembered>0)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){LineIcon("memory",Modifier.size(14.dp),c.primary);Text("Erinnerung gespeichert",color=c.onSurfaceVariant,fontSize=11.sp)}
        if(m.status!="completed")Text("Antwortstatus: ${m.status}",color=c.onSurfaceVariant,fontSize=10.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
            TextButton(onClick={clipboard.setText(AnnotatedString(m.content))},contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text("Kopieren",fontSize=10.sp,color=c.onSurfaceVariant)}
            if(user&&canAct)TextButton(onClick=onEdit,contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text("Bearbeiten",fontSize=10.sp,color=c.onSurfaceVariant)}
            if(!user){TextButton(onClick=onRead,contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text("Vorlesen",fontSize=10.sp,color=c.onSurfaceVariant)};if(isLast&&canAct)TextButton(onClick=onRegenerate,contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text("Neu generieren",fontSize=10.sp,color=c.onSurfaceVariant)}}
        }
    }
}

@Composable private fun SandboxApprovalCard(approval:JSONObject,canAct:Boolean,onApprove:(String)->Unit,onRenew:(String)->Unit,onRepair:(String)->Unit){
    var confirm by remember(approval.getString("id")){mutableStateOf(false)}
    val storedStatus=approval.optString("status","pending")
    val expired=try{java.time.Instant.parse(approval.getString("expires")).isBefore(java.time.Instant.now())}catch(_:Exception){false}
    val status=if(storedStatus=="pending"&&expired)"expired" else storedStatus
    Panel{
        Text("Windows-Skript",fontWeight=FontWeight.SemiBold)
        Text(when(status){"completed"->"Ausgeführt. Ergebnis steht im Chat.";"running"->"Ausführung läuft …";"failed","expired","cancelled"->approval.optString("error","Freigabe erneuern und erneut prüfen.");else->"Vorbereitet. Wird erst nach deiner Freigabe ausgeführt."},fontSize=12.sp)
        if(status=="pending")OutlinedButton(onClick={confirm=true},enabled=canAct){Text("Skript prüfen und freigeben")}
        if(status=="failed")OutlinedButton(onClick={onRepair(approval.getString("id"))},enabled=canAct){Text("KI korrigieren lassen")}
        if(status in listOf("expired","cancelled"))OutlinedButton(onClick={onRenew(approval.getString("id"))},enabled=canAct){Text("Freigabe erneuern")}
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Windows-Code ausführen?")},text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("Hyper-V · kein Netzwerk · 2 GiB RAM · "+(if(approval.optString("runner")=="windows_sandbox")"Windows Sandbox" else "Container · 2 CPUs")+" · maximal 15 Minuten plus Start",fontSize=12.sp)
        Text("Sprache: "+approval.optString("language","powershell")+" · bis 920 MiB pro Datei",fontSize=12.sp)
        Text("Eingabedateien: "+(approval.optJSONArray("inputFiles")?.let{a->(0 until a.length()).joinToString(", "){a.getString(it)}}?.ifBlank{"Keine"}?:"Keine"),fontSize=12.sp)
        Text(approval.getString("script"),fontFamily=FontFamily.Monospace,fontSize=12.sp)
    }},confirmButton={TextButton(onClick={confirm=false;onApprove(approval.getString("id"))}){Text("Ausführung erlauben")}},dismissButton={TextButton(onClick={confirm=false}){Text("Abbrechen")}})
}

@Composable fun Markdown(text:String){
    val blocks=remember(text){text.split("```")};val clipboard=LocalClipboardManager.current;val colors=MaterialTheme.colorScheme
    Column(verticalArrangement=Arrangement.spacedBy(10.dp),modifier=Modifier.fillMaxWidth()){
        blocks.forEachIndexed{index,block->if(index%2==1){
            val language=block.substringBefore('\n').trim();val code=block.substringAfter('\n',"").trimEnd()
            Surface(color=colors.surfaceVariant.copy(alpha=.7f),shape=RoundedCornerShape(15.dp),modifier=Modifier.fillMaxWidth()){
                Column{Row(Modifier.fillMaxWidth().padding(start=14.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically){Text(language.ifBlank{"Code"},Modifier.weight(1f),fontSize=11.sp,color=colors.primary);TextButton(onClick={clipboard.setText(AnnotatedString(code))}){Text("Code kopieren",fontSize=10.sp)}}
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
