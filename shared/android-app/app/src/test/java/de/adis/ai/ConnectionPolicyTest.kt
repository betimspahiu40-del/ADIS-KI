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
}
