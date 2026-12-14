package com.prsocial.app

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView

class FloatingOverlayService : Service() {

    companion object {
        const val ACTION_UPDATE_FLOAT = "com.prsocial.app.ACTION_UPDATE_FLOAT"
        const val EXTRA_FLOAT_TEXT = "extra_float_text"
        const val EXTRA_CURSOR_X = "extra_cursor_x"
        const val EXTRA_CURSOR_Y = "extra_cursor_y"
        const val EXTRA_SHOW_CURSOR = "extra_show_cursor"

        @Volatile
        var isShowing: Boolean = false

        @Volatile
        var overlayActive: Boolean = false
    }

    private lateinit var windowManager: WindowManager
    private var floatView: View? = null
    private var cursorView: View? = null
    private var statusText: TextView? = null
    private var pauseButton: ImageView? = null

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_UPDATE_FLOAT) return
            val text = intent.getStringExtra(EXTRA_FLOAT_TEXT)
            val x = intent.getIntExtra(EXTRA_CURSOR_X, -1)
            val y = intent.getIntExtra(EXTRA_CURSOR_Y, -1)
            val showCursor = intent.getBooleanExtra(EXTRA_SHOW_CURSOR, false)

            if (!text.isNullOrBlank()) {
                statusText?.text = text
            }
            updateCursorPosition(x, y, showCursor)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val filter = IntentFilter(ACTION_UPDATE_FLOAT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(updateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(updateReceiver, filter)
        }

        createOverlayViews()
        isShowing = true
        overlayActive = true
    }

    private fun createOverlayViews() {
        val inflater = LayoutInflater.from(this)
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 180
        }

        // Remplace overlay_floating_bot, tv_float_status et btn_float_pause par les noms exacts de ton XML
        val view = inflater.inflate(R.layout.overlay_floating_bot, null)
        floatView = view
        statusText = view.findViewById<TextView>(R.id.tv_float_status)
        pauseButton = view.findViewById<ImageView>(R.id.btn_float_pause)

        val prefs = openBotPrefs(this)
        val initiallyPaused = prefs.getBoolean("bot_paused", false)
        val initiallyRunning = prefs.getBoolean("bot_running", false)
        statusText?.text = when {
            !initiallyRunning -> "IG Bot · Arrêté"
            initiallyPaused -> "IG Bot · En pause"
            else -> "IG Bot · Prêt"
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        floatView?.setOnTouchListener { v: View, event: MotionEvent ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    try {
                        windowManager.updateViewLayout(v, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                else -> false
            }
        }

        pauseButton?.setOnClickListener {
            val currentPrefs = openBotPrefs(this)
            val nextPaused = !currentPrefs.getBoolean("bot_paused", false)
            currentPrefs.edit().putBoolean("bot_paused", nextPaused).commit()
            PrSocialAccessibilityService.isPaused = nextPaused
            statusText?.text = if (nextPaused) "IG Bot · En pause" else "IG Bot · Repris"
        }

        try {
            windowManager.addView(view, params)
        } catch (_: Exception) {
        }
    }

    private fun updateCursorPosition(x: Int, y: Int, showCursor: Boolean) {
        if (!showCursor || x < 0 || y < 0) {
            cursorView?.visibility = View.GONE
            return
        }
        val cursor = cursorView ?: return
        cursor.visibility = View.VISIBLE
        cursor.translationX = x.toFloat()
        cursor.translationY = y.toFloat()
    }

    override fun onDestroy() {
        isShowing = false
        overlayActive = false
        try {
            unregisterReceiver(updateReceiver)
        } catch (_: Exception) {
        }
        floatView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        floatView = null
        cursorView = null
        statusText = null
        pauseButton = null
        super.onDestroy()
    }
}
