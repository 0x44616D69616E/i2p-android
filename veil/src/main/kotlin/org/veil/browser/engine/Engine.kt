package org.veil.browser.engine

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Process
import org.i2pandroid.core.Suite
import org.i2pandroid.core.sam.SamSession
import org.i2pandroid.core.suite.GuardContract
import org.i2pandroid.core.suite.GuardLevel
import org.i2pandroid.core.suite.RouteUnavailable
import org.i2pandroid.core.suite.UmbraClient
import org.i2pandroid.core.suite.UmbraStatus
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.file.Files
import java.util.UUID

class VeilApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Engine.init(this)
    }
}

/**
 * Owns the single GeckoView runtime of the process. The runtime is bound to one
 * Umbra proxy endpoint and router generation; when either changes, the engine must
 * be restarted so that no request can reach a different listener.
 */
object Engine {
    private lateinit var app: Application

    var runtime: GeckoRuntime? = null
        private set

    /** Becomes true if the engine shuts down unexpectedly. */
    val stopped = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Router generation and proxy port the runtime was created for. */
    var boundGeneration: String = ""
        private set
    var boundPort: Int = 0
        private set
    var boundOutproxy: Boolean = false
        private set

    fun init(application: Application) {
        app = application
    }

    /** Port the browser should use under [status], or the reason it cannot browse. */
    fun endpoint(status: UmbraStatus, privacy: Privacy): Int {
        val http = status.endpointFor(Suite.VEIL, GuardContract.ENDPOINT_HTTP, GuardLevel.STRICT)
        if (privacy.outproxy && status.outproxy) return status.endpoints[GuardContract.ENDPOINT_EXIT] ?: http
        return http
    }

    /**
     * Confirms through Umbra that [port] is the running router's listener before the
     * engine is pointed at it.
     */
    fun verifyListener(client: UmbraClient, port: Int) {
        Socket(Proxy.NO_PROXY).use { socket ->
            socket.connect(InetSocketAddress(SamSession.LOOPBACK, port), 2_000)
            client.verifier.verify(socket)
        }
    }

    /**
     * Resolves and verifies the proxy endpoint for [status]. Performs network I/O and
     * must run off the main thread.
     */
    @Throws(IOException::class)
    fun prepare(status: UmbraStatus, privacy: Privacy, client: UmbraClient): Int {
        val port = try {
            endpoint(status, privacy)
        } catch (e: RouteUnavailable) {
            throw IOException(e.problem.title)
        }
        verifyListener(client, port)
        return port
    }

    /** Creates the runtime for a verified [port]. Must be called on the main thread. */
    @Throws(IOException::class)
    fun start(status: UmbraStatus, privacy: Privacy, port: Int): GeckoRuntime {
        runtime?.let { return it }
        val profiles = File(app.filesDir, "profiles")
        val persistentRoot = File(app.filesDir, "persistent-profile")
        delete(profiles)
        val prefs = app.getSharedPreferences("engine", Context.MODE_PRIVATE)
        if (!privacy.persistent || prefs.getBoolean("clearProfile", false)) {
            delete(persistentRoot)
            prefs.edit().remove("clearProfile").commit()
        }
        val profile = if (privacy.persistent) persistentRoot else File(profiles, UUID.randomUUID().toString())
        if (!profile.isDirectory && !profile.mkdirs()) throw IOException("Cannot create the browser profile")
        val config = File(app.filesDir, "engine.yaml")
        config.writeText(privacy.engineConfig(port, profile.absolutePath))
        val settings = GeckoRuntimeSettings.Builder()
            .configFilePath(config.absolutePath)
            .javaScriptEnabled(privacy.javascript)
            .remoteDebuggingEnabled(false)
            .consoleOutput(false)
            .build()
        val created = GeckoRuntime.create(app, settings)
        created.delegate = GeckoRuntime.Delegate { stopped.value = true }
        runtime = created
        boundPort = port
        boundGeneration = status.generation
        boundOutproxy = privacy.outproxy && status.outproxy
        return created
    }

    /** Whether [status] still matches the endpoint the running engine is bound to. */
    fun stillValid(status: UmbraStatus, privacy: Privacy): Boolean {
        if (runtime == null) return true
        return try {
            status.ready && status.generation == boundGeneration && endpoint(status, privacy) == boundPort
        } catch (e: RouteUnavailable) {
            false
        }
    }

    /** Requests that the profile be erased on the next engine start. */
    fun clearProfileOnRestart() {
        app.getSharedPreferences("engine", Context.MODE_PRIVATE).edit().putBoolean("clearProfile", true).commit()
    }

    /** Ends the process and relaunches Veil with a fresh engine. */
    fun restart() {
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)
        if (launch != null) app.startActivity(Intent.makeRestartActivityTask(launch.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Process.killProcess(Process.myPid())
    }

    private fun delete(file: File) {
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) return
        if (Files.isSymbolicLink(file.toPath())) {
            Files.delete(file.toPath())
            return
        }
        file.listFiles()?.forEach(::delete)
        if (!file.delete() && file.exists()) throw IOException("Cannot remove previous browser data")
    }
}
