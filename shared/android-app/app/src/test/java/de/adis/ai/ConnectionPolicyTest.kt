package de.adis.ai
import org.junit.Assert.*
import org.junit.Test

class ConnectionPolicyTest {
    private val pin="a".repeat(64)
    @Test fun vpnPrioritizesPrivateRemoteRoute(){
        assertEquals(listOf("https://adis-ki:8443","https://192.168.1.2:8443"),ConnectionPolicy.routes("https://192.168.1.2:8443",emptyList(),listOf("https://adis-ki:8443"),pin,pin,true))
    }
    @Test fun untrustedBootstrapCannotReceiveExistingDeviceCredential(){
        assertEquals(listOf("https://192.168.1.2:8443"),ConnectionPolicy.routes("https://192.168.1.2:8443",emptyList(),listOf("https://other:8443"),pin,"b".repeat(64),true))
    }
    @Test fun firstPairingCanUseConfiguredRoutes(){
        assertEquals(listOf("https://adis-ki:8443"),ConnectionPolicy.routes("",emptyList(),listOf("https://adis-ki:8443"),"",pin,true))
    }
    @Test fun initialPrivateInstallPrefersLanWhenVpnIsNotRunning() {
        val lan="https://192.168.10.11:8443"
        val remote="https://100.80.1.2:8443"
        val host="https://adis-ki:8443"
        assertEquals(listOf(lan,host,remote),ConnectionPolicy.routes("",emptyList(),listOf(host,remote,lan),"",pin,false))
        assertEquals(listOf(lan,remote),ConnectionPolicy.routes(remote,listOf(lan),emptyList(),pin,"",false))
    }
    @Test fun missingPinCannotAuthorizeBootstrapMigration(){
        assertEquals(listOf("https://local:8443"),ConnectionPolicy.routes("https://local:8443",emptyList(),listOf("https://other:8443"),"","",false))
    }
    @Test fun routesDoNotDowngradeTlsOrContainCredentials(){
        for(url in listOf("http://adis-ki:8443","https://token@host","https://host?key=secret","https://host/path","ftp://host"))assertFalse(url,ConnectionPolicy.valid(url))
        assertTrue(ConnectionPolicy.valid("http://10.0.2.2:18443"))
    }
    @Test fun savedRemoteRouteSurvivesNoBootstrapUpdate(){
        assertEquals(listOf("https://100.80.1.2:8443","https://192.168.1.2:8443"),ConnectionPolicy.routes("https://192.168.1.2:8443",listOf("https://100.80.1.2:8443"),emptyList(),pin,"",true))
    }
    @Test fun routesDeduplicateWithoutReorderingLanWhenVpnOff(){
        assertEquals(listOf("https://192.168.1.2:8443","https://adis-ki:8443"),ConnectionPolicy.routes("https://192.168.1.2:8443/",emptyList(),listOf("https://192.168.1.2:8443","https://adis-ki:8443"),pin.uppercase(),pin,false))
    }
    @Test fun lanDoesNotIncludeTailscaleOrPublicAddresses(){
        assertTrue(ConnectionPolicy.lan("https://192.168.178.165:8443"))
        assertTrue(ConnectionPolicy.lan("https://172.20.0.1:8443"))
        assertFalse(ConnectionPolicy.lan("https://100.80.1.2:8443"))
        assertFalse(ConnectionPolicy.lan("https://172.32.0.1:8443"))
    }
    @Test fun httpsRecoveryNeverDowngradesEvenToAStoredDevelopmentRoute(){assertEquals(listOf("https://adis-ki:8443"),ConnectionPolicy.routes("https://adis-ki:8443",listOf("http://127.0.0.1:8443"),emptyList(),pin,"",false))}

    private val now = java.time.Instant.parse("2026-02-01T10:00:00Z")
    private fun grant() = org.json.JSONObject().put("type","adis-backend-v1")
        .put("urls",org.json.JSONArray().put("https://192.168.10.2:8443"))
        .put("fingerprint",pin).put("code","Z".repeat(43)).put("expires",now.plusSeconds(300).toString())

    @Test fun installationAndPinnedRecovery(){
        val text = grant().toString()
        assertEquals(pin,ConnectionPolicy.readPairing(text,Connection(),now).getString("fingerprint"))
        val previous = Connection("https://old:8443","t".repeat(43),pin.uppercase())
        assertEquals(pin,ConnectionPolicy.readPairing(text,previous,now).getString("fingerprint"))
        assertTrue(runCatching { ConnectionPolicy.readPairing(text,previous.copy(fingerprint="b".repeat(64)),now) }.isFailure)
    }
    @Test fun qrRejectsExpiredInvalidAndMixedTls(){
        listOf(grant().put("expires",now.toString()),grant().put("type","ads"),
            grant().put("code","bad"),grant().put("fingerprint","bad"),
            grant().put("urls",org.json.JSONArray().put("https://a").put("http://127.0.0.1:8000")),
            grant().put("urls",org.json.JSONArray().put("https://user@192.168.1.1:8443")),
            grant().put("urls",org.json.JSONArray())
        ).forEach { assertTrue(runCatching { ConnectionPolicy.readPairing(it.toString(),Connection(),now) }.isFailure) }
    }
    @Test fun retryIntervalsAreBounded(){
        assertEquals(listOf(2000L,4000L,8000L,15000L,15000L),listOf(0,1,2,3,200).map(ConnectionPolicy::retryDelay))
    }
}
