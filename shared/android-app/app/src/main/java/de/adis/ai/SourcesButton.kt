package de.adis.ai

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable fun SourcesButton(sources:List<JSONObject>){
    var open by remember{mutableStateOf(false)};val context=LocalContext.current
    OutlinedButton(onClick={open=true}){Text("Quellen · ${sources.size}",fontSize=12.sp)}
    if(open)AlertDialog(onDismissRequest={open=false},title={Text(ui("Geprüfte Webquellen"))},text={Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        sources.forEach{source->val url=source.optString("url");val uri=runCatching{Uri.parse(url)}.getOrNull()
            Column{Text(source.optString("title",url),fontSize=14.sp);Text(if(source.optString("kind")=="page")ui("Seitentext gelesen") else ui("Suchtreffer · Auszug"),fontSize=10.sp,color=MaterialTheme.colorScheme.primary)
                Text(uri?.host?:url,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(uri?.scheme in listOf("https","http")&&uri?.host!=null)TextButton(onClick={try{context.startActivity(Intent(Intent.ACTION_VIEW,uri))}catch(_:Exception){}}){Text(ui("Website öffnen"))}
            }
        }
    }},confirmButton={TextButton(onClick={open=false}){Text(ui("Schließen"))}})
}
