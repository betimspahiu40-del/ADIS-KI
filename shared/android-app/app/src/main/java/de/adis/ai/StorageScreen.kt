package de.adis.ai

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.MimeTypeMap
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

@Composable fun StorageScreen(model:AppModel,category:String?,download:(String,String)->Unit){
    val state=model.state;val data=state.storage;val c=MaterialTheme.colorScheme
    var preview by remember{mutableStateOf<JSONObject?>(null)};var deleting by remember{mutableStateOf<JSONObject?>(null)}
    val all=remember(data){data.optJSONArray("items")?.objects()?:emptyList()}
    if(category==null)PageColumn{
        PageTitle(ui("Dein Workspace"),ui("Speicher"),ui("Alles, was du und deine KI auf deinem Laptop erstellt habt."))
        Panel{
            Row(verticalAlignment=Alignment.CenterVertically){LineIcon("storage",Modifier.size(25.dp),c.primary);Spacer(Modifier.width(12.dp));Column{Text(ui("Cloud-Speicher"),fontWeight=FontWeight.SemiBold,fontSize=17.sp);Text(ui("Privater Workspace auf deinem Laptop"),fontSize=12.sp,color=c.onSurfaceVariant)}}
            Spacer(Modifier.height(8.dp));Text(formatBytes(data.optLong("usedBytes")),fontSize=34.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-1).sp)
            Text("von ${formatBytes(data.optLong("limitBytes",104857600))} belegt",fontSize=12.sp,color=c.onSurfaceVariant)
            LinearProgressIndicator(progress={ (data.optLong("usedBytes").toFloat()/data.optLong("limitBytes",104857600).coerceAtLeast(1)).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth().height(6.dp))
        }
        Text(ui("DEINE INHALTE"),fontSize=10.sp,letterSpacing=1.8.sp,color=c.onSurfaceVariant,modifier=Modifier.padding(top=10.dp))
        val categories=data.optJSONArray("categories")?.objects()?:listOf(JSONObject().put("id","files").put("title",ui("Dateien")),JSONObject().put("id","images").put("title",ui("Bilder")))
        categories.forEach{item->Surface(onClick={model.page(if(item.getString("id")=="images")"Speicher-Bilder" else "Speicher-Dateien")},color=c.surface,shape=RoundedCornerShape(18.dp),border=BorderStroke(1.dp,c.outline.copy(alpha=.25f))){
            Row(Modifier.fillMaxWidth().padding(18.dp),verticalAlignment=Alignment.CenterVertically){
                Text(formatBytes(item.optLong("bytes")),Modifier.width(82.dp),fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=c.primary)
                LineIcon(if(item.getString("id")=="images")"image" else "folder");Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)){Text(item.optString("title"),fontWeight=FontWeight.Medium);Text("${item.optInt("count")} Elemente",fontSize=11.sp,color=c.onSurfaceVariant)}
                LineIcon("chevron",Modifier.size(17.dp))
            }
        }}
        Text(ui("Hier liegen die Workspace-Dateien und importierte Container-Ergebnisse. Temporäre Container werden nach jedem Auftrag entfernt."),fontSize=12.sp,color=c.onSurfaceVariant,lineHeight=19.sp)
        TextButton(onClick=model::refreshStorage){Text(ui("Speicher aktualisieren"))}
    }else{
        val items=all.filter{it.optString("category","files")==category}.sortedByDescending{it.optString("modified")}
        Column(Modifier.fillMaxSize()){
            Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(if(category=="images")ui("Deine Bilder") else ui("Deine Dateien"),fontSize=26.sp,fontWeight=FontWeight.SemiBold);Text("${items.size} Elemente · ${formatBytes(items.sumOf{it.optLong("size")})}",fontSize=12.sp,color=c.onSurfaceVariant)};IconButton(onClick=model::refreshStorage){LineIcon("retry",label=ui("Aktualisieren"))}}
            if(items.isEmpty())Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){LineIcon(if(category=="images")"image" else "folder",Modifier.size(38.dp));Text(if(category=="images")ui("Hier erscheinen deine Bilder.") else ui("Hier erscheinen deine Dateien."),color=c.onSurfaceVariant,fontSize=14.sp)}}
            else if(category=="images")LazyVerticalGrid(columns=GridCells.Fixed(2),contentPadding=PaddingValues(16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                items(items,key={it.getString("name")}){file->Surface(onClick={preview=file},shape=RoundedCornerShape(18.dp),color=c.surface){Column{
                    WorkspaceImage(model,file.getString("name"),Modifier.fillMaxWidth().aspectRatio(1f))
                    Column(Modifier.padding(12.dp)){Text(file.getString("name"),maxLines=2,fontSize=12.sp,fontWeight=FontWeight.Medium);Row(verticalAlignment=Alignment.CenterVertically){Text(formatBytes(file.optLong("size")),Modifier.weight(1f),fontSize=11.sp,color=c.onSurfaceVariant);IconButton(onClick={deleting=file},Modifier.size(36.dp)){LineIcon("trash",Modifier.size(17.dp),label=ui("Bild löschen"))}}}
                }}}
            }else LazyColumn(contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
                items(items,key={it.getString("name")}){file->Surface(onClick={preview=file},shape=RoundedCornerShape(16.dp),color=c.surface){Row(Modifier.fillMaxWidth().padding(start=16.dp,top=10.dp,bottom=10.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically){
                    LineIcon("file",Modifier.size(24.dp));Spacer(Modifier.width(14.dp));Column(Modifier.weight(1f)){Text(file.getString("name"),fontSize=13.sp,fontWeight=FontWeight.Medium,maxLines=2);Text(formatBytes(file.optLong("size")),fontSize=11.sp,color=c.onSurfaceVariant)}
                    IconButton(onClick={download("/files/${file.getString("name")}",file.getString("name"))}){LineIcon("download",Modifier.size(18.dp),label=ui("Datei speichern"))}
                    IconButton(onClick={deleting=file}){LineIcon("trash",Modifier.size(18.dp),label=ui("Datei löschen"))}
                }}}
            }
        }
    }
    preview?.let{file->WorkspacePreview(model,file,download){preview=null}}
    deleting?.let{file->ConfirmDialog(if(file.optString("category")=="images")ui("Bild löschen?") else ui("Datei löschen?"),file.getString("name")+" · "+formatBytes(file.optLong("size")),{model.deleteFile(file.getString("name"));deleting=null},{deleting=null})}
}

