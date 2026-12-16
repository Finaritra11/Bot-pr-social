package com.prsocial.app

object BotCounter {

    var completedTasks = 0
        private set

    var totalRewards = 0.0
        private set

    fun completeTask(reward: Double) {
        completedTasks++
        totalRewards += reward
    }

    fun reset() {
        completedTasks = 0
        totalRewards = 0.0
    }
}
