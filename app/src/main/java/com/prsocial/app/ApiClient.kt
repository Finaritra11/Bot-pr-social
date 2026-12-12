package com.prsocial.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ApiErrorException(
    val code: String,
    val retryAfterSeconds: Int,
    override val message: String
) : Exception(message)

object ApiClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun buildUrl(endpoint: String): String {
        val cleanEndpoint = if (endpoint.startsWith("/")) endpoint else "/$endpoint"
        val base = "${BuildConfig.API_BASE_URL}$cleanEndpoint"
        val separator = if (base.contains("?")) "&" else "?"
        return if (BuildConfig.API_KEY.isNotEmpty()) {
            "$base${separator}api_token=${encode(BuildConfig.API_KEY)}"
        } else {
            base
        }
    }

    suspend fun get(endpoint: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(buildUrl(endpoint))
                .get()
                .build()

            executeRequest(request)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun postJson(endpoint: String, bodyObj: JSONObject): Result<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(buildUrl(endpoint))
                .post(bodyObj.toString().toRequestBody(jsonMediaType))
                .build()

            executeRequest(request)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun executeRequest(request: Request): Result<JSONObject> {
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty().trim()
            if (!response.isSuccessful) {
                return Result.failure(Exception("HTTP ${response.code}: $raw"))
            }
            val json = if (raw.startsWith("{")) JSONObject(raw) else JSONObject().put("raw", raw)
            if (json.has("error") && !json.isNull("error")) {
                val errCode = json.optString("error", "unknown_error")
                val retryAfter = json.optInt("retry_after", 0)
                val details = if (retryAfter > 0) "$errCode (attente ${retryAfter}s)" else errCode
                return Result.failure(ApiErrorException(errCode, retryAfter, details))
            }
            return Result.success(json)
        }
    }
}