private fun decodePreview(bytes:ByteArray,side:Int):Bitmap?{
    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
    if(bounds.outWidth<=0||bounds.outHeight<=0)return null
    var sample=1;while(bounds.outWidth/sample>side||bounds.outHeight/sample>side)sample*=2
    return BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample})
}
@Composable private fun WorkspaceImage(model:AppModel,name:String,modifier:Modifier){
    var bitmap by remember(name){mutableStateOf<Bitmap?>(null)};var failed by remember(name){mutableStateOf(false)}
    LaunchedEffect(name){try{bitmap=withContext(Dispatchers.IO){decodePreview(model.filePreview(name),500)};failed=bitmap==null}catch(_:Exception){failed=true}}
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant),contentAlignment=Alignment.Center){bitmap?.let{Image(it.asImageBitmap(),name,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)}?:run{if(failed)LineIcon("image")else CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)}}
}

@OptIn(ExperimentalMaterial3Api::class,ExperimentalLayoutApi::class)
@Composable private fun WorkspacePreview(model:AppModel,file:JSONObject,download:(String,String)->Unit,dismiss:()->Unit){
    val name=file.getString("name");val image=file.optString("category")=="images";val context=LocalContext.current;val scope=rememberCoroutineScope()
    var bytes by remember(name){mutableStateOf<ByteArray?>(null)};var bitmap by remember(name){mutableStateOf<Bitmap?>(null)};var error by remember(name){mutableStateOf<String?>(null)}
    val textFile=name.substringAfterLast('.').lowercase() in listOf("txt","md","json","jsonl","xml","csv","html","css","kt","java","cpp","py","js","ts","ps1","log","yaml","yml")
    LaunchedEffect(name){try{val data=if(image||textFile)model.filePreview(name)else ByteArray(0);bytes=data;if(image)bitmap=withContext(Dispatchers.IO){decodePreview(data,2000)}}catch(e:Exception){error=e.message}}
    ModalBottomSheet(onDismissRequest=dismiss,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){
        Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=30.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            Text(name,fontSize=19.sp,fontWeight=FontWeight.SemiBold);Text(formatBytes(file.optLong("size")),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            if(bytes==null&&error==null)CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp)
            bitmap?.let{Image(it.asImageBitmap(),name,Modifier.fillMaxWidth().heightIn(max=400.dp),contentScale=ContentScale.Fit)}
            if(textFile&&bytes!=null){val text=remember(bytes){String(bytes!!,Charsets.UTF_8).removePrefix("\uFEFF")};SelectionContainer{Text(text.take(120000),Modifier.fillMaxWidth().heightIn(max=420.dp).verticalScroll(rememberScrollState()),fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=20.sp)};if(text.length>120000)Text(ui("Vorschau gekürzt. Die gespeicherte Datei bleibt vollständig."),fontSize=11.sp)}
            if(!image&&!textFile)Text(ui("Öffne diese Datei mit einer passenden App auf deinem Handy."),fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Button(onClick={download("/files/$name",name)}){Text(ui("Speichern"))}
                InstallApkButton(name)
                if(!image&&!textFile&&bytes!=null)OutlinedButton(onClick={scope.launch{try{
                    val cache=model.cacheFile(name)
                    val uri=FileProvider.getUriForFile(context,context.packageName+".previews",cache)
                    val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase())?:"application/octet-stream"
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }catch(_:ActivityNotFoundException){model.notice(ui("Keine passende App installiert"))}catch(e:Exception){model.notice(e.message)}}}){Text(ui("Öffnen"))}
            }
        }
    }
}
