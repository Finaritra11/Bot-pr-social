package com.turboabonnes.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var countText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(48, 96, 48, 48)
        }

        val title = TextView(this).apply {
            text = "TurboAbonnes Bot"
            textSize = 22f
        }
        statusText = TextView(this).apply { textSize = 14f; text = "Statut : arrêté" }
        countText = TextView(this).apply { textSize = 14f; text = "Tâches : 0" }

        val btnAccessibility = Button(this).apply {
            text = "1. Activer Accessibilité"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val btnOverlay = Button(this).apply {
            text = "2. Autoriser l'overlay"
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
            }
        }
        val btnStart = Button(this).apply {
            text = "3. Démarrer"
            setOnClickListener { BotController.start(this); refresh() }
        }
        val btnPause = Button(this).apply {
            text = "Pause / Reprendre"
            setOnClickListener {
                val prefs = openBotPrefs(this)
                BotController.pause(this, !prefs.getBoolean("bot_paused", false))
                refresh()
            }
        }
        val btnStop = Button(this).apply {
            text = "Arrêter"
            setOnClickListener { BotController.stop(this); refresh() }
        }
        val btnReset = Button(this).apply {
            text = "Reset compteur"
            setOnClickListener { BotController.resetCount(this); refresh() }
        }

        layout.addView(title)
        layout.addView(statusText)
        layout.addView(countText)
        layout.addView(btnAccessibility)
        layout.addView(btnOverlay)
        layout.addView(btnStart)
        layout.addView(btnPause)
        layout.addView(btnStop)
        layout.addView(btnReset)

        setContentView(layout)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val prefs = openBotPrefs(this)
        val running = prefs.getBoolean("bot_running", false)
        val paused = prefs.getBoolean("bot_paused", false)
        val count = prefs.getInt("completed_tasks_count", 0)

        statusText.text = when {
            !running -> "Statut : arrêté"
            paused   -> "Statut : en pause"
            else     -> "Statut : en cours"
        }
        countText.text = "Tâches validées : $count"
    }
}
