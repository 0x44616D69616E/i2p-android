package org.i2pandroid.core.suite

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import org.i2pandroid.core.Suite
import org.i2pandroid.core.sam.ListenerVerifier
import java.io.IOException

/** Why a client cannot use Umbra's shared router right now. */
enum class RouteProblem(val title: String, val detail: String) {
    NOT_INSTALLED("Umbra is not installed", "Install Umbra from the official release to use shared routing."),
    UNTRUSTED("Umbra signature differs", "Umbra is signed with a different certificate. Install the matching suite build."),
    INCOMPATIBLE("Umbra needs an update", "Install the same release of Umbra and this app."),
    STOPPED("Umbra is off", "Open Umbra and connect."),
    STARTING("Umbra is starting", "The router is starting. This usually takes under a minute."),
    FAILED("Umbra reported an error", "Open Umbra to review the router status."),
    PROTECTION("Protection is not active", "Umbra's VPN guard does not meet this app's protection requirement."),
    NOT_PROTECTED("This app is not protected", "Choose a profile in Umbra that includes this app."),
    INTERFACE("Interface disabled", "The router interface this app needs is turned off in Umbra."),
}

class RouteUnavailable(val problem: RouteProblem) : IOException(problem.title)

data class UmbraStatus(
    val protocol: Int,
    val state: RouterState,
    val stage: String,
    val guard: GuardLevel,
    val protectedApps: Set<String>,
    val endpoints: Map<String, Int>,
    val generation: String,
    val postQuantum: Boolean,
    val verification: Boolean,
    val reachability: Reachability,
    val stats: Map<String, String>,
    val outproxy: Boolean,
    val persistentBrowsing: Boolean,
    val elapsedMillis: Long,
) {
    val ready: Boolean get() = state == RouterState.READY

    /** Returns the endpoint for [pkg] or the reason it cannot be used. */
    fun endpointFor(pkg: String, endpoint: String, minimumGuard: GuardLevel): Int {
        if (protocol != Suite.PROTOCOL) throw RouteUnavailable(RouteProblem.INCOMPATIBLE)
        when (state) {
            RouterState.OFF -> throw RouteUnavailable(RouteProblem.STOPPED)
            RouterState.STARTING -> throw RouteUnavailable(RouteProblem.STARTING)
            RouterState.FAILED -> throw RouteUnavailable(RouteProblem.FAILED)
            RouterState.READY -> Unit
        }
        if (!guard.atLeast(minimumGuard)) throw RouteUnavailable(RouteProblem.PROTECTION)
        if (pkg !in protectedApps) throw RouteUnavailable(RouteProblem.NOT_PROTECTED)
        val port = endpoints[endpoint] ?: 0
        if (port !in 1..65535) throw RouteUnavailable(RouteProblem.INTERFACE)
        return port
    }

    companion object {
        val UNAVAILABLE = UmbraStatus(
            0, RouterState.OFF, "", GuardLevel.NONE, emptySet(), emptyMap(), "", false, false,
            Reachability.OFFLINE, emptyMap(), false, false, 0,
        )

        fun from(b: Bundle): UmbraStatus {
            val endpoints = b.getBundle(GuardContract.ENDPOINTS)
            val stats = b.getBundle(GuardContract.STATS)
            return UmbraStatus(
                protocol = b.getInt(GuardContract.PROTOCOL),
                state = enumOr(b.getString(GuardContract.STATE), RouterState.OFF),
                stage = b.getString(GuardContract.STAGE).orEmpty(),
                guard = enumOr(b.getString(GuardContract.GUARD), GuardLevel.NONE),
                protectedApps = b.getStringArrayList(GuardContract.PROTECTED_APPS)?.toSet().orEmpty(),
                endpoints = endpoints?.keySet()?.associateWith { endpoints.getInt(it) }.orEmpty(),
                generation = b.getString(GuardContract.GENERATION).orEmpty(),
                postQuantum = b.getBoolean(GuardContract.POST_QUANTUM),
                verification = b.getBoolean(GuardContract.VERIFICATION),
                reachability = enumOr(b.getString(GuardContract.REACHABILITY), Reachability.OFFLINE),
                stats = stats?.keySet()?.associateWith { stats.getString(it).orEmpty() }.orEmpty(),
                outproxy = b.getBoolean(GuardContract.OUTPROXY),
                persistentBrowsing = b.getBoolean(GuardContract.PERSISTENT_BROWSING),
                elapsedMillis = b.getLong(GuardContract.ELAPSED),
            )
        }

        private inline fun <reified T : Enum<T>> enumOr(value: String?, fallback: T): T =
            enumValues<T>().firstOrNull { it.name == value } ?: fallback
    }
}

