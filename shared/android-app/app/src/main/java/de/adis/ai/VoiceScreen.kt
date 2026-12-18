package de.adis.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlin.math.*

@Composable fun VoiceScreen(model:AppModel,speech:NeuralSpeech,onDismiss:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var status by remember{mutableStateOf(ui("Sprachmodus vorbereiten …"))};var speaking by remember{mutableStateOf(false)}
    var listening by remember{mutableStateOf(false)};var muted by remember{mutableStateOf(false)};var ending by remember{mutableStateOf(false)}
    var enabled by remember{mutableStateOf(false)};var rms by remember{mutableFloatStateOf(0f)};var retry by remember{mutableIntStateOf(0)}
    var turn by remember{mutableStateOf<Job?>(null)};var listenJob by remember{mutableStateOf<Job?>(null)}
    val recognizer=remember{if(SpeechRecognizer.isRecognitionAvailable(context))try{if(Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(context))SpeechRecognizer.createOnDeviceSpeechRecognizer(context)else SpeechRecognizer.createSpeechRecognizer(context)}catch(_:Exception){null}else null}
    val lifecycleOwner=androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner){
        val audio=context.getSystemService(AudioManager::class.java)
        val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setOnAudioFocusChangeListener{change->if(change<0){enabled=false;listenJob?.cancel();recognizer?.cancel();turn?.cancel();speech.stop();status=ui("Audio pausiert · Mikrofontaste zum Fortsetzen")}}.build()
        audio.requestAudioFocus(focus)
        val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP){enabled=false;listenJob?.cancel();recognizer?.cancel();turn?.cancel();speech.stop();status=ui("Sprachmodus pausiert · Mikrofontaste zum Fortsetzen")}}
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose{lifecycleOwner.lifecycle.removeObserver(observer);audio.abandonAudioFocusRequest(focus)}
    }
    fun startListening(){if(enabled&&!muted&&!ending&&turn?.isActive!=true){
        if(recognizer==null){status=ui("Kein Spracherkennungsdienst installiert");enabled=false}
        else try{recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,java.util.Locale.getDefault().toLanguageTag()).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,false).putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true))}catch(e:Exception){status=e.message?:ui("Mikrofon nicht verfügbar")}
    }}
    val finish:()->Unit={if(!ending){ending=true;enabled=false;listenJob?.cancel();recognizer?.cancel();turn?.cancel();if(model.state.streaming)model.cancel();speech.stop();status=ui("Bis bald …");scope.launch{try{withTimeout(5000){speech.say(model.connection,ui("Tschüss! Bis bald.")){speaking=it}}}catch(_:Exception){}finally{onDismiss()}}}}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted){enabled=true;startListening()}else status=ui("Mikrofonfreigabe fehlt. Über die Mikrofontaste erneut erlauben.")}
    DisposableEffect(recognizer){
        recognizer?.setRecognitionListener(object:RecognitionListener{
            override fun onReadyForSpeech(params:Bundle?){listening=true;rms=0f;status=ui("Ich höre zu")}
            override fun onBeginningOfSpeech(){status=ui("Ich höre dich")}
            override fun onRmsChanged(value:Float){rms=(value/12f).coerceIn(0f,1f)}
            override fun onBufferReceived(buffer:ByteArray?){}
            override fun onEndOfSpeech(){listening=false;status=ui("Einen Moment …")}
            override fun onError(error:Int){
                listening=false
                if(!enabled||muted||ending)return
                if(error==SpeechRecognizer.ERROR_NO_MATCH||error==SpeechRecognizer.ERROR_SPEECH_TIMEOUT){listenJob=scope.launch{delay(700);startListening()}}
                else{retry++;status=when(error){SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS->ui("Bitte Mikrofonzugriff erlauben");SpeechRecognizer.ERROR_NETWORK,SpeechRecognizer.ERROR_NETWORK_TIMEOUT->ui("Spracherkennung benötigt eine Verbindung. Mikrofontaste zum Wiederholen.");else->ui("Spracherkennung pausiert. Mikrofontaste zum Wiederholen.")};if(retry<2&&error==SpeechRecognizer.ERROR_RECOGNIZER_BUSY)listenJob=scope.launch{delay(1400);startListening()}}
            }
            override fun onResults(results:Bundle?){
                listening=false;val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if(!enabled||ending||muted)return
                if(text.isBlank()){listenJob=scope.launch{delay(600);startListening()};return}
                retry=0;turn=scope.launch{try{status=ui("ADIS denkt nach …");val answer=model.voiceTurn(text);status=ui("Stimme wird vorbereitet …");speech.say(model.connection,answer){speaking=it;if(it)status=ui("ADIS spricht")}}catch(e:CancellationException){throw e}catch(e:Exception){status=e.message?:ui("Verbindung bitte prüfen");enabled=false}finally{speaking=false;turn=null;if(enabled&&!ending&&!muted){delay(350);startListening()}}}
            }
            override fun onPartialResults(partialResults:Bundle?){}
            override fun onEvent(eventType:Int,params:Bundle?){}
        })
        onDispose{enabled=false;listenJob?.cancel();turn?.cancel();recognizer?.cancel();recognizer?.destroy();speech.stop()}
    }
    LaunchedEffect(Unit){
        if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED){enabled=true;startListening()}else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    Dialog(onDismissRequest=finish,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        BackHandler(onBack=finish)
        Surface(Modifier.fillMaxSize(),color=Color(0xFF090E15)){
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(26.dp),horizontalAlignment=Alignment.CenterHorizontally){
                Text(ui("ADIS · SPRACHMODUS"),color=Color(0xFF80EACF),fontSize=12.sp,letterSpacing=2.sp)
                Spacer(Modifier.height(10.dp));Text(ui("Wir können reden."),color=Color.White,fontSize=25.sp,fontWeight=FontWeight.SemiBold)
                Spacer(Modifier.weight(1f));LiquidVoiceOrb(speaking,listening,rms)
                Spacer(Modifier.height(42.dp));Text(status,color=Color(0xFFE5EDF5),fontSize=17.sp)
                Spacer(Modifier.height(12.dp));Text("Lokale Piper-Stimme\nSpracherkennung durch Android",color=Color(0xFF8393A6),fontSize=11.sp,lineHeight=18.sp)
                if((speaking||model.state.streaming)&&!ending)TextButton(onClick={turn?.cancel();turn=null;if(model.state.streaming)model.cancel();speech.stop();enabled=true;muted=false;scope.launch{delay(500);startListening()}}){Text(ui("Unterbrechen"),color=Color(0xFF80EACF))}
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                    FilledTonalIconButton(onClick={if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)permission.launch(Manifest.permission.RECORD_AUDIO)else{muted=if(!enabled)false else !muted;enabled=true;if(muted){listenJob?.cancel();recognizer?.cancel();listening=false;status=ui("Mikrofon pausiert")}else{retry=0;startListening()}}},modifier=Modifier.size(58.dp).semantics{contentDescription=if(muted||!enabled)ui("Mikrofon aktivieren") else ui("Mikrofon pausieren")},enabled=!ending){VoiceMicIcon(muted||!enabled,MaterialTheme.colorScheme.onSecondaryContainer)}
                    FilledIconButton(onClick=finish,modifier=Modifier.size(62.dp),enabled=!ending,colors=IconButtonDefaults.filledIconButtonColors(containerColor=Color(0xFF2C2533),contentColor=Color(0xFFFFCBD5))){Icon(Icons.Outlined.Close,ui("Anruf beenden"))}
                }
                Spacer(Modifier.height(12.dp));Text(ui("X · Tschüss sagen und zurück zum Chat"),color=Color(0xFF8393A6),fontSize=10.sp)
            }
        }
    }
}

