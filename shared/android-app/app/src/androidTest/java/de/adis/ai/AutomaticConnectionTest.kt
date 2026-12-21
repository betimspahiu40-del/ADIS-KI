package de.adis.ai

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Only this isolated test application may clear its private test preferences. */
@RunWith(AndroidJUnit4::class)
class AutomaticConnectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val session = "d".repeat(43)
    private val code = "c".repeat(43)
    private val saved = AtomicReference<ByteArray?>()
    private val reads = AtomicInteger()
    private val saves = AtomicInteger()
    private val settingsReads = AtomicInteger()
    private var slowBackup = false
    private var failedReads = 0
    private var grantUsed = false
    private var interruptSettings = false
    private val pairs = AtomicInteger()
    private val renewals = AtomicInteger()
    private val queries = AtomicInteger()
    private val authErrors = AtomicInteger()
    private val backup = object : DeviceBackup {
        override suspend fun restore(): Connection? {
            val attempt = reads.incrementAndGet()
            if (attempt <= failedReads || (attempt == 1 && slowBackup)) return null
            return RecoveryRecord.decode(saved.get())
        }
        override suspend fun save(connection: Connection): Boolean {
            if (saves.incrementAndGet() == 1 && slowBackup) return false
            val encoded = RecoveryRecord.encode(connection) ?: return false
            saved.set(encoded)
            return true
        }
    }

    @Before fun resetTestProfile() {
        check(app.packageName == "de.adis.ai.debug.recoveryqa")
        for (name in listOf("secure_connection", "installation", "pending_response")) {
            check(app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit())
        }
    }

    private fun withModel(setup: JSONObject?, test: (AppModel) -> Unit) {
        val store = ViewModelStore()
        lateinit var model: AppModel
        instrumentation.runOnMainSync {
            val factory = object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return modelClass.cast(AppModel(app, backup, setup))!!
                }
            }
            model = ViewModelProvider(store, factory)[AppModel::class.java]
        }
        try { test(model) } finally { instrumentation.runOnMainSync { store.clear() } }
    }

    private fun awaitState(model: AppModel, description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var ok = false
            instrumentation.runOnMainSync { ok = condition() }
            if (ok) return
            SystemClock.sleep(80)
        }
        fail("$description, status = " + model.state.status)
    }

    private fun withServer(legacy: Boolean = false, test: (Connection) -> Unit) {
        val identity = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("127.0.0.1").rsa2048().build()
        val certs = HandshakeCertificates.Builder().heldCertificate(identity).build()
        val pin = MessageDigest.getInstance("SHA-256").digest(identity.certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        val server = MockWebServer()
        server.useHttps(certs.sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path
                val credential = if (path == "/api/v1/pair") code else session
                if (request.getHeader("Authorization") != "Bearer $credential" ||
                    request.getHeader("Accept-Language").isNullOrBlank()) {
                    authErrors.incrementAndGet()
                    return MockResponse().setResponseCode(401).setBody("{}")
                }
                return when (path) {
                    "/api/v1/pair" -> {
                        pairs.incrementAndGet()
                        if (grantUsed) return MockResponse().setResponseCode(403).setBody(
                            """{"error":"Diese Kopplung wurde bereits von einer anderen Installation verwendet"}""")
                        MockResponse().setBody(JSONObject().put("token", session).toString())
                    }
                    "/api/v1/health" -> {
                        val h = JSONObject().put("name","ADIS KI").put("tls",true).put("ollama",true)
                            .put("version", if (legacy) "0.1.17" else "0.1.19")
                        if (!legacy) h.put("pairedDevice",true)
                        MockResponse().setBody(h.toString())
                    }
                    "/api/v1/pairing/devices" -> {
                        queries.incrementAndGet()
                        MockResponse().setResponseCode(403).setBody("""{"error":"Hauptzugriff für Geräteverwaltung erforderlich"}""")
                    }
                    "/api/v1/pairing/renew" -> {
                        renewals.incrementAndGet()
                        MockResponse().setBody("{}")
                    }
                    "/api/v1/settings" -> if (settingsReads.incrementAndGet() == 1 && interruptSettings)
                        MockResponse().setResponseCode(503).setBody("{}")
                    else MockResponse().setBody("""{"model":"test","num_ctx":16384}""")
                    "/api/v1/chats" -> MockResponse().setBody("[]")
                    else -> MockResponse().setBody("{}")
                }
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val address = "https://127.0.0.1:" + server.port
        try { test(Connection(address, session, pin, listOf(address))) }
        finally { server.shutdown() }
        assertEquals(0, authErrors.get())
    }

    private fun setup(c: Connection) = JSONObject().put("urls", JSONArray(c.urls))
        .put("fingerprint", c.fingerprint).put("code", code)

    /** Run with the same random fixture on each side of a real QA package reinstall.
     * Requires a Google Play-enabled test emulator with Android Backup enabled. */
    @Test fun sameDeviceReinstallCheck() {
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("adisCheckRestore")
        org.junit.Assume.assumeTrue(mode in listOf("save","read"))
        val marker = args.getString("adisFixture")!!
        require(marker.matches(Regex("[a-f0-9]{43}")))
        val expected = Connection("https://127.0.0.1:1", marker, "f".repeat(64))
        val real = DeviceRecovery(app)
        runBlocking {
            if (mode == "save") assertTrue("Google Block Store unavailable", real.save(expected))
            assertTrue("The QA fixture did not round-trip", real.restore() == expected)
        }
    }

    @Test fun personalSetupThenRestoreAndRestartWithoutRepeatedPairing() {
        withServer { connection ->
            withModel(setup(connection)) { model ->
                awaitState(model, "Personal provisioning") {
                    model.state.connected && saved.get() != null && renewals.get() == 1
                }
                assertEquals(16384, model.state.settings.getInt("num_ctx"))
                assertEquals(connection, Vault(app).load())
                assertEquals(1, pairs.get())
            }
            // Only the app-scoped backup survives this simulated reinstall.
            resetTestProfile()
            withModel(null) { model ->
                awaitState(model,"Restored binding") { model.state.connected && renewals.get() == 2 }
                assertEquals(connection, Vault(app).load())
                assertTrue(model.connectionLocked)
            }
            saved.set(null)
            withModel(setup(connection.copy(fingerprint="a".repeat(64)))) { model ->
                awaitState(model, "Normal restart") { model.state.connected && saved.get()!=null }
                assertEquals(connection, model.connection)
                assertEquals(1, pairs.get())
            }
            assertEquals(0, queries.get())
        }
    }

    @Test fun slowPlayServicesAndUsedGrantRestoreWithoutReplayingPair() {
        withServer { connection ->
            saved.set(RecoveryRecord.encode(connection))
            slowBackup = true
            grantUsed = true
            withModel(setup(connection)) { model ->
                instrumentation.runOnMainSync { model.networkResume() }
                try {
                    awaitState(model, "Delayed recovery") { model.state.connected && renewals.get() == 1 }
                    assertEquals(connection, Vault(app).load())
                    assertEquals(1, pairs.get())
                    assertEquals(2, reads.get())
                } finally { instrumentation.runOnMainSync { model.networkPause() } }
            }
        }
    }

    @Test fun successfulExchangeSurvivesSettingsOutageAndDelayedSave() {
        withServer { connection ->
            slowBackup = true
            interruptSettings = true
            withModel(setup(connection)) { model ->
                awaitState(model, "Saved before failed settings") { !model.state.loading && model.connectionLocked }
                assertFalse(model.state.connected)
                assertEquals(connection, Vault(app).load())
            }
            withModel(setup(connection)) { model ->
                awaitState(model, "Background retry") { model.state.connected && saved.get() != null }
                assertEquals(connection, RecoveryRecord.decode(saved.get()))
                assertEquals(2, settingsReads.get())
                assertEquals(2, saves.get())
                assertEquals(1, pairs.get())
            }
        }
    }

    @Test fun foregroundRecoveryKeepsTryingAfterSeveralUnavailableReplies() {
        withServer { connection ->
            saved.set(RecoveryRecord.encode(connection))
            failedReads = 4
            withModel(null) { model ->
                awaitState(model, "First restore lookup") { !model.state.loading && reads.get() == 1 }
                for (attempt in 2..5) {
                    instrumentation.runOnMainSync { model.networkPause(); model.networkResume() }
                    awaitState(model, "Restore lookup $attempt") { reads.get() >= attempt }
                }
                try {
                    awaitState(model, "Recovered without a provisioning APK") {
                        model.state.connected && model.recoveryVerified
                    }
                    assertEquals(connection, Vault(app).load())
                    assertEquals(0, pairs.get())
                } finally { instrumentation.runOnMainSync { model.networkPause() } }
            }
        }
    }

    @Test fun legacyBindingIsRecognizedWithoutGrantOrRenewal() {
        withServer(legacy=true) { connection ->
            Vault(app).save(connection)
            withModel(null) { model ->
                awaitState(model,"Authenticated legacy device") { model.state.connected && saved.get()!=null }
                assertEquals(connection, RecoveryRecord.decode(saved.get()))
                assertEquals(0, renewals.get())
                assertEquals(1, queries.get())
                assertEquals(0, pairs.get())
            }
        }
    }

    @Test fun mismatchedCertificateNeverReceivesCredentials() {
        withServer { connection ->
            withModel(setup(connection.copy(fingerprint="0".repeat(64)))) { model ->
                awaitState(model,"Refused untrusted host") { !model.state.loading }
                assertFalse(model.state.connected)
                assertFalse(model.connectionLocked)
                assertNull(saved.get())
                assertEquals(0, pairs.get())
                assertEquals(0, renewals.get())
            }
        }
    }
}
