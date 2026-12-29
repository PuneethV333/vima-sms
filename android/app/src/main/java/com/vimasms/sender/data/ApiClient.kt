package com.vimasms.sender.data

import android.content.Context
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.net.URL
import java.util.concurrent.TimeUnit

object ApiClient {
    @Volatile
    private var cacheKey: String? = null

    @Volatile
    private var cached: VimaApi? = null

    fun isValidHttps(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        return try {
            val url = URL(trimmed)
            url.protocol.equals("https", ignoreCase = true) && !url.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun get(context: Context): VimaApi {
        val prefs = SecurePrefs(context)
        val baseUrl = prefs.serverUrl.trim().trimEnd('/') + "/"
        require(isValidHttps(baseUrl)) { "Server address must be an https:// URL" }
        val key = prefs.deviceKey ?: throw IllegalStateException("Device key is not set")
        val keyFingerprint = baseUrl + "|" + key.hashCode()
        if (keyFingerprint == cacheKey) {
            cached?.let { return it }
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("x-api-key", key)
                    .header("Accept", "application/json")
                    .build()
                chain.proceed(request)
            }
            .build()

        val api = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(VimaApi::class.java)

        cacheKey = keyFingerprint
        cached = api
        return api
    }

    @Synchronized
    fun invalidate() {
        cacheKey = null
        cached = null
    }
}
