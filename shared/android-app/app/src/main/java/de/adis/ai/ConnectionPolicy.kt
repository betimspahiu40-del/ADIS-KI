package de.adis.ai

import java.net.URI
import java.time.Instant
import org.json.JSONObject

/** Every automatic route belongs to the same pinned backend. No TLS downgrade. */
object ConnectionPolicy {
    fun valid(url:String):Boolean=try {
        val u=URI(url)
        u.host!=null&&u.userInfo==null&&u.rawQuery==null&&u.rawFragment==null&&(u.path.isNullOrEmpty()||u.path=="/")&&
            (u.scheme=="https"||(u.scheme=="http"&&u.host in listOf("127.0.0.1","localhost","10.0.2.2")))
    }catch(_:Exception){false}
    fun lan(url:String):Boolean {
        val host=try{URI(url).host?:""}catch(_:Exception){""}
        val parts=host.split('.').mapNotNull{it.toIntOrNull()}
        return parts.size==4&&parts.all{it in 0..255}&&(parts[0]==10||(parts[0]==192&&parts[1]==168)||(parts[0]==172&&parts[1] in 16..31))
    }
    fun routes(current:String,saved:List<String>,bootstrap:List<String>,currentPin:String,bootstrapPin:String,vpn:Boolean):List<String> {
        fun pin(p:String)=p.replace(":","").replace(" ","").lowercase()
        val samePin=pin(currentPin).matches(Regex("[a-f0-9]{64}"))&&pin(currentPin)==pin(bootstrapPin)
        val secure=try{URI(current).scheme=="https"}catch(_:Exception){false}
        val candidates=(listOf(current)+saved+(if(current.isBlank()||samePin)bootstrap else emptyList())).filter{valid(it)&&(!secure||URI(it).scheme=="https")}.map{it.trimEnd('/')}.distinct()
        // Avoid trying unreachable VPN hostnames first on a home Wi-Fi connection.
        // Kotlin's stable ordering preserves the last good route within each group.
        return candidates.sortedBy { if (lan(it) == vpn) 1 else 0 }
    }
    fun retryDelay(failures: Int): Long = when (failures) {
        0 -> 2_000L
        1 -> 4_000L
        2 -> 8_000L
        else -> 15_000L
    }

    /** Never move a saved connection to a different server through a QR scan. */
    fun readPairing(text: String, current: Connection, now: Instant = Instant.now()): JSONObject {
        require(text.length in 140..1400)
        val grant = JSONObject(text)
        require(grant.optString("type") == "adis-backend-v1")
        require(grant.getString("code").matches(Regex("[A-Za-z0-9_-]{43}")))
        val pin = grant.getString("fingerprint").lowercase()
        require(pin.matches(Regex("[0-9a-f]{64}")))
        val expires = Instant.parse(grant.getString("expires"))
        require(expires.isAfter(now) && expires.isBefore(now.plusSeconds(600)))
        val urls = grant.getJSONArray("urls")
        require(urls.length() in 1..6)
        for (i in 0 until urls.length()) {
            val url = urls.getString(i)
            require(url.length <= 160 && valid(url) && url.startsWith("https://") &&
                URI(url).port.let { it == -1 || it in 1..65535 })
        }
        if (current.token.isNotBlank()) {
            require(current.fingerprint.replace(":", "").replace(" ", "").equals(pin, true))
        }
        return grant
    }

    fun unavailable(remotePrepared:Boolean)=if(remotePrepared)
        "Laptop nicht erreichbar. Tailscale auf Handy und Laptop verbinden."
        else "Diese Adresse gehört zum Heimnetz. Für unterwegs ist ein privater VPN-Zugang nötig."
}
