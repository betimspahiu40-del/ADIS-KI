package de.adis.ai

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

object ShizukuControl {
    private var shell:IControlShell?=null
    private var connection:ServiceConnection?=null
    private var args:Shizuku.UserServiceArgs?=null
    fun ready():Boolean=try{Shizuku.pingBinder()&&Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED}catch(_:Exception){false}
    fun request(){check(Shizuku.pingBinder()){ "Shizuku zuerst öffnen und starten." };if(!ready())Shizuku.requestPermission(7105)}
    private suspend fun bind(context:Context):IControlShell {
        shell?.let{if(it.asBinder().isBinderAlive)return it}
        check(ready()){"Shizuku-Freigabe fehlt."}
        return withTimeout(10000){suspendCancellableCoroutine{continuation->
            val options=Shizuku.UserServiceArgs(ComponentName(context,ControlShellService::class.java)).daemon(false).processNameSuffix("adis-shell").version(1).debuggable(BuildConfig.DEBUG)
            val callback=object:ServiceConnection {
                override fun onServiceConnected(name:ComponentName,binder:IBinder){val value=IControlShell.Stub.asInterface(binder);shell=value;if(continuation.isActive)continuation.resume(value)}
                override fun onServiceDisconnected(name:ComponentName){shell=null}
            }
            args=options;connection=callback
            continuation.invokeOnCancellation{try{Shizuku.unbindUserService(options,callback,true)}catch(_:Exception){}}
            try{Shizuku.bindUserService(options,callback)}catch(e:Exception){continuation.cancel(e)}
        }}
    }
    suspend fun run(context:Context,script:String):String=withContext(Dispatchers.IO){bind(context).run(script,120)}
    fun close(){try{val a=args;val c=connection;if(a!=null&&c!=null)Shizuku.unbindUserService(a,c,true)}catch(_:Exception){};shell=null;connection=null;args=null}
}
