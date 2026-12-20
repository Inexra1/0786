package app.hushai.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Keeps the Redmi acting as a local-only AI inference host while its foreground
 * notification is visible. The HTTP listener is bound to the device's Wi-Fi
 * interface; clients must present the per-install bearer token.
 */
class AiHostService : Service() {
    companion object {
        const val ACTION_START = "app.novamp.android.action.START_AI_HOST"
        const val EXTRA_TIER = "model_tier"
        private const val CHANNEL_ID = "novamp_ai_host"
        private const val NOTIFICATION_ID = 8765
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var bridge: NativeBridge? = null
    private var httpServer: NovampHttpServer? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }

        val tier = intent.getStringExtra(EXTRA_TIER) ?: "swift"
        startForeground(NOTIFICATION_ID, buildNotification("Preparing local AI host…"))
        serviceScope.launch {
            try {
                val model = MODELS[tier] ?: MODELS.getValue("swift")
                val modelFile = File(File(filesDir, "models"), model.fileName)
                if (!modelFile.exists() || modelFile.length() < 1_000_000L) {
                    stopSelf()
                    return@launch
                }

                val native = NativeBridge()
                bridge = native
                val loaded = native.loadModel(modelFile.absolutePath, 2048, 3)
                if (!loaded) {
                    stopSelf()
                    return@launch
                }

                val token = getOrCreateHostToken(this@AiHostService)
                val server = NovampHttpServer(token) { prompt ->
                    val formatted = "<|im_start|>system\nYou are Novamp, a concise helpful AI assistant. You are running locally on the user's phone. Do not claim to have internet access.\n/no_think<|im_end|>\n<|im_start|>user\n$prompt<|im_end|>\n<|im_start|>assistant\n"
                    synchronized(native) { native.generate(formatted, 256) }
                }
                server.start()
                httpServer = server
                val ip = getLocalWifiIpv4(this@AiHostService)
                updateNotification("Ready at $ip:8765")
            } catch (_: Exception) {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Novamp AI host", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Novamp AI host")
            .setContentText(message)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
    }

    override fun onDestroy() {
        httpServer?.stop()
        bridge?.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
