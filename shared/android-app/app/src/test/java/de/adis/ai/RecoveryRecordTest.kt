package de.adis.ai

import org.junit.Assert.*
import org.junit.Test

class RecoveryRecordTest {
    private val connection = Connection("https://192.168.9.4:8443","b".repeat(43),"e".repeat(64),
        listOf("https://192.168.9.4:8443", "https://laptop:8443"))

    @Test fun backupRequiresDeviceProvenance() {
        val health = org.json.JSONObject()
        assertFalse(RecoveryRecord.canSave(health, false))
        assertTrue(RecoveryRecord.canSave(health, true))
        assertFalse(RecoveryRecord.canSave(health.put("pairedDevice", false), true))
        assertTrue(RecoveryRecord.canSave(health.put("pairedDevice", true), false))
    }

    @Test fun legacySupportIsLimitedToAnAuthenticatedRoleCheck() {
        val health = org.json.JSONObject().put("name","ADIS KI").put("version","0.1.17").put("tls",true)
        assertTrue(RecoveryRecord.legacyProbe(health))
        assertFalse(RecoveryRecord.legacyProbe(health.put("tls",false)))
        assertFalse(RecoveryRecord.legacyProbe(health.put("tls",true).put("version","0.1.19")))
        assertFalse(RecoveryRecord.legacyProbe(health.put("version","0.1.17").put("pairedDevice",false)))
        val reason = "Hauptzugriff für Geräteverwaltung erforderlich"
        assertTrue(RecoveryRecord.legacyDevice(ApiFailure(403,reason)))
        assertFalse(RecoveryRecord.legacyDevice(ApiFailure(401,reason)))
        assertFalse(RecoveryRecord.legacyDevice(ApiFailure(403,"Forbidden")))
    }

    @Test fun roundTripsOnlyThePinnedDeviceRecord() {
        assertEquals(connection, RecoveryRecord.decode(RecoveryRecord.encode(connection)))
        assertNull(RecoveryRecord.encode(connection.copy(token="")))
        assertNull(RecoveryRecord.encode(connection.copy(fingerprint="ab")))
        assertNull(RecoveryRecord.encode(connection.copy(url="http://localhost:8443")))
        assertNull(RecoveryRecord.encode(connection.copy(urls=listOf("https://user@bad.invalid"))))
        assertNull(RecoveryRecord.encode(connection.copy(urls=List(12){connection.url})))
    }
    @Test fun rejectsMissingTruncatedAndUntrustedFields() {
        assertNull(RecoveryRecord.decode(null))
        assertNull(RecoveryRecord.decode(ByteArray(4097)))
        assertNull(RecoveryRecord.decode("{".toByteArray()))
        val text = String(RecoveryRecord.encode(connection)!!)
        assertFalse(text.contains("messages"))
        assertNull(RecoveryRecord.decode(text.replace("https://","http://").toByteArray()))
        assertNull(RecoveryRecord.decode(text.replace("version","unsupported").toByteArray()))
    }
}
