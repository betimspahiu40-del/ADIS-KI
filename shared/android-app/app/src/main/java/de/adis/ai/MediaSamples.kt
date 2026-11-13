package de.adis.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import kotlin.math.max

data class VideoSample(val bytes:ByteArray,val timestampMs:Long)
data class SampledVideo(val durationMs:Long,val frames:List<VideoSample>)

object MediaSamples{
    fun video(context:Context,uri:Uri):SampledVideo{
        val retriever=MediaMetadataRetriever()
        try{
            retriever.setDataSource(context,uri)
            val duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?:error("Videolänge nicht lesbar")
            require(duration in 1..120000){"Bitte einen Videoclip bis zwei Minuten wählen."}
            val times=listOf(0L,duration/3,duration*2/3,(duration-100).coerceAtLeast(0)).distinct().sorted()
            val frames=times.map{time->
                val bitmap=if(Build.VERSION.SDK_INT>=27)retriever.getScaledFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST,640,640)
                    else retriever.getFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST)
                requireNotNull(bitmap){"Videobild bei "+time+" ms nicht lesbar"}
                val ratio=(640.0/max(bitmap.width,bitmap.height)).coerceAtMost(1.0)
                val scaled=if(ratio<1)Bitmap.createScaledBitmap(bitmap,max(1,(bitmap.width*ratio).toInt()),max(1,(bitmap.height*ratio).toInt()),true)else bitmap
                try{val out=ByteArrayOutputStream();check(scaled.compress(Bitmap.CompressFormat.JPEG,85,out));VideoSample(out.toByteArray(),time)}
                finally{if(scaled!==bitmap)scaled.recycle();bitmap.recycle()}
            }
            return SampledVideo(duration,frames)
        }finally{retriever.release()}
    }
}
