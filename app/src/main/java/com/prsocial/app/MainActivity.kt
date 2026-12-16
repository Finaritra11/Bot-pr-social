package com.prsocial.app

import android.app.Activity
import kotlinx.coroutines.cancel
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : Activity() {

private lateinit var status: TextView
private lateinit var counter: TextView

private val scope = CoroutineScope(Dispatchers.Main)

override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val layout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(25, 35, 25, 25)
        setBackgroundColor(Color.rgb(15, 20, 35))
    }

    fun addText(text: String, size: Float): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(5, 15, 5, 15)
            layout.addView(this)
        }
    }

    fun addButton(text: String, action: () -> Unit) {
        layout.addView(Button(this).apply {
            this.text = text
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-1, 60).apply {
            setMargins(0, 8, 0, 8)
        })
    }

    addText("BOT PR SOCIAL", 27f)
    addText("BY FINARITRA", 17f)

    status = addText("BOT EN ATTENTE", 16f)
    counter = addText("Services : 0", 17f)

    addButton("ACTIVER ACCESSIBILITÉ") {
        startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        )
    }

    addButton("OUVRIR PR SOCIAL") {
        openUrl("https://pr.social")
    }

    addButton("OUVRIR INSTAGRAM") {
        openUrl("https://www.instagram.com/")
    }

    addButton("TESTER CONNEXION API") {
        refreshServices()
    }

    addButton("ACTUALISER") {
        refreshServices()
    }

    addButton("CONFIRMER UNE TÂCHE") {
        Toast.makeText(
            this,
            "Aucune tâche individuelle à confirmer.",
            Toast.LENGTH_LONG
        ).show()
    }

    addText("BOT PR SOCIAL BY FINARITRA © 2026", 12f)

    setContentView(layout)
}

private fun refreshServices() {
    status.text = "CONNEXION EN COURS..."

    scope.launch {
        val result = ApiManager.refreshTasks()

        result.onSuccess { tasks ->
            status.text = "CONNEXION RÉUSSIE"

            counter.text = buildString {
                append("Services : ${tasks.size}\n")

                tasks.forEach {
                    append("${it.name} : ${it.reward}\n")
                }
            }
        }

        result.onFailure { error ->
            status.text = "ERREUR API"
            counter.text = error.message ?: "Erreur inconnue"
        }
    }
}

private fun openUrl(url: String) {
    startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(url))
    )
}

override fun onDestroy() {
    super.onDestroy()
    scope.coroutineContext.cancel()
}

}
