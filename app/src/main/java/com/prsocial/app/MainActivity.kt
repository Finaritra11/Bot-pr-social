package com.prsocial.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import android.view.ViewGroup
import android.graphics.Typeface
import android.content.Intent
import android.net.Uri

class MainActivity : Activity() {

    private val apiUrl = "https://api.pr.social/api/v1"

    private lateinit var status: TextView
    private lateinit var tasks: TextView
    private var completed = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(25, 35, 25, 25)
        layout.gravity = Gravity.CENTER_HORIZONTAL
        layout.setBackgroundColor(Color.rgb(12, 15, 30))

        fun title(text: String, size: Float): TextView {
            return TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
            }
        }

        val header = title("BOT PR SOCIAL", 28f)
        layout.addView(header)

        val subtitle = title("BY FINARITRA", 15f)
        subtitle.setTextColor(Color.rgb(0, 220, 180))
        layout.addView(subtitle)

        val separator = title("━━━━━━━━━━━━━━━━", 16f)
        layout.addView(separator)

        status = title("● CONNECTÉ À PR SOCIAL", 16f)
        status.setTextColor(Color.GREEN)
        layout.addView(status)

        val info = title("PLATEFORME INSTAGRAM", 18f)
        info.setPadding(0, 40, 0, 20)
        layout.addView(info)

        tasks = title("Tâches terminées : 0", 20f)
        tasks.setPadding(0, 20, 0, 30)
        layout.addView(tasks)

        fun button(text: String, action: () -> Unit) {
            val btn = Button(this)
            btn.text = text
            btn.textSize = 16f
            btn.setOnClickListener { action() }

            layout.addView(
                btn,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    60
                ).apply {
                    setMargins(0, 10, 0, 10)
                }
            )
        }

        button("🌐 OUVRIR PR SOCIAL") {
            openWebsite("https://pr.social")
        }

        button("📸 OUVRIR INSTAGRAM") {
            openWebsite("https://www.instagram.com/")
        }

        button("✓ CONFIRMER UNE TÂCHE") {
            completed++
            tasks.text = "Tâches terminées : $completed"
            Toast.makeText(
                this,
                "Tâche enregistrée localement",
                Toast.LENGTH_SHORT
            ).show()
        }

        button("🔄 ACTUALISER") {
            Toast.makeText(
                this,
                "Actualisation API à configurer",
                Toast.LENGTH_SHORT
            ).show()
        }

        val footer = title("BOT PR SOCIAL BY FINARITRA © 2026", 12f)
        footer.setPadding(0, 40, 0, 0)
        layout.addView(footer)

        setContentView(layout)
    }

    private fun openWebsite(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        startActivity(intent)
    }
}
