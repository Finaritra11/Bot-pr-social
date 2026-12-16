package com.prsocial.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ApiManager {

suspend fun loadServices(): Result<org.json.JSONObject> {
    return withContext(Dispatchers.IO) {
        ApiClient.get("/api/services")
    }
}

suspend fun refreshTasks(): Result<List<SocialTask>> {
    val response = loadServices()

    return response.map { json ->
        TaskManager.loadTasksFromServices(json)
        TaskManager.getTasks()
    }
}

}
