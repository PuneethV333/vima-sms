package com.vimasms.sender.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class SmsResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        val partIndex = intent.getIntExtra(EXTRA_PART_INDEX, 0)
        when {
            intent.action == ACTION_SENT -> SmsTracker.onSent(key, partIndex, resultCode)
            intent.action == ACTION_DELIVERED -> SmsTracker.onDelivered(key, partIndex, resultCode)
        }
    }

    companion object {
        const val ACTION_SENT = "com.vimasms.sender.SMS_SENT"
        const val ACTION_DELIVERED = "com.vimasms.sender.SMS_DELIVERED"
        const val EXTRA_KEY = "vima_message_key"
        const val EXTRA_PART_INDEX = "vima_part_index"
        const val EXTRA_TOTAL_PARTS = "vima_total_parts"
    }
}
