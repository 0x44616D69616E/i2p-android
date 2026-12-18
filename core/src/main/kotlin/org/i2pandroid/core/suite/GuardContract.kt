package org.i2pandroid.core.suite

/** Keys and values of the status bundle and calls served by Umbra's guard provider. */
object GuardContract {
    const val METHOD_STATUS = "status"
    const val METHOD_VERIFY = "verify"
    const val METHOD_CHECK = "check"
    const val METHOD_ROTATE = "rotate"
    const val METHOD_DISCONNECT = "disconnect"

    const val PROTOCOL = "protocol"
    const val STATE = "state"
    const val STAGE = "stage"
    const val GUARD = "guard"
    const val PROTECTED_APPS = "protectedApps"
    const val ENDPOINTS = "endpoints"
    const val GENERATION = "generation"
    const val POST_QUANTUM = "postQuantum"
    const val VERIFICATION = "verification"
    const val REACHABILITY = "reachability"
    const val STATS = "stats"
    const val OUTPROXY = "outproxy"
    const val PERSISTENT_BROWSING = "persistentBrowsing"
    const val ELAPSED = "elapsed"

    const val ENDPOINT_SAM = "sam"
    const val ENDPOINT_HTTP = "http"
    const val ENDPOINT_EXIT = "exit"

    const val ARG_PORT = "port"
    const val ARG_LOCAL_PORT = "localPort"
    const val RESULT_ACCEPTED = "accepted"
    const val RESULT_VERIFIED = "verified"
    const val RESULT_SETTINGS_REQUIRED = "settingsRequired"

    const val ACTION_START = "org.veil.router.action.START"
    const val ACTION_DISCONNECT_HELP = "org.veil.router.DISCONNECT_HELP"
}

enum class RouterState { OFF, STARTING, READY, FAILED }

/** Strength of Umbra's Android network guard. */
enum class GuardLevel {
    /** No VPN guard: router-only mode. */
    NONE,

    /** VPN guard with Always-on; other apps keep ordinary connectivity. */
    STANDARD,

    /** VPN guard with Always-on and lockdown. */
    STRICT;

    fun atLeast(other: GuardLevel) = ordinal >= other.ordinal
}

enum class Reachability { OFFLINE, UNVERIFIED, CHECKING, VERIFIED, UNCONFIRMED }
