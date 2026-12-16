package com.prsocial.app

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

class PrSocialAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()

        Toast.makeText(
            this,
            "PR SOCIAL BOT ACTIVÉ",
            Toast.LENGTH_LONG
        ).show()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val packageName = event.packageName?.toString() ?: return

        if (packageName == "com.instagram.android") {
            if (event.eventType ==
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            ) {
                // Instagram ouvert : attente de l'action utilisateur.
            }
        }
    }

    override fun onInterrupt() {
        // Interruption du service.
    }
}
