package com.vimasms.sender.service

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.vimasms.sender.data.SecurePrefs
import com.vimasms.sender.data.VimaRepository
import com.vimasms.sender.util.Notifications
import com.vimasms.sender.util.PhoneUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives the high-priority data message `{type: "batch_ready", date, total}`
 * from the VimaSMS server. The first run of the day starts automatically; once
 * automatic sending has begun, later pushes only post a notification so the
 * staff decides when to send the next group.
 */
class VimaMessagingService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        val prefs = SecurePrefs(applicationContext)
        prefs.rememberToken(token)
        if (!prefs.isConfigured) return
        scope.launch {
            runCatching { VimaRepository(applicationContext).registerDevice(token) }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        Notifications.createChannels(applicationContext)
        if (message.data["type"] != "batch_ready") return

        val prefs = SecurePrefs(applicationContext)
        val today = PhoneUtils.todayIstDateKey()
        val total = message.data["total"]?.toIntOrNull()
        val body = if (total != null && total > 0) {
            "$total absentees ready. Open VimaSMS to review."
        } else {
            "A new absentee list is ready."
        }

        if (!prefs.isConfigured) {
            Notifications.showAlert(applicationContext, "Absentee list ready", "Open VimaSMS to finish setup.")
            return
        }
        if (prefs.paused) {
            Notifications.showAlert(
                applicationContext,
                "Absentee list ready",
                "Sending is paused. Open VimaSMS to resume.",
            )
            return
        }
        if (prefs.lastAutoDate == today) {
            Notifications.showAlert(applicationContext, "New absentee list ready", body)
            return
        }
        if (ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.SEND_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Notifications.showAlert(
                applicationContext,
                "Absentee list ready",
                "Allow SMS permission in VimaSMS to send automatically.",
            )
            return
        }

        try {
            val intent = Intent(applicationContext, SmsSendService::class.java).apply {
                action = SmsSendService.ACTION_AUTO
            }
            // High-priority FCM data messages are exempt from the Android 12+
            // background foreground-service start restriction, but some OEMs
            // still refuse; in that case fall back to a notification.
            ContextCompat.startForegroundService(applicationContext, intent)
            prefs.lastAutoDate = today
        } catch (_: Exception) {
            Notifications.showAlert(applicationContext, "Absentee list ready", body)
        }
    }
}
