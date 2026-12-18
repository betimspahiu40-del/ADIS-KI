package de.adis.ai

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable fun MediaPreferencesPanel(model:AppModel){
    val s=model.state;val c=MaterialTheme.colorScheme
    val p=s.settings.optJSONObject("media")?:JSONObject().put("imageResolution","4k").put("videoResolution","1080p").put("videoSeconds",10).put("videoFps",24).put("quality","balanced").put("sound",true).put("narration",true)
    fun save(key:String,value:Any){model.saveSettings(JSONObject().put("media",JSONObject().put(key,value)))}
    Panel{
        Text(ui("Bilder & Videos"),fontWeight=FontWeight.SemiBold,fontSize=17.sp)
        Text(ui("4K wird mit KI verbessert und hochskaliert. Die native Modellauflösung ist geringer. Höhere Bildraten verwenden berechnete Zwischenbilder."),fontSize=11.sp,color=c.onSurfaceVariant)
        MediaChoice(ui("Bildauflösung"),p.optString("imageResolution","4k"),listOf("1024" to "1024 × 1024","2048" to "2048 × 2048","4k" to "4K · 3840 × 2160","4k-square" to ui("4K Quadrat · 4096 × 4096")),s.connected){save("imageResolution",it)}
        MediaChoice(ui("Videoauflösung"),p.optString("videoResolution","1080p"),listOf("native" to ui("576 × 320 · nativ"),"720p" to "HD · 1280 × 720","1080p" to "Full HD · 1920 × 1080","4k" to "4K · 3840 × 2160"),s.connected){save("videoResolution",it)}
        MediaChoice(ui("Cliplänge"),p.optInt("videoSeconds",10).toString(),listOf(2,5,10,15,20,30).map{it.toString() to "$it Sekunden"},s.connected){save("videoSeconds",it.toInt())}
        MediaChoice(ui("Bildrate"),p.optInt("videoFps",24).toString(),listOf(4,8,12,24,30).map{it.toString() to "$it Bilder/s"},s.connected){save("videoFps",it.toInt())}
        MediaChoice(ui("Detailgrad"),p.optString("quality","balanced"),listOf("balanced" to ui("Ausgewogen"),"high" to ui("Mehr Details · langsamer")),s.connected){save("quality",it)}
        Row(verticalAlignment=Alignment.CenterVertically){Text(ui("Generierte Geräusche"),Modifier.weight(1f),fontSize=13.sp);Switch(p.optBoolean("sound",true),{save("sound",it)},enabled=s.connected)}
        Row(verticalAlignment=Alignment.CenterVertically){Text(ui("Deutsche Erzählstimme"),Modifier.weight(1f),fontSize=13.sp);Switch(p.optBoolean("narration",true),{save("narration",it)},enabled=s.connected)}
        Text(ui("Standard: 10 Sekunden. Überlappende Generierungsfenster erzeugen neue Bewegung. Längere Clips benötigen mehr Rechenzeit."),fontSize=11.sp,color=c.onSurfaceVariant)
    }
}
@Composable private fun MediaChoice(label:String,value:String,options:List<Pair<String,String>>,enabled:Boolean,onSelect:(String)->Unit){
    var open by remember{mutableStateOf(false)}
    Column(Modifier.fillMaxWidth()){
        Text(label,fontSize=12.sp)
        Box{OutlinedButton(onClick={open=true},enabled=enabled,modifier=Modifier.fillMaxWidth()){Text(options.find{it.first==value}?.second?:value,fontSize=12.sp)}
            DropdownMenu(open,{open=false}){options.forEach{(key,text)->DropdownMenuItem(text={Text(text)},onClick={open=false;onSelect(key)})}}
        }
    }
}
