package com.turboabonnes.app

import android.content.Context
import android.content.SharedPreferences

fun openBotPrefs(context: Context): SharedPreferences =
    context.getSharedPreferences(TurboAbonnesAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
