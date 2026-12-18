package de.adis.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.content.ContextCompat
import java.security.MessageDigest
import kotlinx.coroutines.*
import org.json.JSONArray

internal class PhoneLink(context: Context) {
    private val storage = context.getSharedPreferences("phone-connect", Context.MODE_PRIVATE)
    private fun owner(connection: Connection) = MessageDigest.getInstance("SHA-256").digest(connection.token.toByteArray())
        .joinToString("") { "%02x".format(it) }
    fun load(connection: Connection): String =
        if (connection.token.isNotBlank() && storage.getString("owner", "") == owner(connection)) storage.getString("id", "").orEmpty() else ""
    fun save(connection: Connection, id: String) {
        storage.edit().putString("owner", owner(connection)).putString("id", id).commit()
    }
    fun monitor(enabled: Boolean) { storage.edit().putBoolean("monitor", enabled).apply() }
    fun monitoring() = storage.getBoolean("monitor", false)
    fun clear() { storage.edit().clear().apply() }
}

class PhoneMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitor: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val link = PhoneLink(this)
        if (intent?.action == STOP) {
            link.monitor(false)
            stopSelf()
            return START_NOT_STICKY
        }
        val connection = Vault(this).load()
        val id = link.load(connection)
        if (id.isBlank() || !link.monitoring()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Phone Connect", NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTIFICATION, notification(ui("Desktop-Verbindung im Hintergrund aktiv")))
        monitor?.cancel()
        monitor = scope.launch {
            val api = Api(connection)
            var lastStatus = ""
            try {
                while (isActive) {
                    val status = try {
                        val jobs = withTimeout(9500) { api.json("/phone-connect/links/$id/chats") as JSONArray }.objects()
                        val active = jobs.firstOrNull { it.optBoolean("running") }
                        if (active != null) ui("Aktiver Auftrag · ") + active.optString("project", "Desktop")
                        else ui("Desktop-Verbindung im Hintergrund aktiv")
                    } catch (_: TimeoutCancellationException) {
                        ui("Verbindung zum Laptop wird wiederhergestellt")
                    } catch (e: ApiFailure) {
                        if (e.status == 401 || e.status == 403 || e.status == 404) {
                            link.clear()
                            stopSelf(startId)
                            return@launch
                        }
                        ui("Verbindung zum Laptop wird wiederhergestellt")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        ui("Verbindung zum Laptop wird wiederhergestellt")
                    }
                    if (lastStatus != status) {
                        notifications.notify(NOTIFICATION, notification(status))
                        lastStatus = status
                    }
                    delay(8000)
                }
            } finally { api.close() }
        }
        return START_STICKY
    }

    private fun notification(status: String): Notification {
        val open = PendingIntent.getActivity(this, NOTIFICATION,
            Intent(this, MainActivity::class.java).putExtra("phoneConnect", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, NOTIFICATION + 1, Intent(this, PhoneMonitorService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_adis).setContentTitle(ui("ADIS KI wurde gekoppelt")).setContentText(status)
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, ui("Hintergrund stoppen"), stop).build()).build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val CHANNEL = "adis-phone-connect"
        private const val NOTIFICATION = 1826
        private const val STOP = "de.adis.ai.PHONE_MONITOR_STOP"
        fun start(context: Context) {
            PhoneLink(context).monitor(true)
            try { ContextCompat.startForegroundService(context, Intent(context, PhoneMonitorService::class.java)) }
            catch (e: Exception) { PhoneLink(context).monitor(false); throw e }
        }
        fun stop(context: Context) {
            PhoneLink(context).monitor(false)
            context.stopService(Intent(context, PhoneMonitorService::class.java))
        }
    }
}
