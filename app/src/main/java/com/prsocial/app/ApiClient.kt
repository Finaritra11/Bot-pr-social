package com.prsocial.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object ApiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun get(endpoint: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanEndpoint = if (endpoint.startsWith("/")) endpoint else "/$endpoint"
            val url = "${BuildConfig.API_BASE_URL}$cleanEndpoint"

            val requestBuilder = Request.Builder()
                .url(url)
                .get()

            if (BuildConfig.API_KEY.isNotEmpty()) {
                requestBuilder.addHeader("Authorization", "Bearer ${BuildConfig.API_KEY}")
                requestBuilder.addHeader("X-API-Key", BuildConfig.API_KEY)
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    Result.success(body)
                } else {
                    Result.failure(Exception("HTTP ${response.code}: $body"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
