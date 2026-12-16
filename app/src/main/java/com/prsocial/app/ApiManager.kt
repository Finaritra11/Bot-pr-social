package com.prsocial.app

import java.net.HttpURLConnection
import java.net.URL

object ApiManager {

    private const val API_URL =
        "https://api.pr.social/api/v1"

    fun checkConnection(): String {
        return try {
            val connection = URL(API_URL).openConnection()
                    as HttpURLConnection

            connection.requestMethod = "GET"
            connection.connectTimeout = 10000
            connection.readTimeout = 10000

            val response = connection.responseCode

            connection.disconnect()

            "Réponse API : $response"

        } catch (e: Exception) {
            "Erreur API : ${e.message}"
        }
    }
}
