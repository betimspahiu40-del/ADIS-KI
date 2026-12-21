package de.adis.ai

import android.content.Context
import com.google.android.gms.auth.blockstore.Blockstore
import com.google.android.gms.auth.blockstore.RetrieveBytesRequest
import com.google.android.gms.auth.blockstore.StoreBytesData
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import kotlin.coroutines.resume

/** An app-scoped entry for a previously authenticated device. No account data or chat history. */
internal object RecoveryRecord {
    fun canSave(health: JSONObject, exchanged: Boolean): Boolean =
        if (health.has("pairedDevice")) health.optBoolean("pairedDevice") else exchanged

    // Older versions do not advertise the credential kind in /health. Only the
    // specific authenticated, master-only denial can attest the device role.
    fun legacyProbe(health: JSONObject): Boolean = !health.has("pairedDevice") &&
        health.optString("name") == "ADIS KI" && health.optBoolean("tls") &&
        health.optString("version") in setOf("0.1.17", "0.1.18")

    fun legacyDevice(e: ApiFailure): Boolean = e.status == 403 &&
        e.message == "Hauptzugriff für Geräteverwaltung erforderlich"

    private fun valid(config: Connection): Boolean {
        fun secure(address: String) = address.length <= 256 && address.startsWith("https://") &&
            ConnectionPolicy.valid(address) && URI(address).port.let { it == -1 || it in 1..65535 }
        return config.token.matches(Regex("[a-zA-Z0-9_-]{43}")) &&
            config.fingerprint.matches(Regex("[a-fA-F0-9]{64}")) &&
            secure(config.url) && config.urls.size <= 8 && config.urls.all(::secure)
    }

    fun encode(connection: Connection): ByteArray? {
        if (!valid(connection)) return null
        return JSONObject().put("version", 1).put("url", connection.url)
            .put("urls", JSONArray(connection.urls)).put("pin", connection.fingerprint)
            .put("device", connection.token).toString().toByteArray(Charsets.UTF_8)
            .takeIf { it.size <= 4096 }
    }

    fun decode(bytes: ByteArray?): Connection? {
        if (bytes == null || bytes.size !in 1..4096) return null
        return try {
            val obj = JSONObject(String(bytes, Charsets.UTF_8))
            if (obj.getInt("version") != 1) return null
            val urls = obj.getJSONArray("urls")
            if (urls.length() > 8) return null
            Connection(obj.getString("url"), obj.getString("device"), obj.getString("pin"),
                List(urls.length()) { urls.getString(it) }).takeIf(::valid)
        } catch (_: Exception) { null }
    }
}

internal interface DeviceBackup {
    suspend fun restore(): Connection?
    suspend fun save(connection: Connection): Boolean
}

internal class DeviceRecovery(private val context: Context) : DeviceBackup {
    private val key = "adis.device.v1"
    private val client by lazy { Blockstore.getClient(context.applicationContext) }

    private suspend fun <T> safely(start: () -> Task<T>): T? = try {
        // Play Services may start on the first request after a reinstall.
        // A short network-style timeout used to discard valid late replies.
        withTimeoutOrNull(12_000L) {
            suspendCancellableCoroutine<T?> { continuation ->
                start().addOnCompleteListener { completed ->
                    if (continuation.isActive) continuation.resume(if (completed.isSuccessful) completed.result else null)
                }
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { null }

    override suspend fun restore(): Connection? {
        val result = safely { client.retrieveBytes(RetrieveBytesRequest.Builder().setKeys(listOf(key)).build()) }
        return RecoveryRecord.decode(result?.blockstoreDataMap?.get(key)?.bytes)
    }

    /** The caller must first verify that the backend recognizes this credential as a device session. */
    override suspend fun save(connection: Connection): Boolean {
        val record = RecoveryRecord.encode(connection) ?: return false
        val stored = safely {
            client.storeBytes(StoreBytesData.Builder().setKey(key).setBytes(record)
                .setShouldBackupToCloud(false).build())
        } == record.size
        return stored && restore() == connection
    }
}
