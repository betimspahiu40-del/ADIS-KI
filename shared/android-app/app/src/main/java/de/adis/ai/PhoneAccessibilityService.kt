package de.adis.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.math.abs

/** No event recording. Screen content is read only for an explicitly approved command. */
class PhoneAccessibilityService:AccessibilityService(){
    companion object{@Volatile private var running = java.lang.ref.WeakReference<PhoneAccessibilityService>(null)
        val instance: PhoneAccessibilityService? get() = running.get()
    }
    private var overlay:LinearLayout?=null;private var body:LinearLayout?=null
    private var status:TextView?=null;private var detail:TextView?=null
    private var approve:Button?=null;private var decline:Button?=null
    private var expanded=false
    private val windows by lazy{getSystemService(WINDOW_SERVICE) as WindowManager}
    private val layout by lazy{WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.START;x=0;y=resources.displayMetrics.heightPixels/3}}
    private val nodes=mutableMapOf<String,AccessibilityNodeInfo>();private var observedAt=0L
    private val signatures=mutableMapOf<String,Pair<String,String>>()
    private val protectedPackages=setOf("com.android.permissioncontroller","com.google.android.permissioncontroller","com.android.packageinstaller","com.google.android.packageinstaller","com.samsung.android.packageinstaller","com.android.settings","moe.shizuku.privileged.api")
    override fun onServiceConnected(){super.onServiceConnected();running=java.lang.ref.WeakReference(this);showOverlay();val root=appRoot();try{if(root?.packageName?.toString() in protectedPackages)overlay?.visibility=View.GONE}finally{root?.recycle()}}
    private fun appRoot():AccessibilityNodeInfo? {
        val all=super.getWindows()
        return try{
            val candidates=all.filter{it.type!=AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY&&it.type!=AccessibilityWindowInfo.TYPE_INPUT_METHOD}
            val window=candidates.firstOrNull{it.isFocused}?:candidates.firstOrNull{it.isActive}?:candidates.filter{it.type==AccessibilityWindowInfo.TYPE_APPLICATION}.maxByOrNull{it.layer}
            window?.root?:rootInActiveWindow
        }finally{all.forEach{it.recycle()}}
    }
    override fun onAccessibilityEvent(event:AccessibilityEvent?){
        // Keep permission and package-installer dialogs unobscured. Do not inspect their text.
        val pkg=event?.packageName?.toString()?:return
        if(event.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)overlay?.visibility=if(pkg in protectedPackages)View.GONE else View.VISIBLE
    }
    override fun onInterrupt(){DeviceControlService.instance?.stopSession()}
    override fun onDestroy(){DeviceControlService.instance?.stopSession();clearNodes();overlay?.let{try{windows.removeView(it)}catch(_:Exception){}};overlay=null;if(instance===this)running.clear();super.onDestroy()}
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    private fun text(value:String,size:Float=13f)=TextView(this).apply{setText(value);textSize=size;setTextColor(Color.rgb(235,242,246));setPadding(dp(10),dp(7),dp(10),dp(7))}
    private fun button(value:String,action:()->Unit)=Button(this).apply{this.text=value;isAllCaps=false;setOnClickListener{action()}}
    private fun showOverlay(){
        if(overlay!=null)return
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=GradientDrawable().apply{setColor(Color.rgb(24,31,39));cornerRadius=dp(20).toFloat();setStroke(dp(1),Color.rgb(84,204,174))};elevation=dp(10).toFloat();setPadding(dp(4),dp(3),dp(4),dp(4))}
        val handle=text("✦ ADIS",14f)
        handle.setOnClickListener { expanded=!expanded; render() }
        root.addView(handle)
        var sx=0f;var sy=0f;var ox=0;var oy=0;var moved=false
        handle.setOnTouchListener{_,event->when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{sx=event.rawX;sy=event.rawY;ox=layout.x;oy=layout.y;moved=false;true}
            MotionEvent.ACTION_MOVE->{val dx=(event.rawX-sx) * (if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1);val dy=event.rawY-sy;if(abs(dx)+abs(dy)>dp(6))moved=true;layout.x=(ox+dx.toInt()).coerceIn(0,(resources.displayMetrics.widthPixels-root.width).coerceAtLeast(0));layout.y=(oy+dy.toInt()).coerceIn(0,(resources.displayMetrics.heightPixels-root.height).coerceAtLeast(0));windows.updateViewLayout(root,layout);true}
            MotionEvent.ACTION_UP->{if(!moved)handle.performClick();true}
            MotionEvent.ACTION_CANCEL->{moved=false;true}
            else->false}}
        body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(dp(286),LinearLayout.LayoutParams.WRAP_CONTENT)}
        status=text(ui("Steuerung pausiert"));body!!.addView(status)
        detail=text(ui("Öffne ADIS KI und starte eine Sitzung."))
        body!!.addView(ScrollView(this).apply{addView(detail);layoutParams=LinearLayout.LayoutParams(-1,dp(210))})
        val actions=LinearLayout(this);approve=button(ui("Erlauben")){DeviceControlService.instance?.approve()};decline=button(ui("Ablehnen")){DeviceControlService.instance?.decline()}
        actions.addView(approve,LinearLayout.LayoutParams(0,-2,1f));actions.addView(decline,LinearLayout.LayoutParams(0,-2,1f));body!!.addView(actions)
        val footer=LinearLayout(this);footer.addView(button(ui("App öffnen")){startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("control",true))},LinearLayout.LayoutParams(0,-2,1f));footer.addView(button(ui("Stopp")){DeviceControlService.instance?.stopSession()},LinearLayout.LayoutParams(0,-2,1f));body!!.addView(footer)
        root.addOnLayoutChangeListener{view,_,_,right,bottom,_,_,oldRight,oldBottom->if(right!=oldRight||bottom!=oldBottom){
            val x=layout.x.coerceIn(0,(resources.displayMetrics.widthPixels-view.width).coerceAtLeast(0));val y=layout.y.coerceIn(0,(resources.displayMetrics.heightPixels-view.height).coerceAtLeast(0))
            if(x!=layout.x||y!=layout.y){layout.x=x;layout.y=y;try{windows.updateViewLayout(view,layout)}catch(_:Exception){}}
        }}
        root.addView(body);overlay=root;windows.addView(root,layout);render()
    }
    fun render(){
        body?.visibility=if(expanded)View.VISIBLE else View.GONE
        val pending=PhoneControlState.pending
        status?.text=PhoneControlState.status
        detail?.text=if(pending!=null)pending.getJSONObject("arguments").toString(2) else PhoneControlState.output.takeLast(5000).ifBlank{ui("Keine Aktion ausstehend. In der App einen Handy-Auftrag starten.")}
        approve?.isEnabled=pending!=null&&!PhoneControlState.executing;decline?.isEnabled=pending!=null&&!PhoneControlState.executing
        if(pending!=null&&!expanded){expanded=true;body?.visibility=View.VISIBLE}
    }
    private fun clearNodes(){nodes.values.forEach{it.recycle()};nodes.clear();signatures.clear()}
    private fun locked()=(getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
    private fun allowedWindow(){check(!locked()){"Handy zuerst selbst entsperren."};val root=appRoot()?:error(ui("Kein bedienbares Fenster"));try{check(root.packageName?.toString() !in protectedPackages){ui("Systemfreigaben und Installationen bitte selbst bestätigen.")}}finally{root.recycle()}}
    private fun node(target:String):AccessibilityNodeInfo {
        check(SystemClock.elapsedRealtime()-observedAt<300000){ui("Bildschirm zuerst erneut beobachten.")}
        val node=nodes[target]?:error(ui("Knoten nicht vorhanden. Erst observe verwenden."));check(node.refresh()&&node.isVisibleToUser){ui("Ziel hat sich geändert. Erneut beobachten.")}
        check(signatures[target]==((node.text?.toString()?:"") to (node.contentDescription?.toString()?:""))){ui("Zielinhalt hat sich geändert. Erneut beobachten.")}
        val active=appRoot();try{check(active?.windowId==node.windowId){ui("Aktive App hat sich geändert. Erneut beobachten.")}}finally{active?.recycle()};return node
    }
    fun foregroundPackage():String? {val root=appRoot()?:return null;return try{root.packageName?.toString()}finally{root.recycle()}}
    suspend fun execute(args:JSONObject):JSONObject {
        allowedWindow()
        return when(args.getString("action")){
            "observe"->observe()
            "tap"->{
                if(args.optString("target").isNotBlank()){val n=node(args.getString("target"));check(n.packageName?.toString()!=packageName){"Eigene Freigaben werden nicht automatisiert."};check(n.performAction(AccessibilityNodeInfo.ACTION_CLICK)){ui("Knoten nicht klickbar")}}
                else gesture(args.getInt("x"),args.getInt("y"),args.getInt("x"),args.getInt("y"),80)
                result(ui("Tippen ausgeführt"))
            }
            "swipe"->{gesture(args.getInt("x"),args.getInt("y"),args.getInt("x2"),args.getInt("y2"),args.optInt("durationMs",400).coerceIn(100,1500));result(ui("Wischgeste ausgeführt"))}
            "type"->{val n=node(args.getString("target"));check(!n.isPassword&&n.packageName?.toString()!=packageName){"Passwörter und eigene Freigabefelder bitte selbst bedienen."};check(n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,args.getString("text").take(20000))})){"Feld nicht bearbeitbar"};result(ui("Text eingesetzt"))}
            "back","home","recents"->{val action=when(args.getString("action")){"back"->GLOBAL_ACTION_BACK;"home"->GLOBAL_ACTION_HOME;else->GLOBAL_ACTION_RECENTS};check(performGlobalAction(action)){"Navigation nicht möglich"};result(ui("Navigation ausgeführt"))}
            "launch"->{val target=args.getString("target");check(target !in protectedPackages){"Systemfreigaben bitte selbst öffnen."};val intent=packageManager.getLaunchIntentForPackage(target)?:error(ui("App nicht installiert oder nicht startbar"));startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));result("App geöffnet: $target")}
            else->error(ui("Unbekannte Bedienaktion"))
        }
    }
    private fun result(output:String)=JSONObject().put("ok",true).put("output",output)
    private suspend fun gesture(x:Int,y:Int,x2:Int,y2:Int,duration:Int){
        val width=resources.displayMetrics.widthPixels;val height=resources.displayMetrics.heightPixels
        require(x in 0 until width&&x2 in 0 until width&&y in 0 until height&&y2 in 0 until height){ui("Koordinaten außerhalb des Bildschirms")}
        overlay?.takeIf{it.visibility==View.VISIBLE}?.let{v->val position=IntArray(2);v.getLocationOnScreen(position);val bounds=Rect(position[0],position[1],position[0]+v.width,position[1]+v.height);check(!bounds.contains(x,y)&&!bounds.contains(x2,y2)){ui("Overlay-Freigaben bitte selbst bedienen.")}}
        val path=Path().apply{moveTo(x.toFloat(),y.toFloat());if(x!=x2||y!=y2)lineTo(x2.toFloat(),y2.toFloat())}
        val gesture=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,duration.toLong())).build()
        val success=suspendCancellableCoroutine<Boolean>{continuation->val sent=dispatchGesture(gesture,object:GestureResultCallback(){override fun onCompleted(gestureDescription:GestureDescription){if(continuation.isActive)continuation.resume(true)};override fun onCancelled(gestureDescription:GestureDescription){if(continuation.isActive)continuation.resume(false)}},null);if(!sent&&continuation.isActive)continuation.resume(false)}
        check(success){ui("Geste abgebrochen")}
    }
    private suspend fun observe():JSONObject {
        clearNodes();val descriptions=JSONArray();val root=appRoot()?:error(ui("Kein lesbares Fenster"));var password=false;var count=0
        fun walk(n:AccessibilityNodeInfo){
            if(count>=140||!n.isVisibleToUser)return
            if(n.isPassword){password=true;return}
            if(n.text!=null||n.contentDescription!=null||n.isClickable||n.isEditable){
                val id="n${count++}";val rect=Rect();n.getBoundsInScreen(rect);nodes[id]=AccessibilityNodeInfo.obtain(n);signatures[id]=(n.text?.toString()?:"") to (n.contentDescription?.toString()?:"")
                descriptions.put(JSONObject().put("id",id).put("text",n.text?.toString()?.take(160)?:"").put("description",n.contentDescription?.toString()?.take(120)?:"").put("class",n.className).put("clickable",n.isClickable).put("editable",n.isEditable).put("bounds",rect.toShortString()))
            }
            for(i in 0 until n.childCount){if(count>=140)break;n.getChild(i)?.let{child->try{walk(child)}finally{child.recycle()}}}
        }
        try{walk(root)}finally{root.recycle()};observedAt=SystemClock.elapsedRealtime()
        val result=result(JSONObject().put("width",resources.displayMetrics.widthPixels).put("height",resources.displayMetrics.heightPixels).put("nodes",descriptions).toString().take(48000))
        if(Build.VERSION.SDK_INT>=30&&!password){
            overlay?.visibility=View.INVISIBLE;delay(200)
            try{screenshot()?.let{result.put("screenshot",it)}}finally{overlay?.visibility=View.VISIBLE}
        }
        return result
    }
    @androidx.annotation.RequiresApi(30)
    private suspend fun screenshot():String?=suspendCancellableCoroutine{continuation->
        takeScreenshot(Display.DEFAULT_DISPLAY,mainExecutor,object:TakeScreenshotCallback {
            override fun onSuccess(value:ScreenshotResult){
                var answer:String?=null
                try{val bitmap=Bitmap.wrapHardwareBuffer(value.hardwareBuffer,value.colorSpace);bitmap?.let{hardware->
                    val source=hardware.copy(Bitmap.Config.ARGB_8888,false);hardware.recycle()
                    if(source!=null){val ratio=(1024.0/maxOf(source.width,source.height)).coerceAtMost(1.0);val scaled=if(ratio<1)Bitmap.createScaledBitmap(source,(source.width*ratio).toInt(),(source.height*ratio).toInt(),true)else source
                        try{val out=java.io.ByteArrayOutputStream();scaled.compress(Bitmap.CompressFormat.JPEG,80,out);answer=android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP)}finally{if(scaled!==source)scaled.recycle();source.recycle()}}
                }}finally{value.hardwareBuffer.close();if(continuation.isActive)continuation.resume(answer)}
            }
            override fun onFailure(errorCode:Int){if(continuation.isActive)continuation.resume(null)}
        })
    }
}
