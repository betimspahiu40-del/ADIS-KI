package de.adis.ai

import android.app.Application
import android.content.res.Configuration
import org.json.JSONObject
import java.util.Locale

/** Static interface copy only. Neither commands nor user data are translated here. */
internal class UiStrings(locale: Locale, private val read: (String) -> String) {
    private val language = when (val code = locale.language.lowercase(Locale.ROOT)) {
        "iw" -> "he"
        "in" -> "id"
        "ji" -> "yi"
        "nb", "nn" -> "no"
        "fil" -> "tl"
        "zh" -> if (locale.script == "Hant" || locale.country in setOf("HK","TW","MO")) "zh-hant" else "zh"
        else -> code.takeIf { it.matches(Regex("[a-z]{2,3}")) } ?: "en"
    }
    private fun load(id: String): Map<String, String> = try {
        val json = JSONObject(read("$id.json"))
        json.keys().asSequence().associateWith { key -> json.optString(key) }.filterValues { it.isNotBlank() }
    } catch (_: Exception) { emptyMap() }
    private val english = if (language == "de") emptyMap() else load("en")
    private val translated = if (language == "en" || language == "de") emptyMap() else load(language)

    operator fun get(key: String): String {
        if (english.isEmpty() || key.isBlank()) return key
        val plain = key.trim()
        val en = english[plain] ?: return key
        val localized = translated[en] ?: en
        return if (plain.length == key.length) localized
            else key.takeWhile { it.isWhitespace() } + localized + key.takeLastWhile { it.isWhitespace() }
    }
}

class AdisApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        load(resources.configuration)
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        load(newConfig)
    }
    private var currentLocale: Locale? = null
    private fun load(config: Configuration) {
        val locale = config.locales[0] ?: Locale.getDefault()
        if (locale == currentLocale) return
        strings = UiStrings(locale) { name -> assets.open(name).bufferedReader().use { it.readText() } }
        currentLocale = locale
    }
}

@Volatile private var strings: UiStrings? = null
internal fun ui(key: String): String = strings?.get(key) ?: key
