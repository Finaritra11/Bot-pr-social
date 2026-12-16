package com.prsocial.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ApiErrorException(
val code: String,
val retryAfterSeconds: Int,
override val message: String
) : Exception(message)

object ApiClient {

private const val BASE_URL =
    "https://prsocial-api.ralalasoaaimenadia.workers.dev"

private val jsonMediaType =
    "application/json; charset=utf-8".toMediaType()

private val client = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()

private fun buildRequest(endpoint: String): Request.Builder {
    val cleanEndpoint =
        if (endpoint.startsWith("/")) endpoint
        else "/$endpoint"

    return Request.Builder()
        .url(BASE_URL + cleanEndpoint)
        .addHeader(
            "X-App-Key",
            BuildConfig.APP_ACCESS_KEY
        )
        .addHeader("Accept", "application/json")
}

suspend fun get(
    endpoint: String
): Result<JSONObject> = withContext(Dispatchers.IO) {

    try {
        val request = buildRequest(endpoint)
            .get()
            .build()

        executeRequest(request)

    } catch (e: Exception) {
        Result.failure(e)
    }
}

suspend fun postJson(
    endpoint: String,
    bodyObj: JSONObject
): Result<JSONObject> = withContext(Dispatchers.IO) {

    try {
        val request = buildRequest(endpoint)
            .post(
                bodyObj.toString()
                    .toRequestBody(jsonMediaType)
            )
            .build()

        executeRequest(request)

    } catch (e: Exception) {
        Result.failure(e)
    }
}

private fun executeRequest(
    request: Request
): Result<JSONObject> {

    client.newCall(request).execute().use { response ->

        val raw = response.body
            ?.string()
            .orEmpty()
            .trim()

        if (!response.isSuccessful) {
            return Result.failure(
                Exception("HTTP ${response.code}: $raw")
            )
        }

        val json = if (raw.startsWith("{")) {
            JSONObject(raw)
        } else {
            JSONObject().put("raw", raw)
        }

        if (json.has("error") && !json.isNull("error")) {

            val code = json.optString(
                "error",
                "unknown_error"
            )

            val retry = json.optInt("retry_after", 0)

            return Result.failure(
                ApiErrorException(
                    code,
                    retry,
                    code
                )
            )
        }

        return Result.success(json)
    }
}

}
