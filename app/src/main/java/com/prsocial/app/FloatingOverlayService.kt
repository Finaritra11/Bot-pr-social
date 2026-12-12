package com.prsocial.app

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var tvStatusBadge: TextView
    private lateinit var tvTasksCount: TextView
    private lateinit var tvBalance: TextView
    private lateinit var tvCountdown: TextView
    private lateinit var btnPause: Button

    private val refreshRunnable = object : Runnable {
        override fun run() {
            syncUiWithBotState()
            uiHandler.postDelayed(this, 500L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createOverlayView()
        uiHandler.post(refreshRunnable)
    }

    private fun syncUiWithBotState() {
        tvTasksCount.text = BotState.completedTasks.toString()
        tvBalance.text = String.format("$%.4f", BotState.earnedUsd)

        when {
            !BotState.isRunning -> {
                tvStatusBadge.text = "ARRÊTÉ"
                (tvStatusBadge.background as? GradientDrawable)?.setColor(Color.parseColor("#6B7280"))
                btnPause.text = "PAUSE"
            }
            BotState.isPaused -> {
                tvStatusBadge.text = "PAUSE"
                (tvStatusBadge.background as? GradientDrawable)?.setColor(Color.parseColor("#D97706"))
                btnPause.text = "REPRENDRE"
            }
            else -> {
                tvStatusBadge.text = "ACTIF"
                (tvStatusBadge.background as? GradientDrawable)?.setColor(Color.parseColor("#16A34A"))
                btnPause.text = "PAUSE"
            }
        }

        tvCountdown.text = if (BotState.secondsRemaining > 0) {
            "${BotState.statusText} (${BotState.secondsRemaining}s)"
        } else {
            BotState.statusText
        }
    }

    private fun createOverlayView() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B1120"))
                cornerRadius = 24f
                setStroke(4, Color.parseColor("#2563EB"))
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tvTitle = TextView(this).apply {
            text = "⋮ PR SOCIAL · IG"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        }

        tvStatusBadge = TextView(this).apply {
            text = "ACTIF"
            setTextColor(Color.WHITE)
            textSize = 11f
            setPadding(16, 4, 16, 4)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#16A34A"))
                cornerRadius = 12f
            }
        }

        headerRow.addView(tvTitle)
        headerRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        headerRow.addView(tvStatusBadge)
        root.addView(headerRow)

        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
        }

        val tasksBox = createStatBox("TÂCHES FAITES", "0").also {
            tvTasksCount = it.getChildAt(1) as TextView
        }
        val balanceBox = createStatBox("GAINS SESSION", "$0.0000").also {
            tvBalance = it.getChildAt(1) as TextView
        }

        statsRow.addView(tasksBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = 10
        })
        statsRow.addView(balanceBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = 10
        })
        root.addView(statsRow)

        tvCountdown = TextView(this).apply {
            text = "En attente..."
            setTextColor(Color.parseColor("#D1D5DB"))
            textSize = 13f
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111827"))
                cornerRadius = 12f
                setStroke(2, Color.parseColor("#1E3A8A"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 12 }
        }
        root.addView(tvCountdown)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
        }

        val btnStop = Button(this).apply {
            text = "■ STOP"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#DC2626"))
            setOnClickListener {
                BotState.isRunning = false
                BotState.isPaused = false
                BotState.statusText = "Arrêté par l'utilisateur"
                stopSelf()
            }
        }

        btnPause = Button(this).apply {
            text = "PAUSE"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#D97706"))
            setOnClickListener {
                BotState.isPaused = !BotState.isPaused
                BotState.statusText = if (BotState.isPaused) "En pause" else "Reprise..."
            }
        }

        val btnReset = Button(this).apply {
            text = "RESET"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1F2937"))
            setOnClickListener {
                BotState.completedTasks = 0
                BotState.earnedUsd = 0.0
                BotState.resetRequested = true
            }
        }

        actionsRow.addView(btnStop, LinearLayout.LayoutParams(0, 100, 1.3f).apply { marginEnd = 8 })
        actionsRow.addView(btnPause, LinearLayout.LayoutParams(0, 100, 1.1f).apply { marginEnd = 8 })
        actionsRow.addView(btnReset, LinearLayout.LayoutParams(0, 100, 1f))
        root.addView(actionsRow)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 60
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        root.setOnTouchListener { _, event ->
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
                    windowManager.updateViewLayout(root, params)
                    true
                }
                else -> false
            }
        }

        overlayView = root
        windowManager.addView(root, params)
    }

    private fun createStatBox(label: String, value: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#1E3A8A"))
            }

            val tvLabel = TextView(this@FloatingOverlayService).apply {
                text = label
                setTextColor(Color.parseColor("#9CA3AF"))
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
            }

            val tvValue = TextView(this@FloatingOverlayService).apply {
                text = value
                setTextColor(Color.WHITE)
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
            }

            addView(tvLabel)
            addView(tvValue)
        }
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(refreshRunnable)
        overlayView?.let { windowManager.removeView(it) }
        super.onDestroy()
    }
}
