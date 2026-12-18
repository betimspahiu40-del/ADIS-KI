package de.adis.ai

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun PhoneConnectScreen(model: AppModel) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val connection=model.connection
    val links=remember{PhoneLink(context)}
    var link by remember(connection.token){mutableStateOf(links.load(connection))}
    var code by rememberSaveable{mutableStateOf("")}
    var selected by rememberSaveable{mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var monitoring by remember(link){mutableStateOf(link.isNotBlank()&&links.monitoring())}
    var chats by remember{mutableStateOf(emptyList<JSONObject>())}
    var chat by remember{mutableStateOf<JSONObject?>(null)}
    val startMonitoring = {
        try { PhoneMonitorService.start(context); monitoring=true }
        catch(e:Exception) { error=e.message?:ui("Hintergrunddienst konnte nicht starten.") }
    }
    val notifications=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ allowed ->
        if(allowed)startMonitoring()
        else error=ui("Die Kopplung ist aktiv. Erlaube Benachrichtigungen für die Ansicht im Hintergrund.")
    }
    fun enableMonitoring(){
        if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        else startMonitoring()
    }
    val scanner=rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()){ image ->
        if(image!=null)scope.launch{
            val scanned=withContext(Dispatchers.Default){decodePhoneCode(image)}
            if(scanned==null)error=ui("Code nicht erkannt. Fotografiere den QR-Code gerade und aus kurzer Entfernung.")
            else{code=scanned;error=""}
        }
    }
    LaunchedEffect(connection,link,selected){
        if(link.isBlank()){chats=emptyList();chat=null;return@LaunchedEffect}
        val api=Api(connection)
        try {
            while(isActive){
                try {
                    withTimeout(9500){
                        if(selected.isBlank())chats=(api.json("/phone-connect/links/$link/chats") as JSONArray).objects()
                        else chat=api.json("/phone-connect/links/$link/chats/$selected") as JSONObject
                    }
                    error=""
                }catch(_:TimeoutCancellationException){error=ui("Der Laptop antwortet gerade nicht.")}
                catch(e:ApiFailure){
                    if(e.status==401||e.status==403){links.clear();link="";selected="";PhoneMonitorService.stop(context);error=ui("Phone Connect wurde getrennt.");return@LaunchedEffect}
                    if(e.status==404&&selected.isNotBlank()){selected="";chat=null;return@LaunchedEffect}
                    error=e.message?:ui("Desktop-Verbindung unterbrochen.")
                }catch(e:CancellationException){throw e}
                catch(e:Exception){error=e.message?:ui("Laptop nicht erreichbar.")}
                delay(if(selected.isBlank())3500 else 1500)
            }
        }finally{api.close()}
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp),
        contentPadding=PaddingValues(top=12.dp,bottom=24.dp)){
        item {
            Text(if(link.isBlank())ui("Laptop koppeln") else ui("Mit ADIS KI Desktop gekoppelt"),style=MaterialTheme.typography.headlineSmall)
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(top=6.dp))
        }
        if(link.isBlank()){
            item {
                Text(if(model.state.connected)ui("Öffne Phone Connect in den Desktop-Einstellungen.") else ui("Verbinde ADIS KI zuerst in den Einstellungen mit deinem Backend."))
                OutlinedTextField(code,{code=it.filter(Char::isDigit).take(3)},Modifier.fillMaxWidth().padding(top=12.dp),
                    label={Text(if(code.startsWith("adis-phone:"))ui("QR-Code erkannt") else ui("Dreistelliger Code"))},singleLine=true,
                    visualTransformation=if(code.startsWith("adis-phone:"))androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),enabled=model.state.connected&&!busy)
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    OutlinedButton(enabled=model.state.connected&&!busy,onClick={
                        try{scanner.launch(null)}catch(_:Exception){error=ui("Kamera nicht verfügbar. Gib die drei Ziffern ein.")}
                    }){Text(ui("QR scannen"))}
                    Button(enabled=model.state.connected&&!busy&&(code.length==3||code.startsWith("adis-phone:")),onClick={
                        scope.launch {
                            busy=true;error=""
                            try{
                                val api=Api(connection)
                                val response=try{withTimeout(9500){api.json("/phone-connect/claim","POST",JSONObject().put("code",code)) as JSONObject}}
                                finally{api.close()}
                                val id=response.getString("id")
                                links.save(connection,id);link=id;code="";enableMonitoring()
                            }catch(_:TimeoutCancellationException){error=ui("Der Laptop antwortet gerade nicht.")}
                            catch(e:CancellationException){throw e}
                            catch(e:Exception){error=e.message?:ui("Kopplung fehlgeschlagen.")}
                            finally{busy=false}
                        }
                    }){Text(ui("Verbinden"))}
                }
            }
        }else{
            item{
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    if(selected.isNotBlank())OutlinedButton(onClick={selected="";chat=null}){Text(ui("Zu den Desktop-Chats"))}
                    else{
                        OutlinedButton(onClick={if(monitoring){PhoneMonitorService.stop(context);monitoring=false}else enableMonitoring()}){
                            Text(if(monitoring)ui("Hintergrund stoppen") else ui("Hintergrund starten"))
                        }
                        TextButton(onClick={
                            scope.launch {
                                try{
                                    val api=Api(connection)
                                    try{withTimeout(9500){api.json("/phone-connect/links/$link","DELETE")}}finally{api.close()}
                                    links.clear();PhoneMonitorService.stop(context);link="";selected=""
                                }catch(_:TimeoutCancellationException){error=ui("Zum Trennen muss der Laptop erreichbar sein.")}
                                catch(e:CancellationException){throw e}
                                catch(e:Exception){error=e.message?:ui("Kopplung konnte nicht getrennt werden.")}
                            }
                        }){Text(ui("Trennen"))}
                    }
                }
            }
            if(selected.isBlank()){
                if(chats.isEmpty()) item {Text(ui("Desktop-Aufträge erscheinen hier, sobald du einen Chat am Laptop verwendest."))}
                items(chats,key={it.getString("id")}){item->
                    OutlinedCard(onClick={chat=null;selected=item.getString("id")},modifier=Modifier.fillMaxWidth()){
                        Column(Modifier.padding(14.dp)){
                            Text(item.optString("title"),style=MaterialTheme.typography.titleMedium)
                            Text(item.optString("project","Desktop")+(if(item.optBoolean("running"))ui(" · Arbeitet gerade") else ""),
                                style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }else chat?.let{active->
                item{Text(active.optString("title"),style=MaterialTheme.typography.titleLarge)}
                items(active.optJSONArray("messages")?.objects().orEmpty()){message->
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text(if(message.optString("role")=="user")ui("Du") else "ADIS KI",style=MaterialTheme.typography.labelLarge)
                        SelectionContainer{Text(message.optString("content"))}
                        message.optJSONArray("workSteps")?.objects()?.forEach{PhoneWorkStep(it)}
                    }
                }
                active.optJSONObject("live")?.let{live->item{
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text(live.optString("activity").ifBlank{ui("ADIS arbeitet …")},color=MaterialTheme.colorScheme.primary)
                        live.optString("text").takeIf(String::isNotBlank)?.let{SelectionContainer{Text(it)}}
                        live.optJSONArray("workSteps")?.objects()?.forEach{PhoneWorkStep(it)}
                    }
                }}
            }
        }
    }
}

@Composable private fun PhoneWorkStep(step:JSONObject) {
    var expanded by remember(step.optString("id")){mutableStateOf(false)}
    val status=when(step.optString("phase")){"finished"->ui("Ausgeführt");"failed"->ui("Fehlgeschlagen");else->ui("Angefragt")}
    OutlinedCard(modifier=Modifier.fillMaxWidth()){
        TextButton(onClick={expanded=!expanded}){Text(step.optString("label")+" · "+status)}
        if(expanded)SelectionContainer{Text(step.optString("script"),Modifier.padding(12.dp),fontFamily=FontFamily.Monospace)}
    }
}

private fun decodePhoneCode(image:Bitmap):String? = try {
    val pixels=IntArray(image.width*image.height)
    image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
    val source=RGBLuminanceSource(image.width,image.height,pixels)
    MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)),mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
        .text.takeIf{it.matches(Regex("adis-phone:[A-Za-z0-9_-]{32}"))}
}catch(_:ReaderException){null}
