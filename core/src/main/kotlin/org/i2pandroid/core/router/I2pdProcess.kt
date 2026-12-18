package org.i2pandroid.core.router

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Runs the packaged i2pd executable as a child process of the application.
 *
 * The binary and reseed certificates are provided by the `router-binary` module.
 * Logs are kept in a bounded in-memory buffer and never written to shared storage.
 */
class I2pdProcess(context: Context, directory: String = "i2pd") {
    private val app = context.applicationContext
    val dataDir = File(app.filesDir, directory)
    private val certificates = File(dataDir, "certificates")
    private val tunnelsDir = File(dataDir, "tunnels.d")
    private val logBuffer = StringBuilder()

    @Volatile private var process: Process? = null

    val alive: Boolean get() = process?.isAlive == true

    val executable: File get() = File(app.applicationInfo.nativeLibraryDir, "librouter_i2pd.so")

    /** Recent router output, at most [LOG_LIMIT] characters. */
    fun log(): String = synchronized(logBuffer) { logBuffer.toString() }

    fun clearLog() = synchronized(logBuffer) { logBuffer.setLength(0) }

    /**
     * Returns the first interface failure reported by i2pd, such as a listener that could
     * not bind because another app already holds its port, or null when none was reported.
     */
    fun interfaceFailure(): String? = log().lineSequence().firstOrNull { line ->
        INTERFACE_FAILURES.any { line.contains(it) }
    }?.substringAfter("Clients: ")?.trim()

    @Throws(IOException::class)
    fun prepare() {
        if (!executable.isFile) throw IOException("The router binary is missing for this device architecture")
        mkdirs(dataDir)
        mkdirs(tunnelsDir)
        val marker = File(certificates, ".version")
        val version = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime.toString()
        if (!marker.isFile || marker.readText() != version) {
            copyAssets("certificates", certificates)
            marker.writeText(version)
        }
    }

    /**
     * Starts i2pd with [config] and optional client [tunnels] definitions. [beforeStart]
     * runs immediately before the process is created; callers use it to release port
     * reservations so no other app can claim a port in between.
     */
    @Throws(IOException::class)
    fun launch(config: String, tunnels: String = "", beforeStart: () -> Unit = {}): Process {
        synchronized(this) {
            if (alive) throw IOException("Router already running")
            val conf = File(dataDir, "router.conf")
            val tunConf = File(dataDir, "tunnels.conf")
            write(conf, config)
            write(tunConf, tunnels)
            clearLog()
            val builder = ProcessBuilder(
                executable.absolutePath,
                "--datadir=${dataDir.absolutePath}",
                "--conf=${conf.absolutePath}",
                "--tunconf=${tunConf.absolutePath}",
                "--tunnelsdir=${tunnelsDir.absolutePath}",
                "--certsdir=${certificates.absolutePath}",
            ).directory(dataDir).redirectErrorStream(true)
            beforeStart()
            val started = builder.start()
            process = started
            Thread({ pump(started.inputStream) }, "i2pd-log").apply { isDaemon = true }.start()
            return started
        }
    }

    fun stop() {
        val p = synchronized(this) { process.also { process = null } } ?: return
        if (!p.isAlive) return
        p.destroy()
        try {
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                p.waitFor(1, TimeUnit.SECONDS)
            }
        } catch (e: InterruptedException) {
            p.destroyForcibly()
            Thread.currentThread().interrupt()
        }
    }

    private fun pump(input: InputStream) {
        try {
            input.use { stream ->
                val buffer = ByteArray(2048)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    val text = String(buffer, 0, n, StandardCharsets.UTF_8)
                    synchronized(logBuffer) {
                        logBuffer.append(text)
                        if (logBuffer.length > LOG_LIMIT) logBuffer.delete(0, logBuffer.length - LOG_LIMIT)
                    }
                }
            }
        } catch (_: IOException) {
        }
    }

    private fun copyAssets(path: String, target: File) {
        val children = app.assets.list(path)
        if (!children.isNullOrEmpty()) {
            mkdirs(target)
            for (child in children) copyAssets("$path/$child", File(target, child))
            return
        }
        app.assets.open(path).use { input -> FileOutputStream(target).use { input.copyTo(it) } }
    }

    companion object {
        const val LOG_LIMIT = 16_384

        private val INTERFACE_FAILURES = listOf(
            "Exception in SAM bridge", "Exception in HTTP Proxy", "Exception in SOCKS Proxy", "Exception in I2CP",
            "Exception in I2PControl", "Can't bind", "HTTPServer: Exception",
        )

        private fun mkdirs(dir: File) {
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.name}")
        }

        private fun write(file: File, text: String) {
            FileOutputStream(file).use { it.write(text.toByteArray(StandardCharsets.UTF_8)) }
        }

        /** Reserves an unused loopback TCP port. Close it immediately before the router starts. */
        fun reservePort(): ServerSocket = ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))

        /** Reserves an unused loopback UDP port. */
        fun reserveUdpPort(): java.net.DatagramSocket =
            java.net.DatagramSocket(java.net.InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0))
    }
}
