package de.adis.ai

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File

/** Opens Android's own installer. No silent install or automatic confirmation. */
object ApkInstaller {
    suspend fun prepare(context:Context,name:String):File=withContext(Dispatchers.IO) {
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}"))&&!name.contains("..")&&name.endsWith(".apk",true))
        val api=Api(Vault(context).load());val directory=File(context.cacheDir,"apks").apply{mkdirs()};val output=File(directory,name)
        try{output.outputStream().use{api.download("/files/$name",it)};check(context.packageManager.getPackageArchiveInfo(output.absolutePath,0)!=null){ui("Datei ist kein gültiges APK")};output}
        catch(e:Exception){output.delete();throw e}finally{api.close()}
    }
}
class ApkInstallActivity:ComponentActivity(){
    private var file:File?=null
    private val sources=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){if(packageManager.canRequestPackageInstalls())install()else finish()}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val root=File(cacheDir,"apks").canonicalFile;val requested=intent.getStringExtra("file")?.let(::File)?.canonicalFile
        if(requested==null||requested.parentFile!=root||!requested.name.endsWith(".apk")||!requested.isFile){finish();return};file=requested
        if(!packageManager.canRequestPackageInstalls())sources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:$packageName")))else install()
    }
    private fun install(){
        val path=file?:return
        try{startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(this,"$packageName.previews",path),"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}
        catch(e:Exception){Toast.makeText(this,ui("Android-Installer nicht verfügbar: ")+e.message,Toast.LENGTH_LONG).show()};finish()
    }
}
@Composable fun InstallApkButton(name:String){
    if(!name.endsWith(".apk",true))return
    val context=LocalContext.current;val scope=rememberCoroutineScope();var busy by remember{mutableStateOf(false)}
    TextButton(enabled=!busy,onClick={busy=true;scope.launch{
        try{
            val output=ApkInstaller.prepare(context,name)
            context.startActivity(Intent(context,ApkInstallActivity::class.java).putExtra("file",output.absolutePath))
        }catch(e:Exception){Toast.makeText(context,ui("APK konnte nicht vorbereitet werden: ")+(e.message?:e.javaClass.simpleName),Toast.LENGTH_LONG).show()}
        finally{busy=false}
    }}){Text(if(busy)ui("APK wird geladen …") else ui("Installieren"))}
}
