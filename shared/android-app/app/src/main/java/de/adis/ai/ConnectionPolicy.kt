package de.adis.ai

import java.net.URI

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
        val candidates=(listOf(current)+saved+(if(current.isBlank()||samePin)bootstrap else emptyList())).filter{valid(it)}.map{it.trimEnd('/')}.distinct()
        return if(vpn)candidates.sortedBy{if(lan(it))1 else 0}else candidates
    }
    fun unavailable(remotePrepared:Boolean)=if(remotePrepared)
        "Laptop nicht erreichbar. Tailscale auf Handy und Laptop verbinden."
        else "Diese Adresse gehört zum Heimnetz. Für unterwegs ist ein privater VPN-Zugang nötig."
}
