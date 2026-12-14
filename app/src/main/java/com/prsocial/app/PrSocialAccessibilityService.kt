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
import kotlin.random.Random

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

    private enum class StepState {
        SELECT_TASK,
        CLICK_START,
        CLICK_IG_LINK,
        PERFORM_IG_ACTION_AND_BACK,
        CLICK_VERIFY,
        CLICK_NEXT_TASK
    }

    private enum class IgTaskKind {
        FOLLOW,
        LIKE
    }

    private val handler = Handler(Looper.getMainLooper())
    private var activeSessionId: Long = -1L
    private var currentStep = StepState.SELECT_TASK
    private var currentTaskKind = IgTaskKind.FOLLOW
    private var lastActionTime = 0L
    private var lastWaitingLogTime = 0L
    private var lastHeartbeatLogTime = 0L
    private var lastClickedKey = ""
    private var lastClickedAt = 0L

    private var actionClickedOnCurrentTarget = false
    private var actionClickedAt = 0L
    private var backTriggeredForCurrentTarget = false

    private val forbiddenTexts = listOf(
        "le lien ne marche pas",
        "le lien ne fonctionne pas",
        "annuler la tâche",
        "annuler la tache",
        "link doesn't work",
        "link does not work"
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

    private val exactLikeLabels = setOf(
        "j'aime",
        "j’aime",
        "aime",
        "like",
        "aimer"
    )

    private val confirmedLikedLabels = setOf(
        "je n'aime plus",
        "je n’aime plus",
        "unlike",
        "liked",
        "aimé"
    )

    private val loopRunnable = object : Runnable {
        override fun run() {
            syncSessionState()
            val now = System.currentTimeMillis()
            if (isRunning && !isPaused) {
                if (now - lastHeartbeatLogTime >= 8000L) {
                    lastHeartbeatLogTime = now
                    publishLog("Boucle active (${currentStep.name} / ${currentTaskKind.name})...")
                }
                try {
                    executeStrictStep(null)
                } catch (e: Exception) {
                    publishLog("Erreur boucle : ${e.message ?: "inconnue"}")
                }
            }
            handler.postDelayed(this, 1000L)
        }
    }

    private fun syncSessionState() {
        val prefs = openBotPrefs(this)
        val prefRunning = prefs.getBoolean("bot_running", false)
        val prefPaused = prefs.getBoolean("bot_paused", false)
        val sessionId = prefs.getLong("bot_session_id", 0L)

        if (!prefRunning) {
            if (isRunning || isPaused || currentStep != StepState.SELECT_TASK || lastActionTime != 0L) {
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
            publishLog("Session #$sessionId active : recherche tâche IG (Abonnement / J'aime)...")
            updateFloat("Recherche tâche IG...", -1, -1, false)
        }
        isPaused = prefPaused
    }

    private fun resetInternalState() {
        currentStep = StepState.SELECT_TASK
        currentTaskKind = IgTaskKind.FOLLOW
        lastActionTime = 0L
        lastWaitingLogTime = 0L
        lastHeartbeatLogTime = 0L
        lastClickedKey = ""
        lastClickedAt = 0L
        actionClickedOnCurrentTarget = false
        actionClickedAt = 0L
        backTriggeredForCurrentTarget = false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        activeSessionId = -1L
        syncSessionState()
        publishLog("Service prêt · Boucle Instagram (Abonnement + J'aime) activée.")
        handler.removeCallbacks(loopRunnable)
        handler.postDelayed(loopRunnable, 1000L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        instance = this
        syncSessionState()
        if (!isRunning || isPaused) return
        executeStrictStep(event)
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

    private fun detectTaskKindFromText(text: String): IgTaskKind? {
        val lower = text.lowercase()
        if (blockedPlatforms.any { lower.contains(it) }) return null
        val mentionsIg = lower.contains("instagram") || lower.contains("ig") || lower.contains("insta")
        if (!mentionsIg) return null

        val isLike = lower.contains("j'aime") ||
            lower.contains("j’aime") ||
            lower.contains("like") ||
            lower.contains("aimer") ||
            lower.contains("coeur") ||
            lower.contains("cœur")
        if (isLike) return IgTaskKind.LIKE

        val isFollow = lower.contains("abonnement") ||
            lower.contains("abonner") ||
            lower.contains("suivre") ||
            lower.contains("follow")
        if (isFollow) return IgTaskKind.FOLLOW

        return null
    }

    private fun executeStrictStep(event: AccessibilityEvent?) {
        if (!isRunning || isPaused) return

        val prefs = openBotPrefs(this)
        val dailyLimit = prefs.getInt("daily_limit", 0)
        val minDelaySec = prefs.getInt("min_delay_sec", 3).coerceAtLeast(1)
        val maxDelaySec = prefs.getInt("max_delay_sec", 6).coerceAtLeast(minDelaySec)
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
            publishLog("Pause longue (45s) après $longPauseEvery tâches...")
            updateFloat("Pause longue 45s", -1, -1, false)
            handler.postDelayed({
                if (isRunning && openBotPrefs(this).getBoolean("bot_running", false)) {
                    isPaused = false
                    openBotPrefs(this).edit().putBoolean("bot_paused", false).commit()
                    lastActionTime = 0L
                    lastWaitingLogTime = 0L
                    publishLog("Reprise de la boucle.")
                    updateFloat("Recherche tâche IG...", -1, -1, false)
                }
            }, 45_000L)
            return
        }

        val speedFactor = when (speedMode) {
            "Prudent" -> 1.5
            "Normal" -> 1.0
            "Rapide" -> 0.75
            "Turbo" -> 0.55
            "Ultra Pro" -> 0.4
            else -> 1.0
        }

        val delayMs = ((Random.nextInt(minDelaySec, maxDelaySec + 1) * 1000L) * speedFactor)
            .toLong()
            .coerceAtLeast(1000L)

        val now = System.currentTimeMillis()
        if (lastActionTime > 0L && (now - lastActionTime) < delayMs) return

        val root = findBestRootWindow()
        if (root == null) {
            if (currentStep == StepState.SELECT_TASK) {
                updateFloat("Recherche tâche IG...", -1, -1, false)
                logWaiting(now, "Étape 1/6 : en attente d'une tâche Instagram...")
            }
            return
        }

        val pkg = (event?.packageName?.toString() ?: root.packageName?.toString() ?: "").lowercase()
        val isOnInstagramApp = pkg.contains("instagram")
        val allTexts = collectAllTexts(root)
        val screenText = allTexts.joinToString(" ").lowercase()

        detectTaskKindFromText(screenText)?.let { detected ->
            if (!isOnInstagramApp) {
                currentTaskKind = detected
            }
        }

        if (!isOnInstagramApp) {
            if (currentStep == StepState.PERFORM_IG_ACTION_AND_BACK && backTriggeredForCurrentTarget) {
                currentStep = StepState.CLICK_VERIFY
                actionClickedOnCurrentTarget = false
                backTriggeredForCurrentTarget = false
            } else if (hasNode(root, listOf("tâche suivante", "tache suivante", "next task"))) {
                currentStep = StepState.CLICK_NEXT_TASK
            } else if (currentStep == StepState.SELECT_TASK && hasNode(root, listOf("commencer", "start"))) {
                currentStep = StepState.CLICK_START
            } else if (currentStep == StepState.CLICK_START && screenText.contains("en cours") && screenText.contains("instagram")) {
                currentStep = StepState.CLICK_IG_LINK
            }
        }

        when (currentStep) {
            StepState.SELECT_TASK -> {
                if (isOnInstagramApp) return
                val foundTask = findInstagramTaskNode(root)
                if (foundTask != null && !isForbidden(getNodeText(foundTask.first))) {
                    val (taskNode, kind) = foundTask
                    currentTaskKind = kind
                    val label = getNodeText(taskNode)
                    val kindLabel = if (kind == IgTaskKind.LIKE) "J'aime" else "Abonnement"
                    val key = "1_task_${kind.name}_${label.lowercase()}"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        clickNode(taskNode, "1/6 Tâche IG ($kindLabel)")
                        publishLog("Étape 1/6 : tâche IG [$kindLabel] sélectionnée '$label'.")
                        currentStep = StepState.CLICK_START
                    }
                } else {
                    updateFloat("Recherche tâche IG...", -1, -1, false)
                    logWaiting(now, "Étape 1/6 : en attente d'une tâche Instagram...")
                }
            }

            StepState.CLICK_START -> {
                if (isOnInstagramApp) return
                val startNode = findNodeByKeywords(root, listOf("commencer", "start"))
                if (startNode != null && !isForbidden(getNodeText(startNode))) {
                    val rawLabel = getNodeText(startNode).lowercase()
                    val isCountingDown = rawLabel.contains("dans ") || Regex("""\bdans\s*\d+\s*s?\b""").containsMatchIn(rawLabel)
                    if (isCountingDown) {
                        return
                    }
                    val key = "2_start"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        clickNode(startNode, "2/6 Commencer")
                        publishLog("Étape 2/6 : clic sur 'Commencer'.")
                        currentStep = StepState.CLICK_IG_LINK
                    }
                } else {
                    logWaiting(now, "Étape 2/6 : attente du bouton 'Commencer'...")
                }
            }
            
            StepState.CLICK_IG_LINK -> {
                if (isOnInstagramApp) {
                    currentStep = StepState.PERFORM_IG_ACTION_AND_BACK
                    return
                }
                val linkNode = findInstagramLinkOnlyNode(root)
                val key = "3_ig_link"
                if (canClick(key, now)) {
                    lastActionTime = now
                    markClick(key, now)
                    actionClickedOnCurrentTarget = false
                    backTriggeredForCurrentTarget = false
                    if (linkNode != null) {
                        clickLinkLeftZone(linkNode, "3/6 Lien Instagram")
                    } else {
                        val r = Rect()
                        root.getBoundsInScreen(r)
                        val x = (r.width() * 0.34f).toInt().coerceAtLeast(80)
                        val y = computeLinkBoxY(root, r)
                        updateFloat("3/6 Lien Instagram", x, y, true)
                        tapAt(x.toFloat(), y.toFloat())
                    }
                    publishLog("Étape 3/6 : clic sur le lien Instagram (${currentTaskKind.name}).")
                    currentStep = StepState.PERFORM_IG_ACTION_AND_BACK
                }
            }

            StepState.PERFORM_IG_ACTION_AND_BACK -> {
                if (!isOnInstagramApp) {
                    if (hasNode(root, listOf("vérifier", "verifier", "vérifier mon abonnement", "verifier mon abonnement"))) {
                        currentStep = StepState.CLICK_VERIFY
                        actionClickedOnCurrentTarget = false
                        backTriggeredForCurrentTarget = false
                    } else {
                        logWaiting(now, "Étape 4/6 : en attente de l'ouverture d'Instagram...")
                    }
                    return
                }

                if (!actionClickedOnCurrentTarget) {
                    if (currentTaskKind == IgTaskKind.LIKE) {
                        val likeBtn = findLikeButton(root)
                        if (likeBtn != null) {
                            val label = getNodeText(likeBtn).ifEmpty { "J'aime" }
                            val key = "4_like_btn"
                            if (canClick(key, now)) {
                                lastActionTime = now
                                markClick(key, now)
                                actionClickedOnCurrentTarget = true
                                actionClickedAt = now
                                clickNode(likeBtn, "4/6 $label")
                                publishLog("Étape 4/6 : clic ciblé sur '$label' dans Instagram.")
                            }
                        } else if (hasConfirmedLikedState(allTexts)) {
                            actionClickedOnCurrentTarget = true
                            actionClickedAt = now
                            publishLog("Étape 4/6 : publication déjà aimée.")
                        } else {
                            logWaiting(now, "Étape 4/6 : recherche du bouton 'J'aime'...")
                        }
                    } else {
                        val followBtn = findExactFollowButton(root)
                        if (followBtn != null) {
                            val label = getNodeText(followBtn)
                            val key = "4_follow_btn"
                            if (canClick(key, now)) {
                                lastActionTime = now
                                markClick(key, now)
                                actionClickedOnCurrentTarget = true
                                actionClickedAt = now
                                clickNode(followBtn, "4/6 $label")
                                publishLog("Étape 4/6 : clic ciblé sur '$label' dans Instagram.")
                            }
                        } else if (hasConfirmedFollowedState(allTexts)) {
                            actionClickedOnCurrentTarget = true
                            actionClickedAt = now
                            publishLog("Étape 4/6 : compte déjà suivi.")
                        } else {
                            logWaiting(now, "Étape 4/6 : recherche du bouton 'Suivre'...")
                        }
                    }
                } else if (!backTriggeredForCurrentTarget) {
                    val stateConfirmed = if (currentTaskKind == IgTaskKind.LIKE) {
                        hasConfirmedLikedState(allTexts)
                    } else {
                        hasConfirmedFollowedState(allTexts)
                    }
                    val safetyElapsed = (now - actionClickedAt) >= 1800L
                    if (stateConfirmed || safetyElapsed) {
                        backTriggeredForCurrentTarget = true
                        lastActionTime = now
                        updateFloat("4/6 Retour Chrome", -1, -1, false)
                        publishLog("Étape 4/6 : retour immédiat vers Chrome.")
                        bringChromeToFrontImmediately()
                        currentStep = StepState.CLICK_VERIFY
                    }
                }
            }

            StepState.CLICK_VERIFY -> {
                if (isOnInstagramApp) {
                    bringChromeToFrontImmediately()
                    return
                }
                val verifyNode = findNodeByKeywords(
                    root,
                    listOf(
                        "vérifier mon abonnement",
                        "verifier mon abonnement",
                        "vérifier mon j'aime",
                        "verifier mon j'aime",
                        "vérifier",
                        "verifier",
                        "verify"
                    )
                )
                if (verifyNode != null && !isForbidden(getNodeText(verifyNode))) {
                    val key = "5_verify"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        completedTasksCount++
                        openBotPrefs(this).edit().putInt("completed_tasks_count", completedTasksCount).commit()
                        clickNode(verifyNode, "5/6 Vérifier (#$completedTasksCount)")
                        publishLog("Étape 5/6 : clic sur '${getNodeText(verifyNode)}' (#$completedTasksCount).")
                        currentStep = StepState.CLICK_NEXT_TASK
                    }
                } else {
                    logWaiting(now, "Étape 5/6 : attente du bouton de vérification...")
                }
            }

            StepState.CLICK_NEXT_TASK -> {
                if (isOnInstagramApp) {
                    bringChromeToFrontImmediately()
                    return
                }
                val nextNode = findNodeByKeywords(root, listOf("tâche suivante", "tache suivante", "next task"))
                if (nextNode != null && !isForbidden(getNodeText(nextNode))) {
                    val key = "6_next"
                    if (canClick(key, now)) {
                        lastActionTime = now
                        markClick(key, now)
                        clickNode(nextNode, "6/6 Tâche suivante")
                        publishLog("Étape 6/6 : clic sur 'Tâche suivante' -> boucle 1/6.")
                        currentStep = StepState.SELECT_TASK
                    }
                } else if (findInstagramTaskNode(root) != null) {
                    currentStep = StepState.SELECT_TASK
                } else {
                    logWaiting(now, "Étape 6/6 : attente de 'Tâche suivante'...")
                }
            }
        }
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

    private fun findLikeButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val raw = getNodeText(node).trim().lowercase()
            if ((raw in exactLikeLabels || raw == "like" || raw == "j'aime" || raw == "j’aime") && !isForbidden(raw)) {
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

    private fun hasConfirmedLikedState(texts: List<String>): Boolean {
        return texts.any { raw ->
            raw.trim().lowercase() in confirmedLikedLabels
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
        return key != lastClickedKey || (now - lastClickedAt) > 2200L
    }

    private fun markClick(key: String, now: Long) {
        lastClickedKey = key
        lastClickedAt = now
    }

    private fun hasNode(root: AccessibilityNodeInfo, keywords: List<String>): Boolean {
        return findNodeByKeywords(root, keywords) != null
    }

    private fun findInstagramTaskNode(root: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo, IgTaskKind>? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node)
            val kind = detectTaskKindFromText(text)
            if (kind != null) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    return node to kind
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

    private fun computeLinkBoxY(root: AccessibilityNodeInfo, screenRect: Rect): Int {
        val openNode = findNodeByKeywords(root, listOf("ouvrez le profil", "ouvrez la publication", "suivez-le", "aimez"))
        val confirmNode = findNodeByKeywords(root, listOf("confirmez votre abonnement", "confirmez"))
        val openRect = Rect()
        val confirmRect = Rect()
        openNode?.getBoundsInScreen(openRect)
        confirmNode?.getBoundsInScreen(confirmRect)

        if (!openRect.isEmpty && !confirmRect.isEmpty && confirmRect.top > openRect.bottom) {
            return (openRect.bottom + confirmRect.top) / 2
        }
        return (screenRect.height() * 0.68f).toInt().coerceAtLeast(200)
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
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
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
