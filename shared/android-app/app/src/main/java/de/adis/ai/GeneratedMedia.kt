package de.adis.ai

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.OutputStream

data class MediaCommand(val kind:String,val profile:String,val prompt:String)
fun mediaCommand(input:String):MediaCommand? {
    val match=Regex("^/(bild|video)(?:\\s+([\\s\\S]*))?$",RegexOption.IGNORE_CASE).matchEntire(input.trim())?:return null
    val image=match.groupValues[1].equals("bild",true)
    return MediaCommand(if(image)"image" else "video",if(image)"Stable Diffusion 1.5" else "Zeroscope 576w",match.groupValues[2].trim())
}
fun composerMediaProfile(input:String,activeProfile:String,streaming:Boolean)=mediaCommand(input)?.profile?:if(streaming)activeProfile else ""
fun generatedMediaMime(name:String):String? {
    if(!name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}"))||name.contains("..")||name.endsWith('.')||Regex("^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\.|$)",RegexOption.IGNORE_CASE).containsMatchIn(name))return null
    return when(name.substringAfterLast('.').lowercase()){"png"->"image/png";"jpg","jpeg"->"image/jpeg";"webp"->"image/webp";"gif"->"image/gif";"mp4"->"video/mp4";"webm"->"video/webm";else->null}
}

/** Writes only app-owned media. No permission to read the user's library is requested. */
object GeneratedMediaGallery {
    suspend fun save(context:Context,name:String,download:suspend(OutputStream)->Unit)=withContext(Dispatchers.IO){
        if (Build.VERSION.SDK_INT < 29) error(ui("Bitte mit dem Dateidialog speichern"))
        val mime=generatedMediaMime(name)?:error(ui("Kein unterstütztes Bild oder Video"))
        val image=mime.startsWith("image/");val resolver=context.contentResolver
        val collection=if(image)MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values=ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,mime);put(MediaStore.MediaColumns.RELATIVE_PATH,(if(image)Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES)+"/ADIS KI");put(MediaStore.MediaColumns.IS_PENDING,1)}
        val uri=resolver.insert(collection,values)?:error(ui("Galerie-Datei konnte nicht angelegt werden"))
        var published=false
        try{
            resolver.openOutputStream(uri,"w")?.use{download(it)}?:error(ui("Galerie-Datei konnte nicht geöffnet werden"))
            val done=ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)}
            check(resolver.update(uri,done,null,null)==1){ui("Galerie-Datei konnte nicht veröffentlicht werden")};published=true
        }finally{if(!published)withContext(NonCancellable+Dispatchers.IO){resolver.delete(uri,null,null)}}
    }
}

@Composable fun GeneratedMediaArtifact(model:AppModel,file:JSONObject,generation:JSONObject?,onDownload:(String,String)->Unit){
    val name=file.getString("name");val mime=generatedMediaMime(name)?:return;val image=mime.startsWith("image/")
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var bitmap by remember(name){mutableStateOf<Bitmap?>(null)};var cached by remember(name){mutableStateOf<File?>(null)}
    var busy by remember(name){mutableStateOf(image)};var error by remember(name){mutableStateOf<String?>(null)};var video by remember(name){mutableStateOf<VideoView?>(null)}
    LaunchedEffect(name){if(image)try{bitmap=withContext(Dispatchers.IO){val bytes=model.filePreview(name);val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds);var sample=1;while(bounds.outWidth/sample>1600||bounds.outHeight/sample>1600)sample*=2;BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample})};if(bitmap==null)error=ui("Bildvorschau konnte nicht gelesen werden")}catch(e:Exception){error=e.message}finally{busy=false}}
    DisposableEffect(name){onDispose{video?.stopPlayback()}}
    Panel{
        Text(name,fontSize=13.sp)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        bitmap?.let{Image(it.asImageBitmap(),name,Modifier.fillMaxWidth().heightIn(max=420.dp),contentScale=ContentScale.Fit)}
        cached?.let{actual->AndroidView(modifier=Modifier.fillMaxWidth().height(260.dp),factory={ctx->VideoView(ctx).apply{video=this;val controller=MediaController(ctx);controller.setAnchorView(this);setMediaController(controller);setVideoURI(FileProvider.getUriForFile(ctx,ctx.packageName+".previews",actual));setOnErrorListener{_,_,_->error=ui("Video konnte nicht abgespielt werden");true};setOnPreparedListener{start()}}})}
        if(!image&&cached==null)OutlinedButton(enabled=!busy,onClick={scope.launch{busy=true;error=null;try{cached=model.cacheFile(name)}catch(e:Exception){error=e.message}finally{busy=false}}}){Text(if(busy)ui("Video wird geladen …") else ui("Video abspielen"))}
        error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
        val origin=generation?:file.optJSONObject("generation")
        origin?.takeIf{it.has("ownWeights")&&!it.optBoolean("ownWeights")}?.let{Text(ui("Profil auf Basis von ")+it.optString("baseModel",ui("einem bestehenden Modell"))+ui(" · keine neu trainierten Gewichte"),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            if(Build.VERSION.SDK_INT>=29)Button(onClick={model.saveGeneratedMedia(name)}){Text(ui("In Galerie speichern"))}
            OutlinedButton(onClick={onDownload("/files/$name",name)}){Text(ui("Datei speichern"))}
        }
    }
}
