package com.prsocial.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class PrSocialAccessibilityService : AccessibilityService() {

    companion object {
        const val PREFS_NAME = "prsocial_bot_prefs"
        const val ACTION_LOG = "com.prsocial.app.ACTION_BOT_LOG"
        const val EXTRA_LOG_MSG = "extra_log_msg"
        const val CHROME_PACKAGE = "com.android.chrome"

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var isPaused: Boolean = false

        @Volatile
        var completedTasksCount: Int = 0

        @Volatile
        var instance: PrSocialAccessibilityService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var activeSessionId: Long = -1L
    private var lastActionTime = 0L
    private var lastWaitingLogTime = 0L
    private var lastHeartbeatLogTime = 0L
    private var lastClickedKey = ""
    private var lastClickedAt = 0L
    private var lastScreenSummary = "en attente"

    private var openedInstagramForCurrentTask = false
    private var followClickedOnCurrentProfile = false
    private var followClickedAt = 0L
    private var backTriggeredForCurrentProfile = false
    private var verifyAttemptsForTask = 0
    private var lastVerifyAttemptAt = 0L
    private var lastBackTime = 0L
    private var noActionSince = 0L

    private val forbiddenTexts = listOf(
        "le lien ne marche pas",
        "le lien ne fonctionne pas",
        "annuler la tâche",
        "annuler la tache",
        "link doesn't work",
        "link does not work"
    )

    private val unavailableTaskPhrases = listOf(
        "plus de place",
        "aucune place",
        "tâche indisponible",
        "tache indisponible",
        "tâche terminée",
        "tache terminee",
        "tâches terminées",
        "taches terminees",
        "no spots",
        "unavailable",
        "places : 0",
        "places: 0"
    )

    private val blockedPlatforms = listOf(
        "github",
        "tiktok",
        "youtube",
        "telegram",
        "twitter",
        "x.com",
        "facebook",
        "vk",
        "twitch",
        "discord",
        "spotify"
    )

    private val likeTaskKeywords = listOf(
        "j'aime",
        "j’aime",
        "like",
        "aimer",
        "coeur",
        "cœur"
    )

    private val exactFollowLabels = setOf(
        "suivre",
        "follow",
        "s'abonner",
        "s’abonner"
    )

    private val confirmedFollowedLabels = setOf(
        "suivi(e)",
        "suivi",
        "suivie",
        "abonné",
        "abonnée",
        "déjà abonné",
        "following",
        "requested",
        "demandé"
    )

    private val loopRunnable = object : Runnable {
        override fun run() {
            syncSessionState()
            val now = System.currentTimeMillis()
            if (isRunning && !isPaused) {
                if (now - lastHeartbeatLogTime >= 8000L) {
                    lastHeartbeatLogTime = now
                    publishLog("Lecture écran : $lastScreenSummary")
                }
                try {
                    readScreenAndAct(null)
                } catch (e: Exception) {
                    publishLog("Erreur lecture écran : ${e.message ?: "inconnue"}")
                }
            }
            handler.postDelayed(this, 500L)
        }
    }

    private fun resetTaskFlags() {
        openedInstagramForCurrentTask = false
        followClickedOnCurrentProfile = false
        followClickedAt = 0L
        backTriggeredForCurrentProfile = false
        verifyAttemptsForTask = 0
        lastVerifyAttemptAt = 0L
    }

    private fun isLikeTaskText(text: String): Boolean {
        val lower = text.lowercase()
        return likeTaskKeywords.any { lower.contains(it) }
    }

    private fun isTaskUnavailable(screenText: String): Boolean {
        val lower = screenText.lowercase()
        return unavailableTaskPhrases.any { lower.contains(it) }
    }

    private fun isInstagramFollowTaskText(text: String): Boolean {
        val lower = text.lowercase()
        if (blockedPlatforms.any { lower.contains(it) }) return false
        if (isLikeTaskText(lower)) return false
        if (lower.contains("places : 0") || lower.contains("places: 0")) return false
        val mentionsIg = lower.contains("instagram") || lower.contains("ig") || lower.contains("insta")
        if (!mentionsIg) return false
        return lower.contains("abonnement") ||
            lower.contains("abonner") ||
            lower.contains("suivre") ||
            lower.contains("follow")
    }

    private fun syncSessionState() {
        val prefs = openBotPrefs(this)
        val prefRunning = prefs.getBoolean("bot_running", false)
        val prefPaused = prefs.getBoolean("bot_paused", false)
        val sessionId = prefs.getLong("bot_session_id", 0L)

        if (!prefRunning) {
            if (isRunning || isPaused || lastActionTime != 0L) {
                isRunning = false
                isPaused = false
                resetInternalState()
                updateFloat("IG Bot · Arrêté", -1, -1, false)
            }
            return
        }

        if (sessionId != activeSessionId || !isRunning) {
            activeSessionId = sessionId
            isRunning = true
            resetInternalState()
            publishLog("Session #$sessionId active : lecture directe de l'écran.")
            updateFloat("Lecture écran...", -1, -1, false)
        }
        isPaused = prefPaused
    }

    private fun resetInternalState() {
        lastActionTime = 0L
        lastWaitingLogTime = 0L
        lastHeartbeatLogTime = 0L
        lastClickedKey = ""
        lastClickedAt = 0L
        lastScreenSummary = "en attente"
        noActionSince = 0L
        resetTaskFlags()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        activeSessionId = -1L
        syncSessionState()
        publishLog("Service prêt : priorité Vérifier après ouverture IG.")
        handler.removeCallbacks(loopRunnable)
        handler.postDelayed(loopRunnable, 500L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        instance = this
        syncSessionState()
    }

    private fun findBestRootWindow(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.childCount > 0) {
            return active
        }
        val windowList = try {
            windows
        } catch (_: Exception) {
            null
        }
        if (windowList != null) {
            for (win in windowList) {
                val root = win.root
                if (root != null && root.childCount > 0) {
                    val pkg = (root.packageName?.toString() ?: "").lowercase()
                    if (pkg != packageName.lowercase()) {
                        return root
                    }
                }
            }
            for (win in windowList) {
                val root = win.root
                if (root != null && root.childCount > 0) {
                    return root
                }
            }
        }
        return active
    }

    private fun bringChromeToFrontImmediately(): Boolean {
        return try {
            val launchIntent = packageManager.getLaunchIntentForPackage(CHROME_PACKAGE)
            if (launchIntent != null) {
                launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                startActivity(launchIntent)
                true
            } else {
                performGlobalAction(GLOBAL_ACTION_BACK)
                false
            }
        } catch (_: Exception) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            false
        }
    }

    private fun getStepDelayMs(speedMode: String, minDelaySec: Int, maxDelaySec: Int): Long {
        val baseMs = ((minDelaySec + maxDelaySec) / 2.0) * 1000.0
        val factor = when (speedMode) {
            "Prudent" -> 1.15
            "Normal" -> 0.80
            "Rapide" -> 0.50
            "Turbo" -> 0.30
            "Ultra Pro" -> 0.15
            else -> 0.80
        }
        return (baseMs * factor).toLong().coerceAtLeast(350L)
    }
    
    private fun readScreenAndAct(event: AccessibilityEvent?) {
        if (!isRunning || isPaused) return

        val prefs = openBotPrefs(this)
        val dailyLimit = prefs.getInt("daily_limit", 0)
        val minDelaySec = prefs.getInt("min_delay_sec", 2).coerceAtLeast(1)
        val maxDelaySec = prefs.getInt("max_delay_sec", 4).coerceAtLeast(minDelaySec)
        val longPauseEvery = prefs.getInt("long_pause_every", 40)
        val speedMode = prefs.getString("speed_mode", "Normal") ?: "Normal"

        if (dailyLimit > 0 && completedTasksCount >= dailyLimit) {
            isRunning = false
            prefs.edit().putBoolean("bot_running", false).commit()
            publishLog("Limite journalière atteinte ($dailyLimit).")
            updateFloat("Limite atteinte", -1, -1, false)
            return
        }

        if (longPauseEvery > 0 && completedTasksCount > 0 && completedTasksCount % longPauseEvery == 0) {
            completedTasksCount++
            isPaused = true
            prefs.edit().putBoolean("bot_paused", true).commit()
            clearStoredBotData(this, "pause longue après $longPauseEvery tâches")
            publishLog("Données effacées · Pause longue (45s)...")
            updateFloat("Pause longue 45s", -1, -1, false)
            handler.postDelayed({
                if (openBotPrefs(this).getBoolean("bot_running", false)) {
                    isRunning = true
                    isPaused = false
                    openBotPrefs(this).edit().putBoolean("bot_paused", false).commit()
                    resetInternalState()
                    publishLog("Reprise de la boucle.")
                    updateFloat("Lecture écran...", -1, -1, false)
                }
            }, 45_000L)
            return
        }

        val delayMs = getStepDelayMs(speedMode, minDelaySec, maxDelaySec)
        val now = System.currentTimeMillis()
        if (lastActionTime > 0L && (now - lastActionTime) < delayMs) return

        val root = findBestRootWindow() ?: return
        val pkg = (event?.packageName?.toString() ?: root.packageName?.toString() ?: "").lowercase()
        val isOnInstagramApp = pkg.contains("instagram")
        val allTexts = collectAllTexts(root)
        val screenText = allTexts.joinToString(" ").lowercase()

        // 1. Dans l'application Instagram : cliquer Suivre puis revenir vers Chrome
        if (isOnInstagramApp) {
            noActionSince = 0L
            lastScreenSummary = "Instagram"
            openedInstagramForCurrentTask = true

            if (!followClickedOnCurrentProfile) {
                val followBtn = findExactFollowButton(root)
                if (followBtn != null) {
                    val label = getNodeText(followBtn)
                    val key = "ig_follow_${label.lowercase()}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        followClickedOnCurrentProfile = true
                        followClickedAt = now
                        clickNode(followBtn, "IG · $label")
                        publishLog("Écran IG : '$label' détecté -> clic.")
                    }
                    return
                }
                if (hasConfirmedFollowedState(allTexts)) {
                    followClickedOnCurrentProfile = true
                    followClickedAt = now
                    publishLog("Écran IG : déjà suivi -> retour Chrome.")
                } else {
                    if (followClickedAt == 0L) followClickedAt = now
                    if ((now - followClickedAt) >= 4500L) {
                        backTriggeredForCurrentProfile = true
                        followClickedOnCurrentProfile = false
                        lastActionTime = now
                        updateFloat("Retour Chrome", -1, -1, false)
                        publishLog("Écran IG : bouton Suivre absent -> retour Chrome.")
                        bringChromeToFrontImmediately()
                    } else {
                        logWaiting(now, "Écran IG : recherche du bouton 'Suivre'...")
                    }
                    return
                }
            }

            if (!backTriggeredForCurrentProfile) {
                val confirmed = hasConfirmedFollowedState(allTexts)
                val elapsed = (now - followClickedAt) >= 900L
                if (confirmed || elapsed) {
                    backTriggeredForCurrentProfile = true
                    followClickedOnCurrentProfile = false
                    lastActionTime = now
                    updateFloat("Retour Chrome", -1, -1, false)
                    publishLog("Écran IG : retour vers Chrome.")
                    bringChromeToFrontImmediately()
                }
            }
            return
        }

        followClickedOnCurrentProfile = false
        backTriggeredForCurrentProfile = false

        // 2. Tâche sans place ou indisponible
        if (isTaskUnavailable(screenText)) {
            noActionSince = 0L
            lastScreenSummary = "Sans place / indisponible"
            val nextNode = findNodeByKeywords(root, listOf("tâche suivante", "tache suivante", "next task"))
            if (nextNode != null && !isForbidden(getNodeText(nextNode))) {
                val key = "unavail_next"
                if (canClick(key, now)) {
                    lastActionTime = now
                    markClick(key, now)
                    resetTaskFlags()
                    clickNode(nextNode, "Tâche suivante")
                    publishLog("Écran : tâche sans place -> clic 'Tâche suivante'.")
                }
                return
            }
            val taskNode = findInstagramFollowTaskNode(root)
            if (taskNode != null && !isForbidden(getNodeText(taskNode))) {
                val label = getNodeText(taskNode)
                val key = "unavail_pick_${label.lowercase()}"
                if (canClick(key, now)) {
                    lastActionTime = now
                    markClick(key, now)
                    resetTaskFlags()
                    clickNode(taskNode, "Suivi IG")
                    publishLog("Écran : sélection abonnement IG '$label'.")
                }
                return
            }
            updateFloat("Aucune place IG", -1, -1, false)
            logWaiting(now, "Écran : tâche sans place ou indisponible.")
            return
        }

        val verifyNode = findNodeByKeywords(
            root,
            listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier", "verify")
        )
        val linkNode = findInstagramLinkOnlyNode(root)

        // 3. Priorité à "Vérifier" si Instagram a déjà été ouvert pour cette tâche
        if (openedInstagramForCurrentTask && verifyNode != null && !isForbidden(getNodeText(verifyNode))) {
            noActionSince = 0L
            lastScreenSummary = "Vérifier"
            if (verifyAttemptsForTask >= 3) {
                val nextNode = findNodeByKeywords(root, listOf("tâche suivante", "tache suivante", "next task"))
                if (nextNode != null && !isForbidden(getNodeText(nextNode))) {
                    val key = "verify_skip_next"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        resetTaskFlags()
                        clickNode(nextNode, "Tâche suivante")
                        publishLog("Écran : vérifications épuisées -> 'Tâche suivante'.")
                    }
                    return
                }
            }
            if ((now - lastVerifyAttemptAt) >= 2200L) {
                val key = "screen_verify_${verifyAttemptsForTask}"
                if (canClick(key, now)) {
                    lastActionTime = now
                    lastVerifyAttemptAt = now
                    verifyAttemptsForTask++
                    markClick(key, now)
                    completedTasksCount++
                    openBotPrefs(this).edit().putInt("completed_tasks_count", completedTasksCount).commit()
                    clickNode(verifyNode, "Vérifier (#$completedTasksCount)")
                    publishLog("Écran : 'Vérifier' affiché -> clic (#$completedTasksCount, essai $verifyAttemptsForTask).")
                }
            }
            return
        }

        // 4. Bouton "Commencer" (en ignorant les tâches J'aime et les décomptes)
        val startNode = findNodeByKeywords(root, listOf("commencer", "start"))
        if (startNode != null && !isForbidden(getNodeText(startNode))) {
            noActionSince = 0L
            if (isLikeTaskText(screenText)) {
                lastScreenSummary = "Tâche J'aime ignorée"
                publishLog("Écran : tâche J'aime détectée -> ignorée.")
                return
            }
            val rawLabel = getNodeText(startNode).lowercase()
            val isCountingDown = rawLabel.contains("dans ") || Regex("""\bdans\s*\d+\s*s?\b""").containsMatchIn(rawLabel)
            if (isCountingDown) {
                lastScreenSummary = "Décompte"
                updateFloat("Patientez...", -1, -1, false)
                return
            }
            lastScreenSummary = "Commencer"
            val key = "screen_start"
            if (canClick(key, now)) {
                lastActionTime = now
                markClick(key, now)
                resetTaskFlags()
                clickNode(startNode, "Commencer")
                publishLog("Écran : 'Commencer' affiché -> clic.")
            }
            return
        }

        // 5. Lien Instagram (si pas encore ouvert pour cette tâche)
        if (!openedInstagramForCurrentTask && linkNode != null) {
            noActionSince = 0L
            lastScreenSummary = "Lien IG"
            val key = "screen_ig_link"
            if (canClick(key, now)) {
                lastActionTime = now
                markClick(key, now)
                openedInstagramForCurrentTask = true
                clickLinkLeftZone(linkNode, "Lien Instagram")
                publishLog("Écran : lien Instagram affiché -> clic.")
            }
            return
        }

        // 6. Bouton "Vérifier" si aucun lien IG n'est affiché
        if (verifyNode != null && !isForbidden(getNodeText(verifyNode)) && linkNode == null) {
            noActionSince = 0L
            lastScreenSummary = "Vérifier"
            if ((now - lastVerifyAttemptAt) >= 2200L) {
                val key = "screen_verify_direct"
                if (canClick(key, now)) {
                    lastActionTime = now
                    lastVerifyAttemptAt = now
                    verifyAttemptsForTask++
                    markClick(key, now)
                    completedTasksCount++
                    openBotPrefs(this).edit().putInt("completed_tasks_count", completedTasksCount).commit()
                    clickNode(verifyNode, "Vérifier (#$completedTasksCount)")
                    publishLog("Écran : 'Vérifier' affiché -> clic (#$completedTasksCount).")
                }
            }
            return
        }

        // 7. Bouton "Tâche suivante"
        val nextNode = findNodeByKeywords(root, listOf("tâche suivante", "tache suivante", "next task"))
        if (nextNode != null && !isForbidden(getNodeText(nextNode))) {
            noActionSince = 0L
            lastScreenSummary = "Tâche suivante"
            val key = "screen_next"
            if (canClick(key, now)) {
                lastActionTime = now
                markClick(key, now)
                resetTaskFlags()
                clickNode(nextNode, "Tâche suivante")
                publishLog("Écran : 'Tâche suivante' affiché -> clic.")
            }
            return
        }

        // 8. Sélection d'une tâche Abonnement Instagram (en ignorant les J'aime)
        lastScreenSummary = "Liste tâches"
        val taskNode = findInstagramFollowTaskNode(root)
        if (taskNode != null && !isForbidden(getNodeText(taskNode))) {
            noActionSince = 0L
            val label = getNodeText(taskNode)
            val key = "screen_task_${label.lowercase()}"
            if (canClick(key, now)) {
                lastActionTime = now
                markClick(key, now)
                resetTaskFlags()
                clickNode(taskNode, "Abonnement IG")
                publishLog("Écran : tâche abonnement IG '$label' détectée -> clic.")
            }
            return
        }

        // 9. Retour arrière si l'écran reste sans action exploitable
        if (noActionSince == 0L) {
            noActionSince = now
        } else if ((now - noActionSince) >= 5000L && (now - lastBackTime) >= 6000L) {
            lastBackTime = now
            lastActionTime = now
            noActionSince = now
            updateFloat("Retour arrière", -1, -1, false)
            publishLog("Écran sans action -> retour arrière.")
            performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }

        updateFloat("Recherche suivi IG...", -1, -1, false)
        logWaiting(now, "Écran : aucune tâche abonnement IG visible.")
    }
    
    private fun findExactFollowButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val raw = getNodeText(node).trim().lowercase()
            if (raw in exactFollowLabels && !isForbidden(raw)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && hasClickableInHierarchy(node)) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun hasConfirmedFollowedState(texts: List<String>): Boolean {
        return texts.any { raw ->
            raw.trim().lowercase() in confirmedFollowedLabels
        }
    }

    private fun hasClickableInHierarchy(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) return true
            current = current.parent
        }
        return false
    }

    private fun logWaiting(now: Long, message: String) {
        if (now - lastWaitingLogTime > 7000L) {
            lastWaitingLogTime = now
            publishLog(message)
        }
    }

    private fun canClick(key: String, now: Long): Boolean {
        return key != lastClickedKey || (now - lastClickedAt) > 1100L
    }

    private fun markClick(key: String, now: Long) {
        lastClickedKey = key
        lastClickedAt = now
    }

    private fun findInstagramFollowTaskNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node)
            if (isInstagramFollowTaskText(text)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findInstagramLinkOnlyNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node).lowercase()
            if (text.isNotEmpty() && !isForbidden(text) && !text.contains("↗")) {
                if (text.contains("instagram.com") || text.contains("www.instagram") || text.contains("http")) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty) {
                        return node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun clickLinkLeftZone(node: AccessibilityNodeInfo, label: String) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val x = (rect.left + (rect.width() * 0.35f)).toInt().coerceAtLeast(rect.left + 12)
        val y = rect.centerY()
        updateFloat(label, x, y, true)
        if (x > 0 && y > 0) {
            tapAt(x.toFloat(), y.toFloat())
        }
        performClickOnHierarchy(node)
    }

    private fun clickNode(node: AccessibilityNodeInfo, label: String) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val x = rect.centerX()
        val y = rect.centerY()
        updateFloat(label, x, y, true)
        performClickOnHierarchy(node)
        if (x > 0 && y > 0) {
            tapAt(x.toFloat(), y.toFloat())
        }
    }

    private fun performClickOnHierarchy(node: AccessibilityNodeInfo) {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            current = current.parent
        }
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun updateFloat(text: String, x: Int, y: Int, showCursor: Boolean) {
        val intent = Intent(FloatingOverlayService.ACTION_UPDATE_FLOAT).apply {
            setPackage(packageName)
            putExtra(FloatingOverlayService.EXTRA_FLOAT_TEXT, text)
            putExtra(FloatingOverlayService.EXTRA_CURSOR_X, x)
            putExtra(FloatingOverlayService.EXTRA_CURSOR_Y, y)
            putExtra(FloatingOverlayService.EXTRA_SHOW_CURSOR, showCursor)
        }
        sendBroadcast(intent)
    }

    private fun isForbidden(text: String): Boolean {
        val lower = text.trim().lowercase()
        return forbiddenTexts.any { lower.contains(it) }
    }

    private fun getNodeText(node: AccessibilityNodeInfo): String {
        return (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
    }

    private fun findNodeByKeywords(
        root: AccessibilityNodeInfo,
        keywords: List<String>
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val label = getNodeText(node).lowercase()
            if (label.isNotEmpty() && !isForbidden(label)) {
                if (keywords.any { kw -> label == kw || label.contains(kw) }) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty) {
                        return node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun collectAllTexts(root: AccessibilityNodeInfo): List<String> {
        val result = mutableListOf<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val t = getNodeText(node)
            if (t.isNotEmpty()) {
                result.add(t)
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return result
    }

    private fun publishLog(message: String) {
        BotLogStore.add(message)
        val intent = Intent(ACTION_LOG).apply {
            setPackage(packageName)
            putExtra(EXTRA_LOG_MSG, message)
        }
        sendBroadcast(intent)
    }

    override fun onInterrupt() {
        publishLog("Service interrompu.")
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        handler.removeCallbacks(loopRunnable)
        super.onDestroy()
    }
}
