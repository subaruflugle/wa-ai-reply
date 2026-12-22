package com.subaruflugle.waaireply

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Brings the foreground service back after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (Prefs.running(ctx)) ReplyService.start(ctx)
    }
}
