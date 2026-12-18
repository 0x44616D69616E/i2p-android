package org.veil.router.runtime

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import org.i2pandroid.core.Suite
import org.i2pandroid.core.suite.GuardContract

/** Which operations each suite client may call. Caller identity is verified by the OS first. */
object ClientPolicy {
    fun allowed(pkg: String?, method: String?): Boolean {
        if (pkg == null || method == null) return false
        return when (pkg) {
            Suite.VEIL -> method in setOf(GuardContract.METHOD_STATUS, GuardContract.METHOD_VERIFY, GuardContract.METHOD_CHECK, GuardContract.METHOD_ROTATE, GuardContract.METHOD_DISCONNECT)
            Suite.HUSH, Suite.SHADOWBOARD -> method in setOf(GuardContract.METHOD_STATUS, GuardContract.METHOD_VERIFY, GuardContract.METHOD_CHECK)
            else -> false
        }
    }
}

/**
 * Status and verification endpoint for suite clients. Protected by a signature permission;
 * each call additionally checks the caller's package, UID, signing certificate and the
 * operation it requests.
 */
class GuardProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val context = requireNotNull(context)
        context.enforceCallingOrSelfPermission(Suite.PERMISSION, "Suite permission required")
        val uid = Binder.getCallingUid()
        val pkg = callingPackage
        val pm = context.packageManager
        val packages = pm.getPackagesForUid(uid)?.toSet().orEmpty()
        if (!ClientPolicy.allowed(pkg, method) || pkg !in packages || pm.checkSignatures(uid, Process.myUid()) != PackageManager.SIGNATURE_MATCH) {
            throw SecurityException("Unauthorized client or operation")
        }
        return when (method) {
            GuardContract.METHOD_STATUS -> GuardService.statusBundle()
            GuardContract.METHOD_VERIFY -> {
                val port = extras?.getInt(GuardContract.ARG_PORT) ?: 0
                val local = extras?.getInt(GuardContract.ARG_LOCAL_PORT) ?: 0
                val ok = GuardService.active?.verify(port, local, uid) ?: false
                Bundle().apply { putBoolean(GuardContract.RESULT_VERIFIED, ok) }
            }
            GuardContract.METHOD_CHECK -> Bundle().apply { putBoolean(GuardContract.RESULT_ACCEPTED, GuardService.check()) }
            GuardContract.METHOD_ROTATE -> Bundle().apply { putBoolean(GuardContract.RESULT_ACCEPTED, GuardService.rotate()) }
            GuardContract.METHOD_DISCONNECT -> Bundle().apply {
                val manual = GuardService.disconnect(context)
                putBoolean(GuardContract.RESULT_ACCEPTED, true)
                putBoolean(GuardContract.RESULT_SETTINGS_REQUIRED, manual)
            }
            else -> throw SecurityException("Unsupported operation")
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
