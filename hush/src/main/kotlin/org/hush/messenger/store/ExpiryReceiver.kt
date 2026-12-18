package org.hush.messenger.store

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Deletes expired messages when their deadline passes, even while Hush is closed. */
class ExpiryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread({
            try {
                Vault.open(context).purge()
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }, "hush-expiry").start()
    }
}
