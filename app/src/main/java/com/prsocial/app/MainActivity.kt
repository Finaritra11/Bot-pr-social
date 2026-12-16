package com.prsocial.app

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.graphics.Color
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var counter: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(25, 35, 25, 25)
            setBackgroundColor(Color.rgb(15, 20, 35))
        }

        fun addText(text: String, size: Float): TextView {
            val view = TextView(this)
            view.text = text
            view.textSize = size
            view.setTextColor(Color.WHITE)
            view.gravity = Gravity.CENTER
            view.setPadding(5, 15, 5, 15)
            layout.addView(view)
            return view
        }

        fun addButton(text: String, action: () -> Unit) {
            val button = Button(this)
            button.text = text
            button.setOnClickListener { action() }

            layout.addView(
                button,
                LinearLayout.LayoutParams(
                    -1, 60
                ).apply {
                    setMargins(0, 8, 0, 8)
                }
            )
        }

        addText("BOT PR SOCIAL", 27f)
        addText("BY FINARITRA", 17f)

        status = addText("BOT EN ATTENTE", 16f)

        counter = addText("Tâches : 0 | Gains : 0.00000", 17f)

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
            status.text = "TEST DE CONNEXION..."
            Thread {
                val result = ApiManager.checkConnection()

                runOnUiThread {
                    status.text = result
                }
            }.start()
        }

        addButton("CONFIRMER UNE TÂCHE") {
            Toast.makeText(
                this,
                "Confirme d'abord l'action réellement effectuée.",
                Toast.LENGTH_LONG
            ).show()
        }

        addButton("ACTUALISER") {
            status.text = "Actualisation à configurer"
        }

        addText("BOT PR SOCIAL BY FINARITRA © 2026", 12f)

        setContentView(layout)
    }

    private fun openUrl(url: String) {
        startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        )
    }
}
