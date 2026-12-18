package de.adis.ai

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
fun VoicePreferencesPanel(connection: Connection, connected: Boolean) {
    val context = LocalContext.current
    val player = remember { NeuralSpeech(context) }
    val scope = rememberCoroutineScope()
    var catalog by remember(connection) { mutableStateOf<JSONObject?>(null) }
    var options by remember(connection) { mutableStateOf(JSONObject()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    DisposableEffect(player) { onDispose { player.stop() } }
    LaunchedEffect(connection, connected, refresh) {
        catalog = null
        message = if (connected) "Stimmen werden geladen …" else ui("Verbinde zuerst dein Backend.")
        if (!connected) return@LaunchedEffect
        val api = Api(connection)
        try {
            val response = api.json("/voice") as JSONObject
            val saved = response.optJSONObject("preferences") ?: error(ui("Das Backend benötigt das Stimmen-Update."))
            response.getJSONArray("available")
            response.getJSONArray("presets")
            options = saved
            catalog = response
            message = if (response.optBoolean("ready")) "" else ui("Piper muss am Laptop eingerichtet sein.")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = e.message ?: ui("Stimmen konnten nicht geladen werden.") }
        finally { api.close() }
    }
    fun change(key: String, value: Any) {
        options = JSONObject(options.toString()).put(key, value)
        message = ""
    }
    Panel {
        Text(ui("Stimme ändern"), style = MaterialTheme.typography.titleMedium)
        val voices = catalog
        if (voices != null) {
            val available = voices.getJSONArray("available")
            val ids = (0 until available.length()).map { available.getString(it) }
            val presets = voices.getJSONArray("presets")
            repeat(presets.length()) {
                val preset = presets.getJSONObject(it)
                val id = preset.getString("id")
                FilterChip(options.optString("preset") == id, { change("preset", id) },
                    label = { Text(preset.getString("label")) }, enabled = !busy && id in ids)
            }
            FilterChip(options.optString("preset") == "custom", { change("preset", "custom") },
                label = { Text(ui("Eigene Stimme einstellen")) }, enabled = !busy && "male" in ids)
            if (options.optString("preset") == "custom") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(options.optString("base") == "male", {
                        change("base", "male")
                    }, label = { Text("Thorsten") }, enabled = !busy)
                    FilterChip(options.optString("base") == "female", {
                        options = JSONObject(options.toString()).put("base", "female").put("tone", "neutral")
                    }, label = { Text("Kerstin") }, enabled = !busy && "female" in ids)
                }
                if (options.optString("base") == "male") {
                    Text(ui("Stimmung"))
                    listOf("neutral" to ui("Klar"), "friendly" to ui("Freundlich"), "calm" to ui("Ruhig"), "angry" to ui("Verärgert")).forEach { (id, label) ->
                        FilterChip(options.optString("tone") == id, { change("tone", id) },
                            label = { Text(label) }, enabled = !busy && (id == "neutral" || id in ids))
                    }
                }
                if (voices.optBoolean("pitchAvailable")) {
                    VoiceSlider(ui("Tonhöhe"), options.optDouble("pitch",0.0), -4f..4f, !busy, " HT") { change("pitch", it) }
                }
                VoiceSlider(ui("Tempo"), options.optDouble("speed",.96)*100, 80f..120f, !busy) { change("speed",it/100) }
                VoiceSlider(ui("Lautstärke"), options.optDouble("volume",1.0)*100, 65f..125f, !busy) { change("volume",it/100) }
                VoiceSlider(ui("Betonung"), options.optDouble("emphasis",1.0)*100, 70f..130f, !busy) { change("emphasis",it/100) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = connected && !busy && voices.optBoolean("ready"), onClick = {
                    scope.launch {
                        busy = true
                        message = ui("Hörprobe wird vorbereitet …")
                        try { player.say(connection, ui("Hallo, ich bin ADIS. Schön, dass du da bist."), options); message = "" }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { message = e.message ?: ui("Hörprobe fehlgeschlagen.") }
                        finally { busy = false }
                    }
                }) { Text(ui("Hörprobe")) }
                Button(enabled = connected && !busy && voices.optBoolean("ready"), onClick = {
                    scope.launch {
                        busy = true
                        val api = Api(connection)
                        try {
                            options = api.json("/voice/preferences","PUT",options) as JSONObject
                            message = ui("Stimme gespeichert")
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { message = e.message ?: ui("Speichern fehlgeschlagen.") }
                        finally { api.close(); busy = false }
                    }
                }) { Text(ui("Speichern")) }
            }
        } else if (connected && message != "Stimmen werden geladen …") {
            TextButton(onClick = { refresh++ }) { Text(ui("Erneut laden")) }
        }
        if (message.isNotBlank()) Text(ui(message),style=MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun VoiceSlider(label:String, value:Double, range:ClosedFloatingPointRange<Float>, enabled:Boolean,
                        unit:String=" %", set:(Double)->Unit) {
    Text("$label · ${value.roundToInt()}$unit")
    Slider(value.toFloat(), { set(it.roundToInt().toDouble()) }, Modifier.fillMaxWidth(),
        enabled=enabled, valueRange=range, steps=(range.endInclusive-range.start).toInt()-1)
}
