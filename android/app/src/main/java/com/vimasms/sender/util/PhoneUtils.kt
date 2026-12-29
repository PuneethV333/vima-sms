package com.vimasms.sender.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SimOption(
    val subscriptionId: Int,
    val label: String,
    val carrier: String,
    val displayNumber: String,
)

object PhoneUtils {
    val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    fun todayIstDateKey(): String = LocalDate.now(IST).toString()

    fun displayDate(dateKey: String): String {
        return try {
            LocalDate.parse(dateKey).format(DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH))
        } catch (_: Exception) {
            dateKey
        }
    }

    fun timeIst(iso: String?): String? {
        if (iso.isNullOrBlank()) return null
        return try {
            Instant.parse(iso).atZone(IST).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH))
        } catch (_: Exception) {
            null
        }
    }

    /** Only show the last four digits in logs; never log full numbers. */
    fun maskPhone(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length <= 4) "••••" else "••••" + digits.takeLast(4)
    }

    /** Compact display for the SIM picker, e.g. "SIM 1 · Jio · ••••1234". */
    fun maskNumberForDisplay(number: String?): String {
        val digits = number?.filter { it.isDigit() }.orEmpty()
        return if (digits.length <= 4) "" else "••••" + digits.takeLast(4)
    }

    fun hasSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasPhoneStatePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    fun listSims(context: Context): List<SimOption> {
        if (!hasPhoneStatePermission(context)) return emptyList()
        return try {
            val manager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE)
                as? SubscriptionManager ?: return emptyList()
            @Suppress("MissingPermission")
            val infos: List<SubscriptionInfo> = manager.activeSubscriptionInfoList.orEmpty()
            infos.mapIndexed { index, info ->
                val base = info.displayName?.toString()?.takeIf { it.isNotBlank() }
                    ?: info.carrierName?.toString()?.takeIf { it.isNotBlank() }
                    ?: "SIM ${index + 1}"
                val carrier = info.carrierName?.toString().orEmpty()
                // Subscriber numbers are not reliable (and often withheld), so
                // list SIMs by slot/display name/carrier instead.
                val label = if (base.startsWith("SIM", ignoreCase = true)) {
                    base
                } else {
                    "SIM ${index + 1} · $base"
                }
                SimOption(
                    subscriptionId = info.subscriptionId,
                    label = label,
                    carrier = carrier,
                    displayNumber = "",
                )
            }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }
}
