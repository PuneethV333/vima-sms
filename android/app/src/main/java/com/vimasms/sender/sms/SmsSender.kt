package com.vimasms.sender.sms

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

data class SendOutcome(
    val sent: Boolean,
    val error: String? = null,
)

class SmsSender(private val context: Context) {

    suspend fun send(contactNumber: String, message: String, subscriptionId: Int?): SendOutcome {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return SendOutcome(false, "SMS permission is not granted")
        }
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            return SendOutcome(false, "This device has no telephony radio")
        }
        return try {
            val smsManager = smsManager(subscriptionId)
            val parts = smsManager.divideMessage(message)
            if (parts.isNullOrEmpty()) {
                return SendOutcome(false, "Message could not be split into SMS parts")
            }

            val key = UUID.randomUUID().toString()
            val deferred = CompletableDeferred<IntArray>()
            SmsTracker.register(key, parts.size) { results -> deferred.complete(results) }

            val sentIntents = ArrayList<PendingIntent>(parts.size)
            val deliveredIntents = ArrayList<PendingIntent>(parts.size)
            parts.indices.forEach { index ->
                sentIntents.add(resultIntent(key, index, parts.size, isSent = true))
                deliveredIntents.add(resultIntent(key, index, parts.size, isSent = false))
            }

            try {
                smsManager.sendMultipartTextMessage(
                    contactNumber,
                    null,
                    parts,
                    sentIntents,
                    deliveredIntents,
                )
            } catch (e: Exception) {
                SmsTracker.cancel(key)
                return SendOutcome(false, e.message?.take(200) ?: "Could not hand message to the radio")
            }

            val results = withTimeoutOrNull(SEND_TIMEOUT_MS) { deferred.await() }
            if (results == null) {
                SmsTracker.cancel(key)
                return SendOutcome(false, "No confirmation from the carrier; message may be sent")
            }
            val firstFailure = results.firstOrNull { it != android.app.Activity.RESULT_OK }
            if (firstFailure == null) {
                SendOutcome(true)
            } else {
                SendOutcome(false, describeResult(firstFailure))
            }
        } catch (e: Exception) {
            SendOutcome(false, e.message?.take(200) ?: "SMS failed")
        }
    }

    private fun smsManager(subscriptionId: Int?): SmsManager {
        if (subscriptionId == null || subscriptionId < 0) {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
                .createForSubscriptionId(subscriptionId)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        }
    }

    private fun resultIntent(
        key: String,
        partIndex: Int,
        totalParts: Int,
        isSent: Boolean,
    ): PendingIntent {
        val action = if (isSent) SmsResultReceiver.ACTION_SENT else SmsResultReceiver.ACTION_DELIVERED
        val intent = Intent(context, SmsResultReceiver::class.java).apply {
            this.action = action
            putExtra(SmsResultReceiver.EXTRA_KEY, key)
            putExtra(SmsResultReceiver.EXTRA_PART_INDEX, partIndex)
            putExtra(SmsResultReceiver.EXTRA_TOTAL_PARTS, totalParts)
        }
        // requestCode must differ between sent/delivery and between parts so the
        // system does not overwrite extras of one pending intent with another.
        val requestCode = (key.hashCode() * 31 + partIndex * 2 + if (isSent) 0 else 1) and 0x7fffffff
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }

    private fun describeResult(code: Int): String = when (code) {
        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "Carrier rejected the message"
        SmsManager.RESULT_ERROR_NO_SERVICE -> "No cellular service"
        SmsManager.RESULT_ERROR_NULL_PDU -> "Invalid SMS data"
        SmsManager.RESULT_ERROR_RADIO_OFF -> "Radio is off"
        SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "SMS sending limit exceeded"
        SmsManager.RESULT_ERROR_FDN_CHECK_FAILURE -> "Fixed dialing numbers blocked the message"
        else -> "Carrier rejected the message (code $code)"
    }

    companion object {
        private const val SEND_TIMEOUT_MS = 120_000L
    }
}