/**
 * Client side of Umbra's signature-protected IPC.
 *
 * Every call first confirms that Umbra is signed with the same certificate as
 * this app and that the provider authority belongs to Umbra's package.
 */
class UmbraClient(context: Context) {
    private val context = context.applicationContext
    private val uri = Uri.parse("content://${Suite.AUTHORITY}")

    val installed: Boolean
        get() = context.packageManager.getLaunchIntentForPackage(Suite.UMBRA) != null

    val trusted: Boolean
        get() = installed && context.packageManager.checkSignatures(context.packageName, Suite.UMBRA) ==
            PackageManager.SIGNATURE_MATCH

    private fun requireTrusted() {
        if (!installed) throw RouteUnavailable(RouteProblem.NOT_INSTALLED)
        if (!trusted) throw RouteUnavailable(RouteProblem.UNTRUSTED)
        val owner = context.packageManager.resolveContentProvider(Suite.AUTHORITY, 0)
        if (owner == null || owner.packageName != Suite.UMBRA) throw RouteUnavailable(RouteProblem.UNTRUSTED)
    }

    @Throws(IOException::class)
    fun call(method: String, extras: Bundle? = null): Bundle {
        requireTrusted()
        return try {
            context.contentResolver.call(uri, method, null, extras) ?: throw RouteUnavailable(RouteProblem.INCOMPATIBLE)
        } catch (e: SecurityException) {
            throw RouteUnavailable(RouteProblem.UNTRUSTED)
        } catch (e: IllegalArgumentException) {
            throw RouteUnavailable(RouteProblem.INCOMPATIBLE)
        }
    }

    /** Current status; never throws. Use [problem] to explain an unavailable router. */
    fun status(): UmbraStatus = try {
        UmbraStatus.from(call(GuardContract.METHOD_STATUS))
    } catch (e: IOException) {
        UmbraStatus.UNAVAILABLE
    }

    /** The reason Umbra cannot be queried at all, or null when the status call succeeds. */
    fun problem(): RouteProblem? = try {
        call(GuardContract.METHOD_STATUS)
        null
    } catch (e: RouteUnavailable) {
        e.problem
    } catch (e: IOException) {
        RouteProblem.INCOMPATIBLE
    }

    /**
     * Confirms through Umbra that the socket connects this app's process to the
     * router Umbra launched, and not to a listener owned by another app.
     */
    val verifier: ListenerVerifier = ListenerVerifier { socket ->
        val extras = Bundle().apply {
            putInt(GuardContract.ARG_PORT, socket.port)
            putInt(GuardContract.ARG_LOCAL_PORT, socket.localPort)
        }
        if (!call(GuardContract.METHOD_VERIFY, extras).getBoolean(GuardContract.RESULT_VERIFIED)) {
            throw IOException("Router listener could not be verified")
        }
    }

    /** Opens Umbra's connect flow. Returns false when Umbra cannot be opened. */
    fun requestStart(): Boolean = try {
        requireTrusted()
        context.startActivity(
            Intent(GuardContract.ACTION_START).setPackage(Suite.UMBRA)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        true
    } catch (e: Exception) {
        false
    }

    fun open(): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(Suite.UMBRA) ?: return false
        return try {
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: Exception) {
            false
        }
    }
}
