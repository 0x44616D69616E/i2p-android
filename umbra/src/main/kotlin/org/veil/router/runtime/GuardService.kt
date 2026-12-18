package org.veil.router.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.OsConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.i2pandroid.core.Suite
import org.i2pandroid.core.router.I2pdProcess
import org.i2pandroid.core.sam.ListenerVerifier
import org.i2pandroid.core.sam.SamEndpoint
import org.i2pandroid.core.sam.SamSession
import org.i2pandroid.core.sam.TunnelOptions
import org.i2pandroid.core.suite.GuardContract
import org.i2pandroid.core.suite.GuardLevel
import org.i2pandroid.core.suite.Reachability
import org.i2pandroid.core.suite.RouterState
import org.veil.router.MainActivity
import org.veil.router.R
import org.veil.router.config.ConfigStore
import org.veil.router.config.Profile
import org.veil.router.config.Protection
import org.veil.router.config.RouterConfig
import java.io.FileInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/** Everything the UI and clients need to know about the guard and router, captured atomically. */
data class GuardSnapshot(
    val running: Boolean,
    val requested: Boolean,
    val state: RouterState,
    val stage: String,
    val protection: Protection,
    val vpn: Boolean,
    val alwaysOn: Boolean,
    val lockdown: Boolean,
    val protectionMet: Boolean,
    val level: GuardLevel,
    val protectedApps: List<String>,
    val endpoints: Map<String, Int>,
    val postQuantum: Boolean,
    val reachability: Reachability,
    val stats: Map<String, String>,
    val startedAt: Long,
    val failure: String?,
    val outproxy: Boolean,
    val persistentBrowsing: Boolean,
    val generation: String,
) {
    companion object {
        val OFF = GuardSnapshot(
            false, false, RouterState.OFF, "Off", Protection.STRICT, false, false, false, false, GuardLevel.NONE,
            emptyList(), emptyMap(), false, Reachability.OFFLINE, emptyMap(), -1, null, false, false, "",
        )
    }
}

/**
 * Umbra's VPN guard and router supervisor.
 *
 * The guard routes protected apps into a VPN interface whose packets are discarded,
 * so those apps can reach only the loopback router interfaces. The router runs only
 * while the protection required by the launch configuration is in effect.
 */
class GuardService : VpnService() {
    private lateinit var store: ConfigStore
    private lateinit var router: I2pdProcess
    private lateinit var config: RouterConfig
    private val main = Handler(Looper.getMainLooper())
    private val random = SecureRandom()

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var draining = false
    @Volatile private var stopping = false
    @Volatile private var requested = false
    @Volatile private var revision = 0L
    @Volatile private var ready = false
    @Volatile private var stage = "Off"
    @Volatile private var failure: String? = null
    @Volatile private var endpoints: Map<String, Int> = emptyMap()
    @Volatile private var protectedApps: List<String> = emptyList()
    @Volatile private var generation = ""
    @Volatile private var startedAt = -1L
    @Volatile private var stats: Map<String, String> = emptyMap()
    @Volatile private var statsAt = -1L
    @Volatile private var checking = false
    @Volatile private var attempted = false
    @Volatile private var verifiedAt = -1L
    @Volatile private var checkSerial = 0L
    private var autoAttempts = 0
    private var nextAutoCheck = 0L
    private var routerThread: Thread? = null

