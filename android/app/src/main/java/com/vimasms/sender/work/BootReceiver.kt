package com.vimasms.sender.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vimasms.sender.data.SecurePrefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = SecurePrefs(context)
        if (prefs.isConfigured) {
            UploadWorker.schedulePeriodic(context)
        }
    }
}
