package com.vimasms.sender.data

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.google.gson.Gson
import kotlinx.coroutines.suspendCancellableCoroutine
import retrofit2.HttpException
import java.io.IOException
import kotlin.coroutines.resume

class ApiException(
    val status: Int,
    val code: String,
    override val message: String,
) : Exception(message)

data class TodayFetch(
    val data: TodayResponse?,
    val offline: Boolean,
    val error: String?,
)

class VimaRepository(context: Context) {
    private val app = context.applicationContext
    val prefs = SecurePrefs(app)
    private val store = PendingResultStore(app)
    private val gson = Gson()

    private fun api(): VimaApi = ApiClient.get(app)

    fun pendingCount(): Int = store.count()

    suspend fun fetchToday(): TodayFetch {
        return try {
            val response = api().getToday()
            prefs.cachedTodayJson = gson.toJson(response)
            prefs.cachedTodayDate = response.date
            TodayFetch(response, offline = false, error = null)
        } catch (e: Exception) {
            val cached = prefs.cachedTodayJson?.let { raw ->
                runCatching { gson.fromJson(raw, TodayResponse::class.java) }.getOrNull()
            }
            TodayFetch(cached, offline = true, error = friendlyError(e))
        }
    }

    /** Fetches from the network and throws on failure (used to verify setup). */
    suspend fun fetchTodayStrict(): TodayResponse {
        val response = api().getToday()
        prefs.cachedTodayJson = gson.toJson(response)
        prefs.cachedTodayDate = response.date
        return response
    }

    suspend fun currentFcmToken(): String? = suspendCancellableCoroutine { cont ->
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (cont.isActive) {
                    cont.resume(if (task.isSuccessful) task.result else null)
                }
            }
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    suspend fun registerDevice(token: String) {
        val label = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()
        api().registerDevice(DeviceRequest(token, label))
        prefs.rememberToken(token)
    }

    suspend fun claim(limit: Int?, studentIds: List<String>?, auto: Boolean): ClaimResponse {
        return api().claim(
            ClaimRequest(
                limit = limit,
                studentIds = studentIds?.takeIf { it.isNotEmpty() },
                auto = if (auto) true else null,
            ),
        )
    }

    suspend fun markContacted(studentId: String): StudentDto = api().markContacted(studentId)

    suspend fun postResults(date: String, results: List<ResultRequest>) {
        api().postResults(ResultsRequest(date, results))
    }

    /** Uploads a single result, or stores it locally for retry when offline. */
    suspend fun sendResultOrQueue(date: String, result: ResultRequest) {
        try {
            api().postResults(ResultsRequest(date, listOf(result)))
        } catch (e: Exception) {
            if (isPermanentClientError(e)) return
            store.add(date, result)
        }
    }

    /**
     * Attempts to upload every queued result. Returns how many are still
     * waiting. Safe to call repeatedly; the server de-duplicates.
     */
    suspend fun uploadPending(): Int {
        val pending = store.all()
        if (pending.isEmpty()) return 0
        val uploaded = mutableListOf<PendingResult>()
        for (item in pending) {
            try {
                api().postResults(ResultsRequest(item.date, listOf(item.result)))
                uploaded.add(item)
            } catch (e: Exception) {
                if (isPermanentClientError(e)) {
                    // The server will never accept this result (e.g. unknown
                    // batch after 30-day expiry); drop it rather than retry forever.
                    uploaded.add(item)
                } else {
                    break
                }
            }
        }
        store.remove(uploaded)
        return store.count()
    }

    private fun isPermanentClientError(e: Exception): Boolean {
        if (e !is HttpException) return false
        val code = e.code()
        return code in 400..499 && code != 408 && code != 429
    }

    companion object {
        fun friendlyError(e: Throwable): String {
            if (e is ApiException) return e.message
            if (e is HttpException) {
                return when (e.code()) {
                    401 -> "Device key was rejected. Check the key in Settings."
                    404 -> "No absentee list has been posted yet."
                    409 -> "That action conflicts with the current status. Refresh and try again."
                    in 500..599 -> "Server error (${e.code()}). Will retry."
                    else -> "Request failed (${e.code()})."
                }
            }
            if (e is IOException) return "Cannot reach the server. Check the internet connection."
            val msg = e.message?.take(160)
            return if (msg.isNullOrBlank()) "Something went wrong." else msg
        }
    }
}
