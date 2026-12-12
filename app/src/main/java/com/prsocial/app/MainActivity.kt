<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="#0F1115"
    android:orientation="vertical">

    <!-- Barre supérieure de contrôle -->
    <LinearLayout
        android:id="@+id/topControlBar"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:background="#161920"
        android:orientation="vertical"
        android:padding="10dp">

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:gravity="center_vertical"
            android:orientation="horizontal">

            <EditText
                android:id="@+id/etSiteUrl"
                android:layout_width="0dp"
                android:layout_height="42dp"
                android:layout_marginEnd="6dp"
                android:layout_weight="1"
                android:background="#0F1115"
                android:hint="https://pr.social"
                android:inputType="textUri"
                android:paddingHorizontal="10dp"
                android:text="https://pr.social"
                android:textColor="#FFFFFF"
                android:textColorHint="#6B7280"
                android:textSize="13sp" />

            <Button
                android:id="@+id/btnLoadSite"
                android:layout_width="wrap_content"
                android:layout_height="42dp"
                android:backgroundTint="#2563EB"
                android:text="Charger"
                android:textColor="#FFFFFF"
                android:textSize="12sp" />
        </LinearLayout>

        <EditText
            android:id="@+id/etProfileLink"
            android:layout_width="match_parent"
            android:layout_height="42dp"
            android:layout_marginTop="8dp"
            android:background="#0F1115"
            android:hint="Lien ou @nom du profil (ex: https://instagram.com/mon_compte)"
            android:inputType="textNoSuggestions"
            android:paddingHorizontal="10dp"
            android:textColor="#FFFFFF"
            android:textColorHint="#6B7280"
            android:textSize="13sp" />

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="8dp"
            android:orientation="horizontal">

            <Button
                android:id="@+id/btnStartAuto"
                android:layout_width="0dp"
                android:layout_height="44dp"
                android:layout_marginEnd="6dp"
                android:layout_weight="1"
                android:backgroundTint="#16A34A"
                android:text="AUTO ON"
                android:textColor="#FFFFFF"
                android:textStyle="bold" />

            <Button
                android:id="@+id/btnStopAuto"
                android:layout_width="0dp"
                android:layout_height="44dp"
                android:layout_marginStart="6dp"
                android:layout_weight="1"
                android:backgroundTint="#DC2626"
                android:text="AUTO OFF"
                android:textColor="#FFFFFF"
                android:textStyle="bold" />
        </LinearLayout>

        <TextView
            android:id="@+id/tvAutoStatus"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="6dp"
            android:text="Auto prêt · Connecte-toi sur le site puis appuie sur AUTO ON"
            android:textColor="#9CA3AF"
            android:textSize="12sp" />
    </LinearLayout>

    <!-- WebView principale PR.SOCIAL -->
    <WebView
        android:id="@+id/webViewSite"
        android:layout_width="match_parent"
        android:layout_height="0dp"
        android:layout_weight="1" />

    <!-- Barre de navigation inférieure -->
    <com.google.android.material.bottomnavigation.BottomNavigationView
        android:id="@+id/bottomNav"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:background="#14171D"
        app:itemIconTint="#9CA3AF"
        app:itemTextColor="#9CA3AF"
        app:labelVisibilityMode="labeled" />

</LinearLayout>
orderId: String, username: String, reward: Double) {
        BotState.statusText = "Vérification #$orderId..."
        val checkEndpoint = "/check?order_id=${ApiClient.encode(orderId)}&account_identity=${ApiClient.encode(username)}"
        val checkRes = ApiClient.get(checkEndpoint)

        checkRes.onSuccess { json ->
            val status = json.optString("status", "ok")
            BotState.completedTasks += 1
            if (reward > 0.0) {
                BotState.earnedUsd += reward
            }
            appendLog("Tâche #$orderId vérifiée ($status) · Total: ${BotState.completedTasks}")
        }.onFailure { err ->
            appendLog("Échec vérification #$orderId : ${err.message}")
        }
    }

    private fun openTargetUrl(sns: String, url: String) {
        val packageNameForSns = when (sns.lowercase(Locale.ROOT)) {
            "instagram" -> "com.instagram.android"
            "tiktok" -> "com.zhiliaoapp.musically"
            "facebook" -> "com.facebook.katana"
            "telegram" -> "org.telegram.messenger"
            "youtube" -> "com.google.android.youtube"
            else -> null
        }

        try {
            val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                if (packageNameForSns != null) {
                    setPackage(packageNameForSns)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(appIntent)
        } catch (_: Exception) {
            try {
                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(webIntent)
            } catch (e: Exception) {
                appendLog("Impossible d'ouvrir le lien : ${e.message}")
            }
        }
    }

    private suspend fun countdownWait(seconds: Int, label: String) {
        for (sec in seconds downTo 1) {
            if (!BotState.isRunning) break
            while (BotState.isPaused && BotState.isRunning) {
                BotState.secondsRemaining = 0
                delay(500L)
            }
            BotState.statusText = label
            BotState.secondsRemaining = sec
            delay(1000L)
        }
        BotState.secondsRemaining = 0
    }

    private fun stopAutomation(reason: String) {
        automationJob?.cancel()
        automationJob = null
        BotState.isRunning = false
        BotState.isPaused = false
        BotState.secondsRemaining = 0
        BotState.statusText = reason
        appendLog(reason)
    }

    private fun appendLog(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        binding.tvLogs.append("[$time] $message\n")
        binding.scrollLogs.post {
            binding.scrollLogs.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun setupBottomNavigation() {
        val nav = binding.bottomNav
        nav.menu.clear()
        nav.menu.add(Menu.NONE, 1, 1, "Accueil")
        nav.menu.add(Menu.NONE, 2, 2, "Tâches")
        nav.menu.add(Menu.NONE, 3, 3, "Mes tâches")
        nav.menu.add(Menu.NONE, 4, 4, "Portefeuille")
        nav.menu.add(Menu.NONE, 5, 5, "Plus")
        nav.selectedItemId = 2
    }

    private fun checkOverlayPermissionAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            startService(Intent(this, FloatingOverlayService::class.java))
        }
    }

    override fun onDestroy() {
        stopAutomation("Application fermée")
        super.onDestroy()
    }
}
