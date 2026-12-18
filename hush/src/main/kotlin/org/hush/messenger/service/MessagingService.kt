package org.hush.messenger.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.hush.messenger.MainActivity
import org.hush.messenger.R
import org.hush.messenger.net.Messenger
import org.hush.messenger.store.Provider
import org.hush.messenger.store.Settings
import org.hush.messenger.store.Vault
import org.i2pandroid.core.Suite
import org.i2pandroid.core.router.EmbeddedRouter
import org.i2pandroid.core.router.EmbeddedState
import org.i2pandroid.core.sam.ListenerVerifier
import org.i2pandroid.core.sam.SamEndpoint
import org.i2pandroid.core.suite.GuardContract
import org.i2pandroid.core.suite.GuardLevel
import org.i2pandroid.core.suite.RouteUnavailable
import org.i2pandroid.core.suite.UmbraClient

enum class Phase { OFFLINE, STARTING, ONLINE, FAILED }

data class NetState(
    val phase: Phase = Phase.OFFLINE,
    val detail: String = "Offline",
    val provider: Provider = Provider.UMBRA,
    val postQuantumRouting: Boolean = false,
    val online: Set<String> = emptySet(),
    val since: Long = 0,
)

/**
 * Foreground service that owns the messaging session, so conversations keep
 * receiving while Hush is in the background. Started and stopped only by the user.
 */
class MessagingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var settings: Settings
    private lateinit var vault: Vault
    private var messenger: Messenger? = null
    private var router: EmbeddedRouter? = null
    private var routerThread: Thread? = null
    private var stopping = false
    private var attempts = 0
    private var generation = ""
    private var port = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        active = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish("Disconnected")
            return START_NOT_STICKY
        }
        if (messenger != null || routerThread != null) return START_NOT_STICKY
        Notifications.channels(this)
        startForeground(Notifications.CONNECTION, notification("Connecting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        stopping = false
        attempts = 0
        try {
            vault = Vault.open(this)
        } catch (e: Exception) {
            finish("Encrypted storage is unavailable")
            return START_NOT_STICKY
        }
        begin()
        return START_NOT_STICKY
    }

    private fun begin() {
        val provider = settings.provider
        publish(NetState(Phase.STARTING, "Connecting to the router", provider, since = SystemClock.elapsedRealtime()))
        when (provider) {
            Provider.UMBRA -> {
                val client = UmbraClient(this)
                try {
                    val status = client.status()
                    if (status.protocol == 0) throw RouteUnavailable(client.problem() ?: org.i2pandroid.core.suite.RouteProblem.STOPPED)
                    port = status.endpointFor(Suite.HUSH, GuardContract.ENDPOINT_SAM, GuardLevel.STANDARD)
                    generation = status.generation
                    launch(SamEndpoint(port, client.verifier))
                    main.postDelayed(watchUmbra, 2_000)
                } catch (e: RouteUnavailable) {
                    finish(e.problem.title + ". " + e.problem.detail)
                }
            }
            Provider.EMBEDDED -> {
                val embedded = EmbeddedRouter(this)
                router = embedded
                routerThread = Thread({ embedded.run() }, "hush-router").also { it.start() }
                main.post(watchEmbedded)
            }
            Provider.EXTERNAL -> launch(SamEndpoint(settings.externalPort, ListenerVerifier.TRUSTED_LOCAL))
        }
    }

    private val watchEmbedded = object : Runnable {
        override fun run() {
            if (stopping) return
            when (val s = router?.state?.value) {
                is EmbeddedState.Starting -> publish(state.value.copy(detail = s.stage))
                is EmbeddedState.Ready -> if (messenger == null) launch(SamEndpoint(s.samPort, ListenerVerifier.TRUSTED_LOCAL))
                is EmbeddedState.Failed -> {
                    finish(s.reason)
                    return
                }
                else -> Unit
            }
            main.postDelayed(this, 500)
        }
    }

    private val watchUmbra = object : Runnable {
        override fun run() {
            if (stopping) return
            val status = UmbraClient(this@MessagingService).status()
            val ok = try {
                status.endpointFor(Suite.HUSH, GuardContract.ENDPOINT_SAM, GuardLevel.STANDARD) == port && status.generation == generation
            } catch (e: RouteUnavailable) {
                false
            }
            if (!ok) {
                finish("Umbra's router or protection changed. Connect again when it is ready.")
                return
            }
            main.postDelayed(this, 2_000)
        }
    }

    private fun launch(endpoint: SamEndpoint) {
        val m = Messenger(vault, settings, object : Messenger.Listener {
            override fun stage(text: String) {
                main.post { publish(state.value.copy(detail = text)) }
            }

            override fun ready(postQuantum: Boolean) {
                main.post {
                    attempts = 0
                    publish(state.value.copy(phase = Phase.ONLINE, detail = "Online", postQuantumRouting = postQuantum))
                }
            }

            override fun failed(reason: String) {
                main.post { onSessionLost(reason) }
            }

            override fun presence(online: Set<String>) {
                main.post { publish(state.value.copy(online = online)) }
            }

            override fun received(pin: String, chatId: String) {
                main.post { if (focusedChat != chatId) Notifications.message(this@MessagingService, settings, chatId) }
            }
        })
        messenger = m
        m.start(endpoint)
    }

    private fun onSessionLost(reason: String) {
        if (stopping) return
        messenger?.close()
        messenger = null
        if (!settings.reconnect || attempts >= 3) {
            finish("$reason. Connect again to retry.")
            return
        }
        attempts++
        val delay = 4_000L shl attempts
        publish(state.value.copy(phase = Phase.STARTING, detail = "Reconnecting in ${delay / 1000} seconds", online = emptySet()))
        main.postDelayed({
            if (stopping) return@postDelayed
            if (settings.provider == Provider.EMBEDDED) {
                val s = router?.state?.value
                if (s is EmbeddedState.Ready) launch(SamEndpoint(s.samPort, ListenerVerifier.TRUSTED_LOCAL)) else finish("The built-in router stopped")
            } else {
                main.removeCallbacks(watchUmbra)
                begin()
            }
        }, delay)
    }

    private fun finish(reason: String) {
        stopping = true
        main.removeCallbacksAndMessages(null)
        messenger?.close()
        messenger = null
        router?.stop()
        routerThread?.interrupt()
        router = null
        routerThread = null
        publish(NetState(if (reason == "Disconnected") Phase.OFFLINE else Phase.FAILED, reason, settings.provider))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, MessagingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, Notifications.CHANNEL_CONNECTION)
            .setSmallIcon(R.drawable.ic_stat_hush)
            .setContentTitle("Hush")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .addAction(Notification.Action.Builder(null, "Disconnect", stop).build())
            .build()
    }

    private var lastText = ""

    private fun publish(next: NetState) {
        state.value = next
        val text = when (next.phase) {
            Phase.ONLINE -> "Online · ready for messages"
            Phase.STARTING -> "Connecting"
            else -> next.detail
        }
        if (text != lastText && !stopping) {
            lastText = text
            getSystemService(NotificationManager::class.java).notify(Notifications.CONNECTION, notification(text))
        }
    }

    override fun onDestroy() {
        if (!stopping) finish("Disconnected")
        if (active === this) active = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "org.hush.messenger.STOP"
        private val state = MutableStateFlow(NetState())
        val states: StateFlow<NetState> = state.asStateFlow()

        @Volatile private var active: MessagingService? = null

        /** The conversation currently on screen; it is marked read instead of notified. */
        @Volatile var focusedChat: String? = null

        fun start(context: Context) {
            context.startForegroundService(Intent(context, MessagingService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, MessagingService::class.java).setAction(ACTION_STOP))
        }

        fun kick() {
            active?.messenger?.kick()
        }

        fun want(pin: String, on: Boolean) {
            active?.messenger?.want(pin, on)
        }

        val running: Boolean get() = active != null && state.value.phase != Phase.OFFLINE && state.value.phase != Phase.FAILED
    }
}

object Notifications {
    const val CHANNEL_CONNECTION = "connection"
    const val CHANNEL_MESSAGES = "messages"
    const val CONNECTION = 1
    private const val MESSAGE = 2

    fun channels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_CONNECTION, "Connection", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_MESSAGES, "Messages", NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
    }

    /** A content-free alert: it never shows the sender, the conversation or the text. */
    fun message(context: Context, settings: Settings, chatId: String) {
        if (!settings.notifications) return
        channels(context)
        val open = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHAT, chatId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_hush)
            .setContentTitle("Hush")
            .setContentText("New message")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(Notification.Builder(context, CHANNEL_MESSAGES).setSmallIcon(R.drawable.ic_stat_hush).setContentTitle("Hush").setContentText("New message").build())
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(MESSAGE, notification)
        } catch (_: SecurityException) {
        }
    }
}
