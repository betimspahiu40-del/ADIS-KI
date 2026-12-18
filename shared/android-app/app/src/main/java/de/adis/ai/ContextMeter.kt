package de.adis.ai

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

@Composable fun ContextMeter(usage:JSONObject?,capacity:Int=4096){
    var open by remember{mutableStateOf(false)}
    val colors=MaterialTheme.colorScheme
    val percent=(usage?.optDouble("percent",0.0)?:0.0).coerceIn(0.0,100.0)
    val progress by animateFloatAsState((percent/100).toFloat(),tween(450),label="Kontextfüllung")
    val format=remember(Locale.getDefault()){NumberFormat.getIntegerInstance(Locale.getDefault())}
    val tint=if(percent>=90)colors.tertiary else colors.primary
    IconButton(onClick={open=true},modifier=Modifier.size(40.dp).semantics{contentDescription=ui("Kontextnutzung anzeigen")}){
        Box(Modifier.size(32.dp),contentAlignment=Alignment.Center){
            Canvas(Modifier.fillMaxSize().padding(2.dp)){
                drawCircle(colors.outline.copy(alpha=.35f),style=Stroke(2.dp.toPx()))
                drawArc(tint,-90f,360f*progress,false,style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
            }
            Text(if(usage==null)"—" else "${percent.toInt()}%",fontSize=9.sp,fontWeight=FontWeight.Medium,color=colors.onSurfaceVariant)
        }
    }
    if(open)AlertDialog(onDismissRequest={open=false},title={Text(ui("Kontext"))},text={Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
        Text((usage?.let{format.format(it.optLong("usedTokens"))}?:"—")+" / "+format.format(usage?.optInt("capacityTokens",capacity)?:capacity)+ui(" Tokens"),fontWeight=FontWeight.SemiBold,fontSize=22.sp)
        LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth(),color=tint)
        if(usage!=null && usage.optInt("capacityTokens",capacity)!=capacity)
            Text("Einstellung für neue Anfragen · ${format.format(capacity)} Tokens",fontSize=13.sp)
        Text(if(usage==null)ui("Die Nutzung wird bei der nächsten Antwort ermittelt.") else (if(usage.optBoolean("estimated",true))ui("Geschätzte Nutzung") else ui("Vom Modell gemeldete Nutzung"))+" · ${percent.toInt()}%")
        Text(if(usage?.optString("phase")=="compacting")ui("Kontext wird gerade komprimiert …") else ui("Bei 90% wird automatisch komprimiert. Der Auftrag läuft anschließend weiter."))
        Text(ui("Der vollständige Chat bleibt erhalten. Frühere Details kann die KI gezielt nachlesen. Du kannst den Auftrag jederzeit stoppen."),fontSize=12.sp,color=colors.onSurfaceVariant)
        if((usage?.optInt("compactions")?:0)>0)Text("${usage?.optInt("compactions")}× automatisch komprimiert",color=colors.primary,fontSize=12.sp)
    }},confirmButton={TextButton(onClick={open=false}){Text(ui("Verstanden"))}})
}
