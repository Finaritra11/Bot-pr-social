package com.prsocial.app

import java.net.HttpURLConnection
import java.net.URL

object ApiManager {

    private const val API_URL =
        "https://api.pr.social/api/v1/health"

    fun checkConnection(): String {
        return try {
            val connection =
                URL(API_URL).openConnection() as HttpURLConnection

            connection.requestMethod = "GET"
            connection.connectTimeout = 15000
            connection.readTimeout = 15000

            val response = connection.inputStream
                .bufferedReader()
                .use { it.readText() }

            connection.disconnect()

            response

        } catch (e: Exception) {
            "Erreur API : ${e.message}"
        }
    }
}