@Composable fun VoiceMicIcon(muted:Boolean,color:Color){
    Canvas(Modifier.size(22.dp)){
        val w=size.width;val h=size.height;val stroke=androidx.compose.ui.graphics.drawscope.Stroke(1.7.dp.toPx(),cap=androidx.compose.ui.graphics.StrokeCap.Round)
        drawRoundRect(color,Offset(w*.36f,h*.08f),androidx.compose.ui.geometry.Size(w*.28f,h*.53f),androidx.compose.ui.geometry.CornerRadius(w*.14f),style=stroke)
        drawArc(color,0f,180f,false,Offset(w*.2f,h*.32f),androidx.compose.ui.geometry.Size(w*.6f,h*.44f),style=stroke)
        drawLine(color,Offset(w*.5f,h*.76f),Offset(w*.5f,h*.94f),stroke.width)
        drawLine(color,Offset(w*.35f,h*.94f),Offset(w*.65f,h*.94f),stroke.width)
        if(muted)drawLine(color,Offset(w*.08f,h*.08f),Offset(w*.92f,h*.92f),stroke.width)
    }
}

@Composable private fun LiquidVoiceOrb(speaking:Boolean,listening:Boolean,rms:Float){
    val transition=rememberInfiniteTransition(label="Flüssige Stimme")
    val phase by transition.animateFloat(0f,(2*PI).toFloat(),infiniteRepeatable(tween(10000,easing=LinearEasing)),label="Farbfluss")
    val palette=listOf(Color(0xFF57F2CF),Color(0xFF3DB8FF),Color(0xFF9274F9),Color(0xFFF48BDA),Color(0xFF71DEF0))
    Canvas(Modifier.size(236.dp)){
        val t=phase;val activity=if(speaking).7f+.3f*sin(t*11) else if(listening)rms else .1f
        val radius=size.minDimension*(.40f+.018f*activity);val center=Offset(size.width/2,size.height/2)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF497CED).copy(alpha=.19f),Color.Transparent),center,size.width*.52f),size.width*.52f,center)
        val circle=Path().apply{addOval(androidx.compose.ui.geometry.Rect(center.x-radius,center.y-radius,center.x+radius,center.y+radius))}
        clipPath(circle){
            drawCircle(Brush.linearGradient(listOf(Color(0xFF234381),Color(0xFF67E0D2))),radius,center)
            repeat(9){i->val a=t*(if(i%2==0)1f else -.75f)+i*1.8f;val r=radius*(.36f+.12f*sin(t*2+i));val point=center+Offset(cos(a)*r,sin(a*.91f)*r);val color=palette[i%palette.size]
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha=.95f),color.copy(alpha=.45f),Color.Transparent),point,radius*(1.0f+.13f*sin(t*3+i))),radius*1.2f,point)
            }
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha=.35f),Color.Transparent),center+Offset(-radius*.3f,-radius*.45f),radius*.85f),radius,center)
        }
        drawCircle(Color.White.copy(alpha=.22f),radius,center,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
    }
}
