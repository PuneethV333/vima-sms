package com.vimasms.sender.sms

import android.app.Activity
import android.telephony.SmsManager
import java.util.concurrent.ConcurrentHashMap

/**
 * Correlates sent/delivery PendingIntent callbacks with the message attempt that
 * produced them. A message is reported sent only once every part gets
 * Activity.RESULT_OK for its "sent" broadcast.
 */
object SmsTracker {
    private class State(val total: Int) {
        val sentResults = ConcurrentHashMap<Int, Int>()
        val deliveryResults = ConcurrentHashMap<Int, Int>()
        @Volatile
        var completed = false
    }

    private val states = ConcurrentHashMap<String, State>()
    private val listeners = ConcurrentHashMap<String, (IntArray) -> Unit>()

    fun register(key: String, totalParts: Int, onComplete: (IntArray) -> Unit) {
        states[key] = State(totalParts)
        listeners[key] = onComplete
    }

    fun onSent(key: String, partIndex: Int, resultCode: Int) {
        val state = states[key] ?: return
        state.sentResults[partIndex] = resultCode
        if (state.sentResults.size >= state.total && !state.completed) {
            synchronized(state) {
                if (state.completed) return
                state.completed = true
            }
            val results = IntArray(state.total) { index ->
                state.sentResults[index] ?: SmsManager.RESULT_ERROR_GENERIC_FAILURE
            }
            val callback = listeners.remove(key)
            states.remove(key)
            callback?.invoke(results)
        }
    }

    fun onDelivered(key: String, partIndex: Int, resultCode: Int) {
        states[key]?.deliveryResults?.put(partIndex, resultCode)
    }

    fun cancel(key: String) {
        states.remove(key)
        listeners.remove(key)
    }
}
