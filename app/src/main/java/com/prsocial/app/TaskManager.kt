package com.prsocial.app

data class SocialTask(
val id: Int,
val name: String,
val action: String,
val reward: Double,
val url: String
)

object TaskManager {

private val taskList = mutableListOf<SocialTask>()

fun addTask(task: SocialTask) {
    taskList.add(task)
}

fun getTasks(): List<SocialTask> {
    return taskList.toList()
}

fun clearTasks() {
    taskList.clear()
}

fun loadTasksFromServices(json: org.json.JSONObject) {
    clearTasks()

    val services = json.optJSONArray("services") ?: return

    for (i in 0 until services.length()) {
        val service = services.optJSONObject(i) ?: continue

        val task = SocialTask(
            id = service.optInt("service_id"),
            name = service.optString("name"),
            action = service.optString("action"),
            reward = service.optDouble("reward"),
            url = ""
        )

        addTask(task)
    }
}

}
