package org.i2pandroid.core

/**
 * Identifiers shared by every application in the suite.
 *
 * Package names and the guard permission are stable across releases so that
 * updates install over existing applications signed with the suite key.
 */
object Suite {
    const val UMBRA = "org.veil.router"
    const val HUSH = "org.hush.messenger"
    const val VEIL = "org.veil.browser"
    const val SHADOWBOARD = "org.shadowboard.app"

    /** Signature-level permission declared by Umbra and held by every client. */
    const val PERMISSION = "org.veil.permission.GUARD"

    /** Authority of Umbra's status and verification provider. */
    const val AUTHORITY = "org.veil.router.guard"

    /** Version of the status and verification contract between Umbra and its clients. */
    const val PROTOCOL = 3

    const val REPOSITORY_URL = "https://github.com/0x44616D69616E/i2p-android"
    const val RELEASES_URL = "$REPOSITORY_URL/releases"

    val clients: List<String> = listOf(HUSH, VEIL, SHADOWBOARD)

    fun displayName(pkg: String): String = when (pkg) {
        UMBRA -> "Umbra"
        HUSH -> "Hush"
        VEIL -> "Veil"
        SHADOWBOARD -> "Shadowboard"
        else -> pkg
    }
}
