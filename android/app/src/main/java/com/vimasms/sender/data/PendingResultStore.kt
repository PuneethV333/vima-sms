package com.vimasms.sender.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Durable queue of SMS results that could not be uploaded yet. One entry per
 * student attempt; the server accepts duplicate results idempotently, so
 * retrying an upload after a dropped response is always safe.
 */
class PendingResultStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("vima_pending_results", Context.MODE_PRIVATE)
    private val gson = Gson()

    @Synchronized
    fun all(): List<PendingResult> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<PendingResult>>() {}.type
            gson.fromJson<List<PendingResult>>(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun add(date: String, result: ResultRequest) {
        val current = all()
        val duplicate = current.any {
            it.date == date &&
                it.result.studentId == result.studentId &&
                it.result.attempt == result.attempt &&
                it.result.status == result.status
        }
        if (duplicate) return
        write(current + PendingResult(date, result))
    }

    @Synchronized
    fun remove(items: List<PendingResult>) {
        if (items.isEmpty()) return
        val remaining = all().filter { stored ->
            items.none { done ->
                done.date == stored.date &&
                    done.result.studentId == stored.result.studentId &&
                    done.result.attempt == stored.result.attempt &&
                    done.result.status == stored.result.status
            }
        }
        write(remaining)
    }

    @Synchronized
    fun count(): Int = all().size

    private fun write(items: List<PendingResult>) {
        prefs.edit().putString(KEY, gson.toJson(items)).apply()
    }

    companion object {
        private const val KEY = "queue_json"
    }
}
