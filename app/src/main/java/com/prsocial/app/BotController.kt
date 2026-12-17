package com.turboabonnes.app

import android.content.Context
import android.content.Intent
import android.os.Build

object BotController {
    fun start(context: Context) {
        val prefs = openBotPrefs(context)
        prefs.edit()
            .putBoolean("bot_running", true)
            .putBoolean("bot_paused", false)
            .putLong("bot_session_id", System.currentTimeMillis())
            .apply()
        startOverlay(context)
    }

    fun pause(context: Context, paused: Boolean) {
        openBotPrefs(context).edit().putBoolean("bot_paused", paused).apply()
    }

    fun stop(context: Context) {
        openBotPrefs(context).edit()
            .putBoolean("bot_running", false)
            .putBoolean("bot_paused", false)
            .apply()
        context.stopService(Intent(context, FloatingOverlayService::class.java))
    }

    fun resetCount(context: Context) {
        openBotPrefs(context).edit().putInt("completed_tasks_count", 0).apply()
    }

    private fun startOverlay(context: Context) {
        val intent = Intent(context, FloatingOverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }
}
