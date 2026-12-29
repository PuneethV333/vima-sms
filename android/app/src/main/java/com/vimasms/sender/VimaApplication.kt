package com.vimasms.sender

import android.app.Application
import com.vimasms.sender.data.SecurePrefs
import com.vimasms.sender.util.Notifications
import com.vimasms.sender.work.UploadWorker

class VimaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        if (SecurePrefs(this).isConfigured) {
            UploadWorker.schedulePeriodic(this)
        }
    }
}
