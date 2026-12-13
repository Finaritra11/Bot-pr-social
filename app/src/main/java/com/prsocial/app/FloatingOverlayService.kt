package com.prsocial.app

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.content.ContextCompat

class FloatingOverlayService : Service() {

    companion object {
        const val ACTION_UPDATE_FLOAT = "com.prsocial.app.ACTION_UPDATE_FLOAT"
        const val EXTRA_FLOAT_TEXT = "extra_float_text"
        const val EXTRA_CURSOR_X = "extra_cursor_x"
        const val EXTRA_CURSOR_Y = "extra_cursor_y"
        const val EXTRA_SHOW_CURSOR = "extra_show_cursor"

        @Volatile
        var overlayActive: Boolean = false
    }

    private lateinit var windowManager: WindowManager
    private var panelView: View? = null
    private var cursorView: TextView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var receiverRegistered = false

    private val floatReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_UPDATE_FLOAT) return
            intent.getStringExtra(EXTRA_FLOAT_TEXT)?.let { text ->
                panelView?.findViewById<TextView>(R.id.tvFloatStep)?.text = text
            }
            val showCursor = intent.getBooleanExtra(EXTRA_SHOW_CURSOR, false)
            if (showCursor) {
                val x = intent.getIntExtra(EXTRA_CURSOR_X, -1)
                val y = intent.getIntExtra(EXTRA_CURSOR_Y, -1)
                if (x >= 0 && y >= 0) {
                    moveCursor(x, y)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        overlayActive = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createPanelView()
        createCursorView()

        val filter = IntentFilter(ACTION_UPDATE_FLOAT)
        ContextCompat.registerReceiver(this, floatReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true

        PrSocialAccessibilityService.isPaused = false
        PrSocialAccessibilityService.isRunning = true
    }

    private fun overlayType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun createPanelView() {
        val prefs = getSharedPreferences(PrSocialAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("show_floating_panel", true)) return

        val view = LayoutInflater.from(this).inflate(R.layout.layout_floating_panel, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("panel_x", 40)
            y = prefs.getInt("panel_y", 220)
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    prefs.edit().putInt("panel_x", params.x).putInt("panel_y", params.y).apply()
                    true
                }
                else -> false
            }
        }

        val btnPause = view.findViewById<Button>(R.id.btnFloatPause)
        val btnStop = view.findViewById<Button>(R.id.btnFloatStop)

        btnPause.setOnClickListener {
            PrSocialAccessibilityService.isPaused = !PrSocialAccessibilityService.isPaused
            btnPause.text = if (PrSocialAccessibilityService.isPaused) "REPRENDRE" else "PAUSE"
            view.findViewById<TextView>(R.id.tvFloatStep).text =
                if (PrSocialAccessibilityService.isPaused) "IG Bot · En pause" else "IG Bot · Actif"
        }

        btnStop.setOnClickListener {
            overlayActive = false
            PrSocialAccessibilityService.isRunning = false
            PrSocialAccessibilityService.isPaused = false
            stopSelf()
        }

        windowManager.addView(view, params)
        panelView = view
        panelParams = params
    }

    private fun createCursorView() {
        val prefs = getSharedPreferences(PrSocialAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("show_mouse_cursor", true)) return

        val cursor = TextView(this).apply {
            text = "➤"
            textSize = 24f
            setTextColor(Color.parseColor("#38BDF8"))
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 120
            y = 300
        }

        windowManager.addView(cursor, params)
        cursorView = cursor
        cursorParams = params
    }

    private fun moveCursor(x: Int, y: Int) {
        val cursor = cursorView ?: return
        val params = cursorParams ?: return
        params.x = x
        params.y = y
        cursor.visibility = View.VISIBLE
        try {
            windowManager.updateViewLayout(cursor, params)
        } catch (_: Exception) {
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        overlayActive = false
        if (receiverRegistered) {
            try {
                unregisterReceiver(floatReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        panelView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        cursorView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }
}
