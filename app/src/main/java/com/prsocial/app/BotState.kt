package com.prsocial.app

object BotState {
    @Volatile var isRunning: Boolean = false
    @Volatile var isPaused: Boolean = false
    @Volatile var completedTasks: Int = 0
    @Volatile var earnedUsd: Double = 0.0
    @Volatile var statusText: String = "En attente..."
    @Volatile var secondsRemaining: Int = 0
    @Volatile var resetRequested: Boolean = false
}
