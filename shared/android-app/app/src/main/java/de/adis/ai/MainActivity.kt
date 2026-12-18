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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import java.util.Locale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    private val model:AppModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AdisApp(model) }
        if(intent.getBooleanExtra("control",false))model.page("Handy-Steuerung")
        if(intent.getBooleanExtra("phoneConnect",false))model.page("Phone Connect")
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        if(intent.getBooleanExtra("control",false))model.page("Handy-Steuerung")
        if(intent.getBooleanExtra("phoneConnect",false))model.page("Phone Connect")
    }
    override fun onStart(){super.onStart();model.networkResume()}
    override fun onStop(){model.networkPause();super.onStop()}
}

@Composable fun SparkLogo(modifier: Modifier = Modifier) {
    Image(androidx.compose.ui.res.painterResource(R.drawable.adis_brand), null,
        modifier.size(32.dp).clip(RoundedCornerShape(24)))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun AdisApp(model: AppModel) {
    val s=model.state
    val dark=when(s.theme){"Hell"->false;"System"->isSystemInDarkTheme();else->true}
    val accent=when(s.accent){"Violett"->Color(0xFFB7A1FF);"Blau"->Color(0xFF8AB9FF);else->Color(0xFF62E4BC)}
    val animatedAccent by animateColorAsState(accent,tween(220),label="Akzent")
    val colors=if(dark) darkColorScheme(primary=animatedAccent,secondaryContainer=animatedAccent.copy(alpha=.14f),onSecondaryContainer=animatedAccent,onPrimary=Color(0xFF09271E),background=Color(0xFF000000),surface=Color(0xFF151515),surfaceContainer=Color(0xFF222222),surfaceVariant=Color(0xFF303030),onSurface=Color(0xFFEFF2F6),onSurfaceVariant=Color(0xFFAEAEAF),outline=Color(0xFF595959))
        else lightColorScheme(primary=when(s.accent){"Violett"->Color(0xFF6444C4);"Blau"->Color(0xFF245FAC);else->Color(0xFF10785D)},background=Color(0xFFF5F8FC),surface=Color.White,surfaceContainer=Color(0xFFEBF1F8),surfaceVariant=Color(0xFFE6EDF5))
    MaterialTheme(colorScheme=colors, typography=AdisTypography, shapes=Shapes(small=RoundedCornerShape(12.dp),medium=RoundedCornerShape(18.dp),large=RoundedCornerShape(26.dp))) {
        val context=LocalContext.current;val scope=rememberCoroutineScope();val drawer=rememberDrawerState(DrawerValue.Closed)
        SideEffect{(context as? android.app.Activity)?.window?.let{window->WindowCompat.getInsetsController(window,window.decorView).apply{isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark}}}
        val parentPage=when(s.page){"Einstellungen"->"Chat";"Speicher","Memory","Training","Handy-Steuerung"->"Einstellungen";"Speicher-Dateien","Speicher-Bilder"->"Speicher";"Phone Connect","Verbindung"->"Chat";else->null}
        val controlTaps=remember{HiddenTapGate()}
        val titleTap={if(controlTaps.tap(android.os.SystemClock.elapsedRealtime()))model.page("Handy-Steuerung")}
        BackHandler(enabled=parentPage!=null&&drawer.currentValue==DrawerValue.Closed){parentPage?.let(model::page)}
        BackHandler(enabled=drawer.isOpen){scope.launch{drawer.close()}}
        val snack=remember{SnackbarHostState()};var downloadPath by rememberSaveable{mutableStateOf("")};var uploadAttach by rememberSaveable{mutableStateOf(false)}
        val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->if(uri!=null)model.download(downloadPath,uri)}
        val upload=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)model.upload(uri,uploadAttach)}
        val speech=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
            if(result.resultCode==RESULT_OK_CODE)result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let{model.input(s.input+it)}
        }
        val neuralSpeech=remember{NeuralSpeech(context)};var readJob by remember{mutableStateOf<kotlinx.coroutines.Job?>(null)}
        var showInfo by rememberSaveable{mutableStateOf(false)}
        var voiceOpen by rememberSaveable{mutableStateOf(false)}
        DisposableEffect(neuralSpeech){onDispose{neuralSpeech.stop()}}
        LaunchedEffect(s.notice){s.notice?.let{snack.showSnackbar(ui(it));model.notice(null)}}
        val download:(String,String)->Unit={path,name->downloadPath=path;export.launch(name)}
        val pick:(Boolean)->Unit={attach->uploadAttach=attach;upload.launch(arrayOf("*/*"))}
        if(showInfo)AlertDialog(
            onDismissRequest={showInfo=false},
            title={Text("ADIS KI "+BuildConfig.VERSION_NAME)},
            text={Text(listOf(ui(s.status),s.model).filter{it.isNotBlank()}.joinToString("\n"))},
            confirmButton={TextButton(onClick={showInfo=false}){Text(ui("Schließen"))}}
        )
        ModalNavigationDrawer(drawerState=drawer,drawerContent={
            ModalDrawerSheet(
                modifier=Modifier.widthIn(max=420.dp).fillMaxWidth(.94f).fillMaxHeight().imePadding(),
                drawerContainerColor=colors.surface,
                drawerShape=RoundedCornerShape(topEnd=26.dp,bottomEnd=26.dp)
            ) {
                Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(colors.surfaceVariant.copy(alpha=.65f),colors.background.copy(alpha=.45f),colors.surface)))) {
                var moreOpen by rememberSaveable{mutableStateOf(false)}
                var query by rememberSaveable{mutableStateOf("")}
                var searchOpen by rememberSaveable{mutableStateOf(false)}
                val searchFocus=remember{FocusRequester()}
                val focus=LocalFocusManager.current
                val navigate:(String)->Unit={page->
                    focus.clearFocus()
                    model.page(page)
                    scope.launch{drawer.close()}
                }
                val history=remember(s.chats,query){historySections(s.chats.filter{it.title.contains(query.trim(),true)})}
                val historyList=androidx.compose.foundation.lazy.rememberLazyListState()
                LaunchedEffect(query,searchOpen){if(searchOpen)historyList.scrollToItem(0)}
                LazyColumn(Modifier.weight(1f).padding(horizontal=16.dp),state=historyList,contentPadding=PaddingValues(vertical=14.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    if(!searchOpen)item{
                        Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(ui("Verlauf"),Modifier.weight(1f).clickable(onClick=titleTap),color=colors.onSurfaceVariant,fontWeight=FontWeight.Medium,fontSize=15.sp)
                            IconButton(onClick={navigate("Phone Connect")}){LineIcon("laptop",label="Phone Connect")}
                        }
                        listOf("Startseite" to Icons.Outlined.Home,"Werkzeuge" to Icons.Outlined.Build,"Mehr" to Icons.Outlined.Menu).forEach{(label,icon)->
                            Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clickable{
                                when(label){"Startseite"->navigate("Chat");"Werkzeuge"->navigate("Tools");else->moreOpen=!moreOpen}
                            }.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
                                if(label=="Mehr")LineIcon("grid",Modifier.size(25.dp),colors.onSurface) else Icon(icon,null,Modifier.size(25.dp))
                                Text(ui(label),fontSize=22.sp,fontWeight=FontWeight.Medium)
                            }
                        }
                    }
                    if(moreOpen&&!searchOpen)items(listOf("Speicher","Modelle","Studio","Memory","Outlook","Sandbox","Zeitpläne")){page->
                        NavigationDrawerItem(label={Text(ui(page))},selected=s.page==page,onClick={navigate(page)})
                    }
                    if(history.isEmpty())item{Text(if(query.isBlank())ui("Keine Chats vorhanden") else ui("Keine passenden Chats"),Modifier.padding(14.dp),color=colors.onSurfaceVariant,fontSize=13.sp)}
                    history.forEach{(section,chats)->
                    item(key="section-$section"){Text(section,Modifier.padding(start=13.dp,top=12.dp,bottom=6.dp),fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=colors.onSurfaceVariant)}
                    items(chats,key={it.id}){chat->
                        var menu by remember{mutableStateOf(false)};var rename by remember{mutableStateOf(false)};var title by remember(chat.title){mutableStateOf(chat.title)};var delete by remember{mutableStateOf(false)}
                        Surface(color=if(s.chatId==chat.id)colors.surfaceVariant else Color.Transparent,shape=RoundedCornerShape(12.dp)){
                            Row(Modifier.fillMaxWidth().clickable{focus.clearFocus();model.openChat(chat.id);scope.launch{drawer.close()}}.padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                Text(chat.title,Modifier.weight(1f),maxLines=2,fontSize=16.sp,fontWeight=FontWeight.Medium)
                                if(s.chatId==chat.id)Box(Modifier.size(8.dp).background(Color(0xFF448BFF),RoundedCornerShape(50)))
                                Box{IconButton(onClick={menu=true}){Icon(Icons.Outlined.MoreVert,ui("Chat-Aktionen"),Modifier.size(18.dp))};DropdownMenu(menu,{menu=false}){
                                    DropdownMenuItem(text={Text(ui("Umbenennen"))},onClick={rename=true;menu=false})
                                    DropdownMenuItem(text={Text(if(chat.pinned)ui("Lösen") else ui("Anheften"))},onClick={model.pin(chat);menu=false})
                                    DropdownMenuItem(text={Text(ui("Exportieren"))},onClick={download("/chats/${chat.id}/export","ADIS-Chat.json");menu=false})
                                    DropdownMenuItem(text={Text(ui("Löschen"))},onClick={delete=true;menu=false})
                                }}
                            }
                        }
                        if(rename)AlertDialog(onDismissRequest={rename=false},title={Text(ui("Chat umbenennen"))},text={OutlinedTextField(title,{title=it},singleLine=true)},confirmButton={TextButton(onClick={model.rename(chat,title);rename=false}){Text(ui("Speichern"))}},dismissButton={TextButton(onClick={rename=false}){Text(ui("Abbrechen"))}})
                        if(delete)ConfirmDialog(ui("Chat löschen?"),chat.title,{model.delete(chat);delete=false},{delete=false})
                    }}
                }
                AnimatedVisibility(searchOpen){
                    OutlinedTextField(query,{query=it},Modifier.padding(horizontal=14.dp).fillMaxWidth().focusRequester(searchFocus),
                        label={Text(ui("Chats durchsuchen"))},singleLine=true,leadingIcon={Icon(Icons.Outlined.Search,null)},trailingIcon={
                            if(query.isNotEmpty())IconButton(onClick={query=""}){Icon(Icons.Outlined.Close,ui("Chatsuche leeren"))}
                        },shape=RoundedCornerShape(16.dp))
                    LaunchedEffect(Unit){searchFocus.requestFocus()}
                }
                Row(Modifier.fillMaxWidth().padding(14.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                    Button(onClick={focus.clearFocus();model.newChat();scope.launch{drawer.close()}},Modifier.heightIn(min=52.dp),
                        colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF347DF5),contentColor=Color.White)){
                        Icon(Icons.Outlined.Create,ui("Neuer Chat"))
                        Spacer(Modifier.width(10.dp))
                        Text(ui("Neu"),fontSize=16.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(color=colors.surfaceVariant,shape=RoundedCornerShape(50),border=BorderStroke(1.dp,colors.outline.copy(alpha=.45f))){
                        Row(Modifier.padding(horizontal=5.dp,vertical=2.dp)){
                            IconButton(onClick={
                                if(searchOpen){focus.clearFocus();query=""}
                                searchOpen=!searchOpen
                            }){
                                Icon(if(searchOpen)Icons.Outlined.Close else Icons.Outlined.Search,if(searchOpen)ui("Chatsuche schließen") else ui("Chatsuche öffnen"))
                            }
                            IconButton(onClick={navigate("Einstellungen")}){Icon(Icons.Outlined.Settings,ui("Einstellungen öffnen"))}
                        }
                    }
                }
                }
            }
        }) {
            Scaffold(containerColor=colors.background,snackbarHost={SnackbarHost(snack)},topBar={
                val chat=s.page=="Chat"
                val setup=s.page=="Einstellungen"
                val circle=IconButtonDefaults.filledIconButtonColors(containerColor=colors.surfaceVariant,contentColor=colors.onSurface,
                    disabledContainerColor=colors.surfaceVariant,disabledContentColor=colors.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                    FilledIconButton(onClick={if(parentPage!=null)model.page(parentPage)else scope.launch{drawer.open()}},colors=circle,modifier=Modifier.size(48.dp)){
                        if(parentPage!=null)LineIcon("back",color=colors.onSurface,label=ui("Zurück"))else LineIcon("menu",color=colors.onSurface,label=ui("Menü"))
                    }
                    if(chat)IconButton(onClick={model.page("Phone Connect")}){LineIcon("laptop",label="Phone Connect")}
                    Column(Modifier.weight(1f).padding(horizontal=4.dp).clickable(enabled=chat,onClick=titleTap),horizontalAlignment=Alignment.CenterHorizontally){
                        Text(ui(when(s.page){"Chat"->"ADIS KI";"Memory"->"Erinnerungen";"Speicher-Dateien"->"Dateien";"Speicher-Bilder"->"Bilder";"Training"->"Daten & Freigabe";else->s.page}),
                            fontSize=if(chat)15.sp else 18.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.4).sp,maxLines=2)
                        if(chat)Text(ui(s.status), fontSize=10.sp, maxLines=1,
                            overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            color=when { s.loading -> colors.onSurfaceVariant; s.connected -> colors.primary; else -> colors.error })
                    }
                    if(chat)IconButton(onClick={model.newChat()}){Icon(Icons.Outlined.Add,ui("Neuer Chat"))}
                    when{
                        setup->FilledIconButton(onClick={showInfo=true},colors=circle,modifier=Modifier.size(48.dp)){Icon(Icons.Outlined.Info,ui("App-Informationen"))}
                        chat->FilledIconButton(onClick={readJob?.cancel();neuralSpeech.stop();voiceOpen=true},enabled=s.connected&&!s.loading&&!s.streaming&&!s.sandboxBusy,colors=circle,modifier=Modifier.size(48.dp)){
                            LineIcon("wave",color=LocalContentColor.current,label=ui("Sprachmodus öffnen"))
                        }
                        else->IconButton(onClick={model.newChat()}){Icon(Icons.Outlined.Add,ui("Neuer Chat"))}
                    }
                }
            },bottomBar={
                if(s.page!="Einstellungen")NavigationBar(containerColor=colors.background,tonalElevation=0.dp,modifier=Modifier.navigationBarsPadding().height(58.dp),windowInsets=WindowInsets(0)){
                    listOf(Triple("Chat",Icons.Outlined.Home,"Chat"),Triple("Work",Icons.Outlined.Build,"Work"),Triple("Dateien",Icons.AutoMirrored.Outlined.List,"Dateien"),Triple("Einstellungen",Icons.Outlined.Settings,"Setup")).forEach{(page,icon,label)->
                        NavigationBarItem(selected=s.page==page||(page=="Einstellungen"&&s.page in listOf("Speicher","Speicher-Dateien","Speicher-Bilder","Memory","Training","Handy-Steuerung","Verbindung"))||(page=="Dateien"&&s.page=="Studio"),onClick={model.page(page)},icon={Icon(icon,ui(label),Modifier.size(24.dp))},colors=NavigationBarItemDefaults.colors(indicatorColor=colors.surfaceContainer,selectedIconColor=colors.onSurface,unselectedIconColor=colors.onSurfaceVariant))
                    }
                }
            }){padding->
                Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    AnimatedContent(targetState=s.page,transitionSpec={ (fadeIn(tween(180))+slideInHorizontally(tween(220)){it/35}) togetherWith fadeOut(tween(100)) },label="Seitenwechsel"){page->
                        when(page){
                            "Chat"->ChatScreen(model,onAttach={pick(true)},onSpeech={try{speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,java.util.Locale.getDefault().toLanguageTag()).putExtra(RecognizerIntent.EXTRA_PROMPT,ui("ADIS KI · System-Spracherkennung")))}catch(_:ActivityNotFoundException){model.notice(ui("Kein Spracherkennungsdienst installiert"))}},onRead={text->if(readJob?.isActive==true){readJob?.cancel();neuralSpeech.stop()}else readJob=scope.launch{try{neuralSpeech.say(model.connection,text)}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){model.notice(e.message?:ui("Piper-Stimme nicht verfügbar"))}}},onDownload=download)
                            "Work"->WorkScreen(model)
                            ui("Dateien"),"Studio"->FilesScreen(model,page=="Studio",download,{pick(false)})
                            "Modelle"->ModelsScreen(model)
                            "Memory"->MemoryScreen(model)
                            "Speicher"->StorageScreen(model,null,download)
                            "Speicher-Dateien"->StorageScreen(model,"files",download)
                            "Speicher-Bilder"->StorageScreen(model,"images",download)
                            "Training"->TrainingScreen(model,download)
                            "Handy-Steuerung"->PhoneControlScreen(model)
                            "Phone Connect"->PhoneConnectScreen(model)
                            "Tools"->ToolsScreen(model)
                            "Outlook"->OutlookScreen(model)
                            "Sandbox"->SandboxScreen(model)
                            "Zeitpläne"->SchedulesScreen(model)
                            "Verbindung"->SettingsScreen(model,connectionOnly=true)
                            else->SettingsScreen(model)
                        }
                    }
                }
            }
        }
        if(voiceOpen)VoiceScreen(model,neuralSpeech){voiceOpen=false}
    }
}
private fun historySections(chats:List<Chat>):Map<String,List<Chat>> {
    val zone=ZoneId.systemDefault()
    val today=LocalDate.now(zone)
    return chats.sortedWith(compareByDescending<Chat>{it.pinned}.thenByDescending{it.updated}).groupBy{chat->
        val date=runCatching{Instant.parse(chat.updated).atZone(zone).toLocalDate()}.getOrNull()
        when{
            chat.pinned->ui("Angeheftet")
            date==today->ui("Heute")
            date==today.minusDays(1)->ui("Gestern")
            else->ui("Ältere Chats")
        }
    }
}
private const val RESULT_OK_CODE=-1

@Composable fun ConfirmDialog(title:String,text:String,yes:()->Unit,no:()->Unit){AlertDialog(onDismissRequest=no,title={Text(title)},text={Text(text)},confirmButton={TextButton(onClick=yes){Text(ui("Bestätigen"))}},dismissButton={TextButton(onClick=no){Text(ui("Abbrechen"))}})}

@Composable fun PageColumn(content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp).widthIn(max=840.dp),verticalArrangement=Arrangement.spacedBy(16.dp),content=content)
}
@Composable fun PageTitle(eyebrow:String,title:String,description:String){Column(verticalArrangement=Arrangement.spacedBy(7.dp)){Text(eyebrow.uppercase(),fontSize=10.sp,letterSpacing=2.sp,color=MaterialTheme.colorScheme.primary);Text(title,fontSize=30.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.9).sp);Text(description,color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=13.sp,lineHeight=20.sp)}}
@Composable fun Panel(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){Surface(modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(20.dp),border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.23f))){Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)}}
