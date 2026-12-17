package com.turboabonnes.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat

class FloatingOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "turboabonnes_overlay"
        const val ACTION_UPDATE = "com.turboabonnes.app.UPDATE_OVERLAY"
        const val EXTRA_TEXT = "text"
        const val EXTRA_X = "x"
        const val EXTRA_Y = "y"
        const val EXTRA_SHOW_CURSOR = "show_cursor"

        @Volatile private var instance: FloatingOverlayService? = null

        fun pushUpdate(context: Context, text: String, x: Int, y: Int, showCursor: Boolean) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_X, x)
                putExtra(EXTRA_Y, y)
                putExtra(EXTRA_SHOW_CURSOR, showCursor)
            }
            if (instance != null) context.startService(intent)
        }
    }

    private var overlayView: TextView? = null
    private var cursorView: TextView? = null
    private lateinit var windowManager: WindowManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForeground(1, buildNotification())
        createOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.let {
            val text = it.getStringExtra(EXTRA_TEXT) ?: "Bot"
            val x = it.getIntExtra(EXTRA_X, -1)
            val y = it.getIntExtra(EXTRA_Y, -1)
            val showCursor = it.getBooleanExtra(EXTRA_SHOW_CURSOR, false)
            updateOverlay(text, x, y, showCursor)
        }
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Bot overlay", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TurboAbonnes Bot actif")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .build()
    }

    private fun createOverlay() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 120
        }

        overlayView = TextView(this).apply {
            text = "Bot prêt"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#CC6C5CE7"))
            textSize = 12f
            setPadding(16, 8, 16, 8)
        }

        cursorView = TextView(this).apply {
            text = "●"
            setTextColor(Color.RED)
            textSize = 16f
            visibility = TextView.GONE
        }

        windowManager.addView(overlayView, params)

        val cursorParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        windowManager.addView(cursorView, cursorParams)
    }

    private fun updateOverlay(text: String, x: Int, y: Int, showCursor: Boolean) {
        overlayView?.text = text
        if (x > 0 && y > 0 && showCursor) {
            cursorView?.visibility = TextView.VISIBLE
            cursorView?.x = x.toFloat() - 10f
            cursorView?.y = y.toFloat() - 10f
        } else {
            cursorView?.visibility = TextView.GONE
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        overlayView?.let { windowManager.removeView(it) }
        cursorView?.let { windowManager.removeView(it) }
    }
}
