package com.prsocial.app

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

class PrSocialAccessibilityService : AccessibilityService() {

private var lastPackageName = ""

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

        if (lastPackageName != packageName) {
            lastPackageName = packageName

            android.util.Log.d(
                "PR_SOCIAL",
                "Instagram détecté"
            )
        }

        when (event.eventType) {

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                android.util.Log.d(
                    "PR_SOCIAL",
                    "Écran Instagram changé"
                )
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                android.util.Log.d(
                    "PR_SOCIAL",
                    "Contenu Instagram actualisé"
                )
            }
        }

    } else {
        lastPackageName = ""
    }
}

override fun onInterrupt() {
    lastPackageName = ""
}

}
