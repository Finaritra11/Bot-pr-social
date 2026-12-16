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

}
