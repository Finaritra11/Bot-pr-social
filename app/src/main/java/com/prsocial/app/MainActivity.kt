package com.prsocial.app

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : Activity() {

private lateinit var status: TextView
private lateinit var apiStatus: TextView
private lateinit var servicesText: TextView
private lateinit var tasksText: TextView
private lateinit var rewardsText: TextView

private val scope = CoroutineScope(Dispatchers.Main)

private val background = Color.rgb(12, 17, 30)
private val cardColor = Color.rgb(25, 33, 51)
private val green = Color.rgb(0, 190, 120)
private val orange = Color.rgb(255, 165, 45)
private val red = Color.rgb(225, 65, 75)
private val white = Color.WHITE

private var botStarted = false
private var botPaused = false

override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(background)
    }

    val scroll = ScrollView(this)

    val layout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(20, 25, 20, 30)
    }

    fun title(text: String, size: Float): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(white)
            gravity = Gravity.CENTER
            setPadding(5, 10, 5, 10)
            setTypeface(null, Typeface.BOLD)
        }
    }

    fun card(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(15, 12, 15, 12)
            background = GradientDrawable().apply {
                setColor(cardColor)
                cornerRadius = 22f
            }
            elevation = 4f
        }
    }

    fun addButton(
        text: String,
        color: Int,
        action: () -> Unit
    ) {
        val button = Button(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(color)
                cornerRadius = 18f
            }
            setOnClickListener { action() }
        }

        layout.addView(
            button,
            LinearLayout.LayoutParams(-1, 58).apply {
                setMargins(0, 7, 0, 7)
            }
        )
    }

    // HEADER
    layout.addView(title("PR SOCIAL", 30f))
    layout.addView(title("AUTOMATION DASHBOARD", 13f))

    val header = card()

    header.addView(title("BOT STATUS", 14f))

    status = title("● EN ATTENTE", 20f)
    status.setTextColor(orange)
    header.addView(status)

    layout.addView(header)

    // COMMANDES
    layout.addView(title("COMMANDES DU BOT", 18f))

    addButton("▶  DÉMARRER LE BOT", green) {
        botStarted = true
        botPaused = false
        status.text = "● BOT ACTIVÉ"
        status.setTextColor(green)

        Toast.makeText(
            this,
            "Bot activé. En attente du moteur de tâches.",
            Toast.LENGTH_LONG
        ).show()
    }

    addButton("Ⅱ  METTRE EN PAUSE", orange) {
        if (botStarted) {
            botPaused = true
            status.text = "Ⅱ BOT EN PAUSE"
            status.setTextColor(orange)
        } else {
            Toast.makeText(
                this,
                "Démarre d'abord le bot.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    addButton("■  ARRÊTER LE BOT", red) {
        botStarted = false
        botPaused = false
        status.text = "● EN ATTENTE"
        status.setTextColor(orange)
    }

    // STATISTIQUES
    layout.addView(title("STATISTIQUES", 18f))

    val stats = card()

    tasksText = title("Tâches terminées : 0", 16f)
    rewardsText = title("Gains : 0.000000 USD", 16f)
    servicesText = title("Services disponibles : 0", 16f)

    stats.addView(tasksText)
    stats.addView(rewardsText)
    stats.addView(servicesText)

    layout.addView(stats)

    // API
    layout.addView(title("CONNEXION API", 18f))

    val apiCard = card()

    apiStatus = title("● NON TESTÉE", 16f)
    apiStatus.setTextColor(orange)

    apiCard.addView(apiStatus)
    layout.addView(apiCard)

    addButton("↻  TESTER / ACTUALISER API", Color.rgb(45, 105, 190)) {
        refreshServices()
    }

    // ACCESSIBILITÉ
    layout.addView(title("CONFIGURATION", 18f))

    addButton("ACTIVER ACCESSIBILITÉ", cardColor) {
        startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        )
    }

    addButton("OUVRIR INSTAGRAM", cardColor) {
        openUrl("https://www.instagram.com/")
    }

    addButton("OUVRIR PR SOCIAL", cardColor) {
        openUrl("https://pr.social")
    }

    layout.addView(
        title("BOT PR SOCIAL BY FINARITRA © 2026", 12f)
    )

    scroll.addView(layout)
    root.addView(
        scroll,
        LinearLayout.LayoutParams(-1, -1)
    )

    setContentView(root)

    updateStats()
}

private fun updateStats() {
    tasksText.text =
        "Tâches terminées : ${BotCounter.completedTasks}"

    rewardsText.text =
        "Gains : ${String.format("%.6f", BotCounter.totalRewards)} USD"
}

private fun refreshServices() {
    apiStatus.text = "● CONNEXION..."
    apiStatus.setTextColor(orange)

    scope.launch {
        val result = ApiManager.refreshTasks()

        result.onSuccess { services ->
            apiStatus.text = "● CONNECTÉ"
            apiStatus.setTextColor(green)

            servicesText.text =
                "Services disponibles : ${services.size}"

            Toast.makeText(
                this@MainActivity,
                "Connexion réussie !",
                Toast.LENGTH_SHORT
            ).show()
        }

        result.onFailure { error ->
            apiStatus.text = "● ERREUR API"
            apiStatus.setTextColor(red)

            Toast.makeText(
                this@MainActivity,
                error.message ?: "Erreur inconnue",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}

private fun openUrl(url: String) {
    startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(url))
    )
}

override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
}

}
