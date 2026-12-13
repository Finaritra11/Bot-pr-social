package com.prsocial.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var btnStartBot: Button
    private lateinit var btnStopBot: Button
    private lateinit var btnResetBot: Button
    private lateinit var tvServiceStatus: TextView

    private lateinit var btnEnableAccessibility: Button
    private lateinit var btnBatteryBg: Button
    private lateinit var btnToggleLogs: Button

    private lateinit var btnSpeedPrudent: Button
    private lateinit var btnSpeedNormal: Button
    private lateinit var btnSpeedRapide: Button
    private lateinit var btnSpeedTurbo: Button
    private lateinit var btnSpeedUltraPro: Button
    private lateinit var tvSpeedInfo: TextView

    private lateinit var etDailyLimit: EditText
    private lateinit var etMinDelay: EditText
    private lateinit var etMaxDelay: EditText
    private lateinit var etLongPauseEvery: EditText
    private lateinit var btnSaveSettings: Button
    private lateinit var tvLogs: TextView

    private var receiverRegistered = false

    private val logReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val msg = intent?.getStringExtra(PrSocialAccessibilityService.EXTRA_LOG_MSG) ?: return
            BotLogStore.add(msg)
            renderLogs()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        loadSavedSettings()
        setupListeners()
        renderLogs()
        refreshAccessibilityStatus()
    }

    override fun onResume() {
        super.onResume()
        if (!receiverRegistered) {
            val filter = IntentFilter(PrSocialAccessibilityService.ACTION_LOG)
            ContextCompat.registerReceiver(
                this,
                logReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        renderLogs()
        refreshAccessibilityStatus()
    }

    override fun onPause() {
        super.onPause()
        if (receiverRegistered) {
            try {
                unregisterReceiver(logReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
    }

    private fun bindViews() {
        btnStartBot = findViewById(R.id.btnStartBot)
        btnStopBot = findViewById(R.id.btnStopBot)
        btnResetBot = findViewById(R.id.btnResetBot)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)

        btnEnableAccessibility = findViewById(R.id.btnEnableAccessibility)
        btnBatteryBg = findViewById(R.id.btnBatteryBg)
        btnToggleLogs = findViewById(R.id.btnToggleLogs)

        btnSpeedPrudent = findViewById(R.id.btnSpeedPrudent)
        btnSpeedNormal = findViewById(R.id.btnSpeedNormal)
        btnSpeedRapide = findViewById(R.id.btnSpeedRapide)
        btnSpeedTurbo = findViewById(R.id.btnSpeedTurbo)
        btnSpeedUltraPro = findViewById(R.id.btnSpeedUltraPro)
        tvSpeedInfo = findViewById(R.id.tvSpeedInfo)

        etDailyLimit = findViewById(R.id.etDailyLimit)
        etMinDelay = findViewById(R.id.etMinDelay)
        etMaxDelay = findViewById(R.id.etMaxDelay)
        etLongPauseEvery = findViewById(R.id.etLongPauseEvery)
        btnSaveSettings = findViewById(R.id.btnSaveSettings)
        tvLogs = findViewById(R.id.tvLogs)
    }

    private fun loadSavedSettings() {
        val prefs = getSharedPreferences(PrSocialAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
        etDailyLimit.setText(prefs.getInt("daily_limit", 0).toString())
        etMinDelay.setText(prefs.getInt("min_delay_sec", 3).toString())
        etMaxDelay.setText(prefs.getInt("max_delay_sec", 6).toString())
        etLongPauseEvery.setText(prefs.getInt("long_pause_every", 40).toString())
        val speed = prefs.getString("speed_mode", "Normal") ?: "Normal"
        highlightSpeedButton(speed)
    }

    private fun highlightSpeedButton(activeMode: String) {
        val allButtons = listOf(
            "Prudent" to btnSpeedPrudent,
            "Normal" to btnSpeedNormal,
            "Rapide" to btnSpeedRapide,
            "Turbo" to btnSpeedTurbo,
            "Ultra Pro" to btnSpeedUltraPro
        )
        for ((mode, btn) in allButtons) {
            if (mode.equals(activeMode, ignoreCase = true)) {
                btn.setBackgroundColor(Color.parseColor("#7E22CE"))
                btn.setTextColor(Color.parseColor("#FFFFFF"))
            } else {
                btn.setBackgroundColor(Color.parseColor("#1E293B"))
                btn.setTextColor(Color.parseColor("#CBD5E1"))
            }
        }
        tvSpeedInfo.text = "Vitesse active : $activeMode"
    }

    private fun saveSettings() {
        val dailyLimit = etDailyLimit.text.toString().trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        val minDelay = etMinDelay.text.toString().trim().toIntOrNull()?.coerceAtLeast(1) ?: 3
        val maxDelay = etMaxDelay.text.toString().trim().toIntOrNull()?.coerceAtLeast(minDelay) ?: 6
        val longPause = etLongPauseEvery.text.toString().trim().toIntOrNull()?.coerceAtLeast(0) ?: 40

        etDailyLimit.setText(dailyLimit.toString())
        etMinDelay.setText(minDelay.toString())
        etMaxDelay.setText(maxDelay.toString())
        etLongPauseEvery.setText(longPause.toString())

        getSharedPreferences(PrSocialAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("daily_limit", dailyLimit)
            .putInt("min_delay_sec", minDelay)
            .putInt("max_delay_sec", maxDelay)
            .putInt("long_pause_every", longPause)
            .apply()

        appendLog("Réglages enregistrés (attente ${minDelay}-${maxDelay}s, pause/${longPause}).")
        Toast.makeText(this, "Réglages enregistrés", Toast.LENGTH_SHORT).show()
    }

    private fun setSpeedMode(mode: String) {
        getSharedPreferences(PrSocialAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("speed_mode", mode)
            .apply()
        highlightSpeedButton(mode)
        appendLog("Vitesse réglée sur $mode.")
    }

    private fun canDrawOverlays(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }
    }

    private fun startBotSession(resetCounter: Boolean = false) {
        val prefs = getSharedPreferences(PrSocialAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
        val nextSession = prefs.getLong("bot_session_id", 1L) + 1L
        val editor = prefs.edit()
            .putBoolean("bot_running", true)
            .putBoolean("bot_paused", false)
            .putLong("bot_session_id", nextSession)
        if (resetCounter) {
            editor.putInt("completed_tasks_count", 0)
            PrSocialAccessibilityService.completedTasksCount = 0
        }
        editor.apply()

        PrSocialAccessibilityService.isPaused = false
        PrSocialAccessibilityService.isRunning = true

        if (PrSocialAccessibilityService.instance == null && isAccessibilityServiceEnabled()) {
            appendLog("Binder accessibilité inactif : bascule rapide sans redémarrage...")
            Toast.makeText(
                this,
                "Décoche puis recoche PR.SOCIAL dans Accessibilité (sans redémarrer)",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        startService(Intent(this, FloatingOverlayService::class.java))
        refreshAccessibilityStatus()
        appendLog("Robot démarré (session #$nextSession, Instagram uniquement).")
    }

    private fun stopBotSession(clearLogs: Boolean = false) {
        val prefs = getSharedPreferences(PrSocialAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("bot_running", false)
            .putBoolean("bot_paused", false)
            .apply()

        FloatingOverlayService.overlayActive = false
        PrSocialAccessibilityService.isRunning = false
        PrSocialAccessibilityService.isPaused = false
        stopService(Intent(this, FloatingOverlayService::class.java))

        if (clearLogs) {
            prefs.edit().putInt("completed_tasks_count", 0).apply()
            PrSocialAccessibilityService.completedTasksCount = 0
            BotLogStore.clear("[Journal réinitialisé]")
            renderLogs()
            Toast.makeText(this, "Robot réinitialisé", Toast.LENGTH_SHORT).show()
        } else {
            appendLog("Robot arrêté.")
        }
        refreshAccessibilityStatus()
    }

    private fun setupListeners() {
        btnStartBot.setOnClickListener {
            saveSettings()
            if (!isAccessibilityServiceEnabled()) {
                Toast.makeText(this, "Active d'abord l'accessibilité", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }
            if (!canDrawOverlays() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Toast.makeText(this, "Autorise la superposition pour le panneau flottant", Toast.LENGTH_LONG).show()
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
                return@setOnClickListener
            }
            startBotSession(resetCounter = false)
        }

        btnStopBot.setOnClickListener {
            stopBotSession(clearLogs = false)
        }

        btnResetBot.setOnClickListener {
            stopBotSession(clearLogs = true)
        }

        btnEnableAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnBatteryBg.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }

        btnToggleLogs.setOnClickListener {
            tvLogs.visibility = if (tvLogs.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        btnSpeedPrudent.setOnClickListener { setSpeedMode("Prudent") }
        btnSpeedNormal.setOnClickListener { setSpeedMode("Normal") }
        btnSpeedRapide.setOnClickListener { setSpeedMode("Rapide") }
        btnSpeedTurbo.setOnClickListener { setSpeedMode("Turbo") }
        btnSpeedUltraPro.setOnClickListener { setSpeedMode("Ultra Pro") }

        btnSaveSettings.setOnClickListener { saveSettings() }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val expectedService = "$packageName/${PrSocialAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            if (splitter.next().equals(expectedService, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    private fun refreshAccessibilityStatus() {
        val enabled = isAccessibilityServiceEnabled()
        val running = PrSocialAccessibilityService.isRunning ||
            getSharedPreferences(PrSocialAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean("bot_running", false)
        val state = if (running) "ACTIF" else "INACTIF"
        tvServiceStatus.text = if (enabled) {
            "Accessibilité : ACTIVÉE · État robot : $state"
        } else {
            "Accessibilité : DÉSACTIVÉE (clique sur ACTIVER L'ACCESSIBILITÉ)"
        }
    }

    private fun appendLog(line: String) {
        BotLogStore.add(line)
        renderLogs()
    }

    private fun renderLogs() {
        runOnUiThread {
            tvLogs.text = BotLogStore.getText()
        }
    }
}

object BotLogStore {
    private val builder = StringBuilder("[Journal prêt]")

    @Synchronized
    fun add(line: String) {
        if (builder.length > 3500) {
            builder.delete(0, builder.length - 2000)
        }
        builder.append("\n• ").append(line)
    }

    @Synchronized
    fun clear(header: String) {
        builder.clear()
        builder.append(header)
    }

    @Synchronized
    fun getText(): String = builder.toString()
}
