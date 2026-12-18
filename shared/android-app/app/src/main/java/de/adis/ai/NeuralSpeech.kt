package de.adis.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.*
import java.io.File
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Piper WAV audio from the pinned personal backend; never invokes Android TextToSpeech. */
class NeuralSpeech(private val context:Context){
    private var player:MediaPlayer?=null;private var api:Api?=null
    private var generation=0
    fun stop(){generation++;player?.let{try{it.stop()}catch(_:Exception){};it.release()};player=null;api?.close();api=null}
    suspend fun say(connection:Connection,text:String,preferences:JSONObject?=null,onPlaying:(Boolean)->Unit={}){
        stop();val current=generation
        val chunks=SpeechText.segments(text);val client=Api(connection);api=client
        try{coroutineScope{
            var pending=chunks.firstOrNull()?.let{chunk->async{client.speech(chunk,preferences)}}
            for(index in chunks.indices){
                ensureActive();if(current!=generation)throw CancellationException()
                val bytes=checkNotNull(pending).await()
                pending=chunks.getOrNull(index+1)?.let{chunk->async{client.speech(chunk,preferences)}}
                val file=File.createTempFile("piper-playback-", ".wav", context.cacheDir)
                try {
                    withContext(Dispatchers.IO){file.writeBytes(bytes)}
                    onPlaying(true);play(file)
                } finally {onPlaying(false);file.delete()}
            }
        }}finally{if(api===client)api=null;client.close();onPlaying(false)}
    }
    private suspend fun play(file:File)=withContext(Dispatchers.Main.immediate){suspendCancellableCoroutine<Unit>{continuation->
        val p=MediaPlayer();player=p
        fun release(){if(player===p)player=null;try{p.release()}catch(_:Exception){}}
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        p.setOnCompletionListener{release();if(continuation.isActive)continuation.resume(Unit)}
        p.setOnErrorListener{_,_,_->release();if(continuation.isActive)continuation.resumeWithException(IllegalStateException(ui("Audio konnte nicht abgespielt werden")));true}
        p.setOnPreparedListener{if(continuation.isActive)it.start()else release()}
        continuation.invokeOnCancellation{android.os.Handler(android.os.Looper.getMainLooper()).post{if(player===p){player=null;try{p.stop()}catch(_:Exception){};release()}}}
        try{p.setDataSource(file.absolutePath);p.prepareAsync()}catch(e:Exception){release();if(continuation.isActive)continuation.resumeWithException(e)}
    }}
}
