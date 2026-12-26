package app.hushai.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/**
 * What the Wi-Fi host is actually doing. The UI renders these states only; it never assumes
 * the host is up because a button was pressed.
 */
sealed class HostStatus {
    object Stopped : HostStatus()
    object Starting : HostStatus()
    data class Loading(val modelName: String) : HostStatus()
    /** Ready means the model is resident, the port is bound, and an authenticated /health check passed. */
    data class Ready(val address: String) : HostStatus()
    data class Failed(val message: String) : HostStatus()
}

/** An expected, user-explainable startup failure. */
private class HostFailure(message: String) : Exception(message)

/**
 * Keeps the Redmi acting as a local-only AI inference host while its foreground notification is
 * visible. The HTTP listener is bound to the device's Wi-Fi interface; clients must present the
 * per-install 4-digit PIN. The model is loaded through [ModelRuntime], pinned for the host's
 * lifetime, and released when the host stops.
 */
class AiHostService : Service() {
    companion object {
        const val ACTION_START = "app.novamp.android.action.START_AI_HOST"
        const val EXTRA_TIER = "model_tier"
        private const val CHANNEL_ID = "novamp_ai_host"
        private const val NOTIFICATION_ID = 8765
        private const val MIN_MODEL_BYTES = 1_000_000L
        private const val HOST_CONTEXT_TOKENS = 2048
        private const val HOST_MAX_TOKENS = 256
        /** How long a Wi-Fi request waits for a local chat generation before answering "busy". */
        private const val HOST_BUSY_WAIT_MS = 60_000L

        private val _status = MutableStateFlow<HostStatus>(HostStatus.Stopped)
        val status: StateFlow<HostStatus> = _status.asStateFlow()
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Outlives the service so the model is released even after the service is destroyed. */
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startJob: Job? = null
    @Volatile private var httpServer: NovampHttpServer? = null
    @Volatile private var failedThisInstance = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            if (startJob == null && httpServer == null) stopSelf()
            return START_NOT_STICKY
        }
        if (startJob?.isActive == true || httpServer != null) return START_NOT_STICKY

        val tier = intent.getStringExtra(EXTRA_TIER) ?: "swift"
        // Must be called promptly after startForegroundService().
        startForeground(NOTIFICATION_ID, buildNotification("Starting local AI host…"))
        _status.value = HostStatus.Starting
        startJob = serviceScope.launch { runHost(tier) }
        return START_NOT_STICKY
    }

    private suspend fun runHost(tier: String) {
        try {
            val model = MODELS[tier] ?: throw HostFailure("Unknown model \"$tier\". Choose Swift, Smart, or Genius.")
            val modelFile = File(File(filesDir, "models"), model.fileName)
            if (!modelFile.isFile || modelFile.length() < MIN_MODEL_BYTES) {
                throw HostFailure("${model.name} is not downloaded yet. Download it first.")
            }
            val ip = getLocalWifiIpv4(this@AiHostService)
            if (ip == "Connect to Wi-Fi") throw HostFailure("This phone is not on Wi-Fi. Connect to Wi-Fi and start the host again.")

            _status.value = HostStatus.Loading(model.name)
            updateNotification("Loading ${model.name} model…")
            val threads = maxOf(2, minOf(4, Runtime.getRuntime().availableProcessors() / 2))
            // Size the residency budget from this device's real RAM before pinning,
            // so a HEAVY model that cannot fit alone is rejected with a clear reason
            // instead of failing dirty inside the native loader.
            val memoryInfo = android.app.ActivityManager.MemoryInfo()
            (getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memoryInfo)
            ModelRuntime.configureForDevice(memoryInfo.totalMem / (1024 * 1024))
            ModelRuntime.load(modelFile.absolutePath, HOST_CONTEXT_TOKENS, threads, ModelOwner.WIFI_HOST, catalog = ModelCatalog.byId(tier))
                .getOrElse { throw HostFailure("${model.name} failed to load: ${it.message ?: "unknown error"}") }

            val pin = getOrCreateHostPin(this@AiHostService)
            val server = NovampHttpServer(pin, tier) { request ->
                val raw = ModelRuntime.generate(
                    formattedPrompt = buildHostPrompt(request.agent, request.history, request.userMessage),
                    maxTokens = HOST_MAX_TOKENS,
                    maxWaitMs = HOST_BUSY_WAIT_MS,
                    owner = ModelOwner.WIFI_HOST
                )
                cleanHostAnswer(raw)
            }
            try {
                server.start()
            } catch (error: IOException) {
                throw HostFailure("Port ${NovampHttpServer.PORT} could not be opened (${error.message ?: "bind failed"}). Stop other Novamp hosts or restart the phone.")
            }
            httpServer = server

            // Readiness is proven by an authenticated request through the real listener.
            NovampHttpClient.checkHost("http://127.0.0.1:${NovampHttpServer.PORT}", pin)

            val address = "$ip:${NovampHttpServer.PORT}"
            _status.value = HostStatus.Ready(address)
            updateNotification("Ready at $address — PIN $pin")
        } catch (error: HostFailure) {
            failHost(error.message ?: "The host could not start.")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failHost("The host could not start: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private suspend fun failHost(message: String) {
        shutdownHost()
        failedThisInstance = true
        _status.value = HostStatus.Failed(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun shutdownHost() {
        httpServer?.stop()
        httpServer = null
        ModelRuntime.releaseHostModel()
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
        startJob?.cancel()
        httpServer?.stop()
        httpServer = null
        if (!failedThisInstance) _status.value = HostStatus.Stopped
        cleanupScope.launch { ModelRuntime.releaseHostModel() }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
