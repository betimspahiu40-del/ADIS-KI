package de.adis.ai

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.view.WindowCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val model:AppModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AdisApp(model) }
        if(intent.getBooleanExtra("control",false))model.page("Handy-Steuerung")
    }
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);if(intent.getBooleanExtra("control",false))model.page("Handy-Steuerung")}
    override fun onStart(){super.onStart();model.networkResume()}
    override fun onStop(){model.networkPause();super.onStop()}
}

@Composable fun SparkLogo(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Canvas(modifier.size(32.dp)) {
        val w=size.width;val h=size.height
        val p=Path().apply { moveTo(w*.5f,0f);lineTo(w*.63f,h*.36f);lineTo(w,h*.5f);lineTo(w*.63f,h*.64f);lineTo(w*.5f,h);lineTo(w*.37f,h*.64f);lineTo(0f,h*.5f);lineTo(w*.37f,h*.36f);close() }
        drawPath(p,color)
        drawCircle(Color(0xFF0B1019),w*.095f,Offset(w*.5f,h*.5f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun AdisApp(model: AppModel) {
    val s=model.state
    val dark=when(s.theme){"Hell"->false;"System"->isSystemInDarkTheme();else->true}
    val accent=when(s.accent){"Violett"->Color(0xFFB7A1FF);"Blau"->Color(0xFF8AB9FF);else->Color(0xFF62E4BC)}
    val animatedAccent by animateColorAsState(accent,tween(220),label="Akzent")
    val colors=if(dark) darkColorScheme(primary=animatedAccent,secondaryContainer=animatedAccent.copy(alpha=.14f),onSecondaryContainer=animatedAccent,onPrimary=Color(0xFF09271E),background=Color(0xFF0D1014),surface=Color(0xFF171B21),surfaceContainer=Color(0xFF1C2128),surfaceVariant=Color(0xFF242A33),onSurface=Color(0xFFEFF2F6),onSurfaceVariant=Color(0xFF9DA6B3),outline=Color(0xFF414A57))
        else lightColorScheme(primary=when(s.accent){"Violett"->Color(0xFF6444C4);"Blau"->Color(0xFF245FAC);else->Color(0xFF10785D)},background=Color(0xFFF5F8FC),surface=Color.White,surfaceContainer=Color(0xFFEBF1F8),surfaceVariant=Color(0xFFE6EDF5))
    MaterialTheme(colorScheme=colors, typography=AdisTypography, shapes=Shapes(small=RoundedCornerShape(12.dp),medium=RoundedCornerShape(18.dp),large=RoundedCornerShape(26.dp))) {
        val context=LocalContext.current;val scope=rememberCoroutineScope();val drawer=rememberDrawerState(DrawerValue.Closed)
        SideEffect{(context as? android.app.Activity)?.window?.let{window->WindowCompat.getInsetsController(window,window.decorView).apply{isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark}}}
        val parentPage=when(s.page){"Speicher","Memory","Training","Handy-Steuerung"->"Einstellungen";"Speicher-Dateien","Speicher-Bilder"->"Speicher";else->null}
        val controlTaps=remember{HiddenTapGate()}
        val titleTap={if(controlTaps.tap(android.os.SystemClock.elapsedRealtime()))model.page("Handy-Steuerung")}
        BackHandler(enabled=parentPage!=null&&drawer.currentValue==DrawerValue.Closed){parentPage?.let(model::page)}
        val snack=remember{SnackbarHostState()};var downloadPath by rememberSaveable{mutableStateOf("")};var uploadAttach by rememberSaveable{mutableStateOf(false)}
        val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->if(uri!=null)model.download(downloadPath,uri)}
        val upload=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)model.upload(uri,uploadAttach)}
        val speech=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
            if(result.resultCode==RESULT_OK_CODE)result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let{model.input(s.input+it)}
        }
        val neuralSpeech=remember{NeuralSpeech(context)};var readJob by remember{mutableStateOf<kotlinx.coroutines.Job?>(null)}
        var voiceOpen by rememberSaveable{mutableStateOf(false)}
        DisposableEffect(neuralSpeech){onDispose{neuralSpeech.stop()}}
        LaunchedEffect(s.connected){if(s.connected)try{neuralSpeech.prepare(model.connection)}catch(_:Exception){}}
        LaunchedEffect(s.notice){s.notice?.let{snack.showSnackbar(it);model.notice(null)}}
        val download:(String,String)->Unit={path,name->downloadPath=path;export.launch(name)}
        val pick:(Boolean)->Unit={attach->uploadAttach=attach;upload.launch(arrayOf("*/*"))}
        ModalNavigationDrawer(drawerState=drawer,drawerContent={
            ModalDrawerSheet(modifier=Modifier.widthIn(max=330.dp).fillMaxHeight()) {
                var query by remember{mutableStateOf("")}
                Row(Modifier.padding(24.dp),verticalAlignment=Alignment.CenterVertically){SparkLogo();Spacer(Modifier.width(12.dp));Column{Text("ADIS KI",Modifier.clickable(onClick=titleTap),fontWeight=FontWeight.Bold,fontSize=22.sp);Text("Dein lokaler KI-Workspace",fontSize=11.sp,color=colors.onSurfaceVariant)}}
                Button(onClick={model.newChat();scope.launch{drawer.close()}},Modifier.padding(horizontal=16.dp).fillMaxWidth(),shape=RoundedCornerShape(14.dp)){Icon(Icons.Outlined.Add,null);Spacer(Modifier.width(8.dp));Text("Neuer Chat")}
                OutlinedTextField(query,{query=it},Modifier.padding(16.dp).fillMaxWidth(),placeholder={Text("Chats durchsuchen")},singleLine=true,leadingIcon={Icon(Icons.Outlined.Search,null)})
                LazyColumn(Modifier.weight(1f).padding(horizontal=10.dp)) {
                    item{Text("VERLÄUFE",Modifier.padding(12.dp),fontSize=10.sp,letterSpacing=2.sp,color=colors.onSurfaceVariant)}
                    items(s.chats.filter{it.title.contains(query,true)},key={it.id}){chat->
                        var menu by remember{mutableStateOf(false)};var rename by remember{mutableStateOf(false)};var title by remember(chat.title){mutableStateOf(chat.title)};var delete by remember{mutableStateOf(false)}
                        Surface(color=if(s.chatId==chat.id)colors.surfaceVariant else Color.Transparent,shape=RoundedCornerShape(12.dp)){
                            Row(Modifier.fillMaxWidth().clickable{model.openChat(chat.id);scope.launch{drawer.close()}}.padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                Text((if(chat.pinned)"★  " else "")+chat.title,Modifier.weight(1f),maxLines=2,fontSize=13.sp)
                                Box{IconButton(onClick={menu=true}){Icon(Icons.Outlined.MoreVert,"Chat-Aktionen",Modifier.size(18.dp))};DropdownMenu(menu,{menu=false}){
                                    DropdownMenuItem(text={Text("Umbenennen")},onClick={rename=true;menu=false})
                                    DropdownMenuItem(text={Text(if(chat.pinned)"Lösen" else "Anheften")},onClick={model.pin(chat);menu=false})
                                    DropdownMenuItem(text={Text("Exportieren")},onClick={download("/chats/${chat.id}/export","ADIS-Chat.json");menu=false})
                                    DropdownMenuItem(text={Text("Löschen")},onClick={delete=true;menu=false})
                                }}
                            }
                        }
                        if(rename)AlertDialog(onDismissRequest={rename=false},title={Text("Chat umbenennen")},text={OutlinedTextField(title,{title=it},singleLine=true)},confirmButton={TextButton(onClick={model.rename(chat,title);rename=false}){Text("Speichern")}},dismissButton={TextButton(onClick={rename=false}){Text("Abbrechen")}})
                        if(delete)ConfirmDialog("Chat löschen?",chat.title,{model.delete(chat);delete=false},{delete=false})
                    }
                    item{HorizontalDivider(Modifier.padding(vertical=16.dp));listOf("Speicher","Modelle","Studio","Memory","Tools","Outlook","Sandbox","Zeitpläne").forEach{page->
                        NavigationDrawerItem(label={Text(page)},selected=s.page==page,onClick={model.page(page);scope.launch{drawer.close()}},modifier=Modifier.padding(vertical=1.dp))
                    }}
                }
                Text("v${BuildConfig.VERSION_NAME} · Lokal auf deinem Laptop",Modifier.padding(20.dp),fontSize=11.sp,color=colors.onSurfaceVariant)
            }
        }) {
            Scaffold(containerColor=colors.background,snackbarHost={SnackbarHost(snack)},topBar={
                TopAppBar(title={Column{Text(when(s.page){"Chat"->"ADIS KI";"Memory"->"Erinnerungen";"Speicher-Dateien"->"Dateien";"Speicher-Bilder"->"Bilder";"Training"->"Daten & Freigabe";else->s.page},modifier=Modifier.clickable(enabled=s.page=="Chat",onClick=titleTap),fontSize=20.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.6).sp);Row(verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(5.dp).background(if(s.connected)colors.primary else colors.outline,RoundedCornerShape(10.dp)));Spacer(Modifier.width(5.dp));Text(s.status,fontSize=10.sp,color=colors.onSurfaceVariant,maxLines=1)}}},navigationIcon={IconButton(onClick={if(parentPage!=null)model.page(parentPage)else scope.launch{drawer.open()}}){if(parentPage!=null)LineIcon("back",label="Zurück")else Icon(Icons.Outlined.Menu,"Menü")}},actions={
                    if(s.page=="Chat")TextButton(onClick={model.page("Modelle")}){Text(s.model.ifBlank{"Modell wählen"}.take(20),maxLines=1,fontSize=12.sp)}
                    IconButton(onClick={model.newChat()}){Icon(Icons.Outlined.Add,"Neuer Chat")}
                },colors=TopAppBarDefaults.topAppBarColors(containerColor=colors.background))
            },bottomBar={
                NavigationBar(containerColor=colors.surface,tonalElevation=0.dp){
                    listOf(Triple("Chat",Icons.Outlined.Email,"Chat"),Triple("Work",Icons.Outlined.Build,"Work"),Triple("Dateien",Icons.AutoMirrored.Outlined.List,"Dateien"),Triple("Einstellungen",Icons.Outlined.Settings,"Setup")).forEach{(page,icon,label)->
                        NavigationBarItem(selected=s.page==page||(page=="Einstellungen"&&s.page in listOf("Speicher","Speicher-Dateien","Speicher-Bilder","Memory","Training"))||(page=="Dateien"&&s.page=="Studio"),onClick={model.page(page)},icon={Icon(icon,label,Modifier.size(21.dp))},label={Text(label,fontSize=11.sp)})
                    }
                }
            }){padding->
                Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    AnimatedContent(targetState=s.page,transitionSpec={ (fadeIn(tween(180))+slideInHorizontally(tween(220)){it/35}) togetherWith fadeOut(tween(100)) },label="Seitenwechsel"){page->
                        when(page){
                            "Chat"->ChatScreen(model,onAttach={pick(true)},onSpeech={try{speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,"de-DE").putExtra(RecognizerIntent.EXTRA_PROMPT,"ADIS KI · System-Spracherkennung"))}catch(_:ActivityNotFoundException){model.notice("Kein Spracherkennungsdienst installiert")}},onVoice={readJob?.cancel();neuralSpeech.stop();voiceOpen=true},onRead={text->if(readJob?.isActive==true){readJob?.cancel();neuralSpeech.stop()}else readJob=scope.launch{try{neuralSpeech.say(model.connection,text)}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){model.notice(e.message?:"Piper-Stimme nicht verfügbar")}}},onDownload=download)
                            "Work"->WorkScreen(model)
                            "Dateien","Studio"->FilesScreen(model,page=="Studio",download,{pick(false)})
                            "Modelle"->ModelsScreen(model)
                            "Memory"->MemoryScreen(model)
                            "Speicher"->StorageScreen(model,null,download)
                            "Speicher-Dateien"->StorageScreen(model,"files",download)
                            "Speicher-Bilder"->StorageScreen(model,"images",download)
                            "Training"->TrainingScreen(model,download)
                            "Handy-Steuerung"->PhoneControlScreen(model)
                            "Tools"->ToolsScreen(model)
                            "Outlook"->OutlookScreen(model)
                            "Sandbox"->SandboxScreen(model)
                            "Zeitpläne"->SchedulesScreen(model)
                            else->SettingsScreen(model)
                        }
                    }
                }
            }
        }
        if(voiceOpen)VoiceScreen(model,neuralSpeech){voiceOpen=false}
    }
}
private const val RESULT_OK_CODE=-1

@Composable fun ConfirmDialog(title:String,text:String,yes:()->Unit,no:()->Unit){AlertDialog(onDismissRequest=no,title={Text(title)},text={Text(text)},confirmButton={TextButton(onClick=yes){Text("Bestätigen")}},dismissButton={TextButton(onClick=no){Text("Abbrechen")}})}

@Composable fun PageColumn(content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp).widthIn(max=840.dp),verticalArrangement=Arrangement.spacedBy(16.dp),content=content)
}
@Composable fun PageTitle(eyebrow:String,title:String,description:String){Column(verticalArrangement=Arrangement.spacedBy(7.dp)){Text(eyebrow.uppercase(),fontSize=10.sp,letterSpacing=2.sp,color=MaterialTheme.colorScheme.primary);Text(title,fontSize=30.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.9).sp);Text(description,color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=13.sp,lineHeight=20.sp)}}
@Composable fun Panel(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){Surface(modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(20.dp),border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.23f))){Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)}}