    override fun onCreate() {
        super.onCreate()
        store = ConfigStore(this)
        router = I2pdProcess(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (routerThread != null) {
            when (action) {
                ACTION_CONNECT -> reconnect()
                ACTION_DISCONNECT -> request(false)
            }
            publish()
            return START_STICKY
        }
        config = store.committed() ?: Profile.UNIFIED.config(store.custom(), Protection.STRICT, installedClients()).also { store.commit(it) }
        active = this
        startForeground()
        stopping = false
        failure = null
        requested = when (action) {
            ACTION_CONNECT -> true
            ACTION_DISCONNECT -> false
            else -> store.requested
        }
        store.requested = requested
        if (requested) startedAt = SystemClock.elapsedRealtime()
        stage = if (requested) "Setting up protection" else "Off"
        try {
            if (!config.routerOnly) establish()
            else if (isAlwaysOn || isLockdownEnabled) throw IOException("Turn off Always-on VPN for Umbra before using router-only mode")
            routerThread = Thread(::supervise, "umbra-router").also { it.start() }
            Thread(::ticker, "umbra-status").apply { isDaemon = true }.start()
        } catch (e: Exception) {
            failure = e.message ?: "Protection could not be set up"
            stage = failure!!
            publish()
            stopSelf()
        }
        publish()
        return START_STICKY
    }

    /** Applies a newly committed profile, re-establishing the guard when only the app list changed. */
    private fun reconnect() {
        val next = store.committed() ?: return
        if (next == config) {
            request(true)
            return
        }
        if (requested && ready) {
            stage = "Disconnect before changing the profile"
            return
        }
        if (next.routerOnly != config.routerOnly) {
            stage = "Turn Umbra off in Android VPN settings before switching to or from router-only mode"
            return
        }
        try {
            config = next
            if (!config.routerOnly) establish()
            request(true)
        } catch (e: Exception) {
            failure = e.message ?: "Protection could not be set up"
            stage = failure!!
        }
    }

    private fun installedClients(): Set<String> = Suite.clients.filter { pkg ->
        try {
            packageManager.getPackageInfo(pkg, 0)
            packageManager.checkSignatures(packageName, pkg) == PackageManager.SIGNATURE_MATCH
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }.toSet()

    private fun establish() {
        val selected = LinkedHashSet<String>()
        if (config.on("httpproxy.enabled")) selected += Suite.VEIL
        selected += config.apps
        val trusted = installedClients()
        val apps = selected.filter { it !in Suite.clients || it in trusted }
        if (apps.isEmpty()) throw IOException("No installed app is selected for protection")
        val builder = Builder()
            .setSession("Umbra")
            .addAddress("10.231.0.1", 32)
            .addAddress("fd42:231::1", 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .addDnsServer("10.231.0.2")
            .setBlocking(true)
            .setMetered(false)
        for (pkg in apps) {
            try {
                builder.addAllowedApplication(pkg)
            } catch (e: PackageManager.NameNotFoundException) {
                // Apps uninstalled since the profile was chosen are skipped.
            }
        }
        val fd = builder.establish() ?: throw IOException("Android did not allow the VPN. Grant VPN permission in Umbra.")
        val previous = tun
        tun = fd
        protectedApps = apps
        try {
            previous?.close()
        } catch (_: IOException) {
        }
        Thread({
            draining = true
            try {
                FileInputStream(fd.fileDescriptor).use { input ->
                    val buffer = ByteArray(32_767)
                    while (!stopping && input.read(buffer) >= 0) {
                        // Packets from protected apps are discarded: they may only use the loopback router.
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (tun === fd) {
                    draining = false
                    ready = false
                    if (!stopping) main.post { stopSelf() }
                }
            }
        }, "umbra-guard").start()
    }

    private fun vpnUp() = draining && tun != null

    private fun protectionMet(): Boolean = when (config.protection) {
        Protection.STRICT -> vpnUp() && isAlwaysOn && isLockdownEnabled
        Protection.STANDARD -> vpnUp() && isAlwaysOn
        Protection.ROUTER -> !vpnUp()
    }

    private fun level(): GuardLevel = when {
        !vpnUp() -> GuardLevel.NONE
        isAlwaysOn && isLockdownEnabled -> GuardLevel.STRICT
        isAlwaysOn -> GuardLevel.STANDARD
        else -> GuardLevel.NONE
    }

    @Synchronized
    private fun request(on: Boolean) {
        requested = on
        store.requested = on
        revision++
        failure = null
        ready = false
        stats = emptyMap()
        statsAt = -1
        resetChecks()
        startedAt = if (on) SystemClock.elapsedRealtime() else -1
        stage = if (on) "Starting the router" else "Off"
        router.stop()
    }

    private fun resetChecks() {
        checkSerial++
        checking = false
        attempted = false
        verifiedAt = -1
        autoAttempts = 0
        nextAutoCheck = 0
    }

    private fun supervise() {
        var handled = -1L
        while (!stopping) {
            val ticket = revision
            if (requested && ticket != handled) {
                if (protectionMet()) {
                    handled = ticket
                    runRouter(ticket)
                    if (requested && ticket == revision && !protectionMet()) handled = -1
                } else {
                    stage = when (config.protection) {
                        Protection.STRICT -> "Turn on Always-on VPN and Block connections without VPN for Umbra"
                        Protection.STANDARD -> "Turn on Always-on VPN for Umbra"
                        Protection.ROUTER -> "Turn off the VPN for router-only mode"
                    }
                    publish()
                }
            }
            try {
                Thread.sleep(300)
            } catch (e: InterruptedException) {
                break
            }
        }
    }

    private fun current(ticket: Long) = !stopping && requested && revision == ticket

    private fun runRouter(ticket: Long) {
        var plan: PortPlan? = null
        try {
            stage = "Preparing router data"
            publish()
            router.prepare()
            plan = PortPlan(config)
            val password = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
            AddressBook.apply(java.io.File(router.dataDir, "addressbook"), config["localMappings"])
            val assigned = plan.ports.toMap()
            val console = plan.console
            val listeners = plan.listeners
            generation = UUID.randomUUID().toString()
            synchronized(this) {
                if (!current(ticket)) return
                if (!protectionMet()) return
                stage = "Starting the router"
                router.launch(config.render(assigned, console, password), config.renderTunnels(assigned)) { plan.release() }
            }
            publish()
            stage = "Opening local interfaces"
            publish()
            val deadline = SystemClock.elapsedRealtime() + 60_000
            var open = false
            while (current(ticket) && protectionMet() && router.alive && SystemClock.elapsedRealtime() < deadline) {
                if (listeners.values.all(::accepts)) {
                    open = true
                    break
                }
                Thread.sleep(400)
            }
            if (!current(ticket)) return
            if (!open) throw IOException(if (router.alive) "The router did not open its interfaces in time" else "The router exited during startup")
            Thread.sleep(300)
            router.interfaceFailure()?.let { throw IOException("Another app claimed a router port ($it). Umbra stopped the router.") }
            synchronized(this) {
                if (!current(ticket)) return
                endpoints = assigned
                ready = true
                stage = "Connected · building tunnels"
            }
            publish()
            var nextStats = 0L
            while (current(ticket) && protectionMet() && router.alive) {
                if (router.interfaceFailure() != null) throw IOException("A router interface failed. Umbra stopped the router.")
                val now = SystemClock.elapsedRealtime()
                if (now >= nextStats) {
                    nextStats = now + 5_000
                    val fresh = ConsoleStats.fetch(console, password)
                    if (fresh.isNotEmpty() && current(ticket)) {
                        stats = fresh
                        statsAt = now
                    }
                }
                autoCheck()
                if (verifiedAt >= 0) stage = "Connected"
                publish()
                Thread.sleep(1_000)
            }
            if (current(ticket) && !router.alive) throw IOException("The router stopped unexpectedly")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            if (current(ticket)) failure = e.message ?: "Router error"
        } finally {
            plan?.release()
            router.stop()
            synchronized(this) {
                ready = false
                endpoints = emptyMap()
                stats = emptyMap()
                statsAt = -1
                resetChecks()
                if (current(ticket)) {
                    stage = failure?.let { "Stopped: $it" } ?: if (!protectionMet()) "Waiting for Android protection" else "Router stopped"
                } else if (!requested) {
                    stage = "Off"
                }
            }
            publish()
        }
    }

    private fun accepts(port: Int): Boolean = try {
        Socket(java.net.Proxy.NO_PROXY).use { it.connect(InetSocketAddress(LOOPBACK, port), 400) }
        true
    } catch (e: IOException) {
        false
    }

    @Synchronized
    private fun autoCheck() {
        val now = SystemClock.elapsedRealtime()
        if (!store.autoCheck || checking || now < nextAutoCheck || autoAttempts >= 4) return
        if (verifiedAt >= 0 && now - verifiedAt < ReachabilityProbe.FRESH_MILLIS - 60_000) return
        if (verifiedAt >= 0) autoAttempts = 0
        if (beginCheck()) {
            autoAttempts++
            nextAutoCheck = now + 45_000
        }
    }

    @Synchronized
    fun beginCheck(): Boolean {
        if (!ready || checking) return false
        val ticket = revision
        val serial = ++checkSerial
        val sam = endpoints[GuardContract.ENDPOINT_SAM]
        val http = endpoints["httpproxy"]
        checking = true
        attempted = true
        publish()
        Thread({
            val ok = try {
                when {
                    sam != null -> SamSession(SamEndpoint(sam, ListenerVerifier.TRUSTED_LOCAL), TunnelOptions(inboundQuantity = 2, outboundQuantity = 2), "umbracheck").use { session ->
                        session.start(null)
                        session.connect(ReachabilityProbe.PROJECT_B32, 120_000).use { ReachabilityProbe.overStream(it.socket) }
                    }
                    http != null -> ReachabilityProbe.overProxy(http)
                    else -> false
                }
            } catch (e: Exception) {
                false
            }
            synchronized(this) {
                if (revision != ticket || checkSerial != serial || stopping) return@Thread
                checking = false
                if (ok && ready) {
                    verifiedAt = SystemClock.elapsedRealtime()
                    stage = "Connected"
                }
                nextAutoCheck = SystemClock.elapsedRealtime() + 45_000
            }
            publish()
        }, "umbra-check").start()
        return true
    }

    private fun reachability(): Reachability {
        if (!ready) return Reachability.OFFLINE
        val now = SystemClock.elapsedRealtime()
        return when {
            verifiedAt >= 0 && now - verifiedAt < ReachabilityProbe.FRESH_MILLIS -> Reachability.VERIFIED
            checking -> Reachability.CHECKING
            attempted && verifiedAt < 0 -> Reachability.UNCONFIRMED
            else -> Reachability.UNVERIFIED
        }
    }

    /**
     * Confirms that [localPort] → [port] is a connection made by [callerUid] to an interface
     * of the running router. i2pd holds every interface port for as long as it runs and
     * reports a failure if it could not bind one, so a live router with no interface failure
     * means no other app can be listening on that port.
     */
    fun verify(port: Int, localPort: Int, callerUid: Int): Boolean {
        if (!ready || !router.alive || port !in endpoints.values || port == 0) return false
        if (router.interfaceFailure() != null) return false
        val owner = try {
            getSystemService(ConnectivityManager::class.java).getConnectionOwnerUid(
                OsConstants.IPPROTO_TCP, InetSocketAddress(LOOPBACK, localPort), InetSocketAddress(LOOPBACK, port),
            )
        } catch (e: SecurityException) {
            Process.INVALID_UID
        }
        return owner == callerUid
    }

    fun routerLog(): String = router.log()

    fun snapshot(): GuardSnapshot {
        val vpn = vpnUp()
        val now = SystemClock.elapsedRealtime()
        return GuardSnapshot(
            running = true,
            requested = requested,
            state = when {
                ready -> RouterState.READY
                failure != null -> RouterState.FAILED
                requested -> RouterState.STARTING
                else -> RouterState.OFF
            },
            stage = stage,
            protection = config.protection,
            vpn = vpn,
            alwaysOn = isAlwaysOn,
            lockdown = isLockdownEnabled,
            protectionMet = protectionMet(),
            level = level(),
            protectedApps = protectedApps,
            endpoints = if (ready) endpoints else emptyMap(),
            postQuantum = config.postQuantum,
            reachability = reachability(),
            stats = if (ready && statsAt >= 0 && now - statsAt < 15_000) stats else emptyMap(),
            startedAt = startedAt,
            failure = failure,
            outproxy = config.exit,
            persistentBrowsing = config.on("httpproxy.persistent"),
            generation = if (ready) generation else "",
        )
    }

    private fun publish() {
        if (active === this) state.value = snapshot()
    }

    private fun ticker() {
        while (!stopping) {
            publish()
            updateNotification()
            try {
                Thread.sleep(1_000)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    private var lastNotice = ""

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_umbra)
            .setContentTitle("Umbra")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .build()
    }

    private fun startForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Router status", NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTIFICATION, notification("Starting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    private fun updateNotification() {
        val text = when {
            ready && verifiedAt >= 0 -> "Connected to I2P"
            ready -> "Connected · building tunnels"
            failure != null -> "Router stopped"
            requested -> "Starting"
            else -> "Router off · guard active"
        }
        if (text == lastNotice) return
        lastNotice = text
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(text))
    }

    override fun onRevoke() {
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        ready = false
        draining = false
        routerThread?.interrupt()
        try {
            tun?.close()
        } catch (_: IOException) {
        }
        tun = null
        router.stop()
        if (active === this) {
            active = null
            state.value = GuardSnapshot.OFF.copy(failure = failure, stage = failure ?: "Off")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val ACTION_CONNECT = "org.veil.router.action.CONNECT"
        const val ACTION_DISCONNECT = "org.veil.router.action.DISCONNECT"
        private const val CHANNEL = "router"
        private const val NOTIFICATION = 1
        private val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

        @Volatile var active: GuardService? = null
            private set

        private val state = MutableStateFlow(GuardSnapshot.OFF)
        val snapshots: StateFlow<GuardSnapshot> = state.asStateFlow()

        fun connect(context: Context) {
            context.startForegroundService(Intent(context, GuardService::class.java).setAction(ACTION_CONNECT))
        }

        /**
         * Stops the router. Returns true when Android's Always-on VPN settings must be
         * changed by the user before the VPN itself can be turned off.
         */
        fun disconnect(context: Context): Boolean {
            val service = active
            if (service == null) {
                ConfigStore(context).requested = false
                return false
            }
            service.request(false)
            service.publish()
            val manual = service.isAlwaysOn || service.isLockdownEnabled
            if (!manual) service.main.post { if (active === service && !service.requested) service.stopSelf() }
            return manual
        }

        fun check(): Boolean = active?.beginCheck() ?: false

        /** Restarts the router with fresh transient destinations. */
        fun rotate(): Boolean {
            val service = active ?: return false
            if (!service.ready || service.config.on("httpproxy.persistent")) return false
            service.request(true)
            service.stage = "Starting with a new identity"
            service.publish()
            return true
        }

        fun statusBundle(): Bundle {
            val s = active?.snapshot() ?: state.value
            return Bundle().apply {
                putInt(GuardContract.PROTOCOL, Suite.PROTOCOL)
                putString(GuardContract.STATE, s.state.name)
                putString(GuardContract.STAGE, s.stage)
                putString(GuardContract.GUARD, s.level.name)
                putStringArrayList(GuardContract.PROTECTED_APPS, ArrayList(s.protectedApps))
                putBundle(GuardContract.ENDPOINTS, Bundle().apply {
                    s.endpoints["sam"]?.let { putInt(GuardContract.ENDPOINT_SAM, it) }
                    s.endpoints["httpproxy"]?.let { putInt(GuardContract.ENDPOINT_HTTP, it) }
                    s.endpoints["exit"]?.let { putInt(GuardContract.ENDPOINT_EXIT, it) }
                })
                putString(GuardContract.GENERATION, s.generation)
                putBoolean(GuardContract.POST_QUANTUM, s.postQuantum)
                putBoolean(GuardContract.VERIFICATION, s.vpn)
                putString(GuardContract.REACHABILITY, s.reachability.name)
                putBundle(GuardContract.STATS, Bundle().apply { s.stats.forEach { (k, v) -> putString(k, v) } })
                putBoolean(GuardContract.OUTPROXY, s.outproxy)
                putBoolean(GuardContract.PERSISTENT_BROWSING, s.persistentBrowsing)
                putLong(GuardContract.ELAPSED, if (s.startedAt >= 0) SystemClock.elapsedRealtime() - s.startedAt else 0)
            }
        }
    }
}
