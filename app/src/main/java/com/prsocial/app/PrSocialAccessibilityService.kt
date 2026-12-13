package com.prsocial.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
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
            set(value) {
                field = value
                instance?.onRunningStateChanged(value)
            }

        @Volatile
        var isPaused: Boolean = false

        @Volatile
        var completedTasksCount: Int = 0

        @Volatile
        var instance: PrSocialAccessibilityService? = null

        fun resetState() {
            isRunning = false
            isPaused = false
            completedTasksCount = 0
            instance?.internalReset()
        }
    }

    private enum class StepState {
        SELECT_TASK,
        CLICK_START,
        CLICK_IG_LINK,
        FOLLOW_AND_BACK,
        CLICK_VERIFY,
        CLICK_NEXT_TASK
    }

    private val handler = Handler(Looper.getMainLooper())
    private var currentStep = StepState.SELECT_TASK

    private var lastActionTime = 0L
    private var currentTargetWaitMs = 2000L
    private var lastCountdownDisplaySec = -1
    private var lastWaitingLogTime = 0L

    private var lastClickedKey = ""
    private var lastClickedAt = 0L

    private var followClickedOnCurrentProfile = false
    private var followClickedAt = 0L
    private var backTriggeredForCurrentProfile = false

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

    private val loopRunnable = object : Runnable {
        override fun run() {
            val intervalMs = getLoopIntervalMs()
            if (isRunning && !isPaused) {
                executeStrictStep(null)
            }
            handler.postDelayed(this, intervalMs)
        }
    }

    private fun onRunningStateChanged(running: Boolean) {
        handler.post {
            if (running) {
                isPaused = false
                currentStep = StepState.SELECT_TASK
                lastActionTime = System.currentTimeMillis()
                currentTargetWaitMs = computeSyncedDelayMs(getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
                lastCountdownDisplaySec = -1
                followClickedOnCurrentProfile = false
                followClickedAt = 0L
                backTriggeredForCurrentProfile = false
                handler.removeCallbacks(loopRunnable)
                handler.postDelayed(loopRunnable, getLoopIntervalMs())
                updateFloat("IG Bot · Actif", -1, -1, false)
            } else {
                lastCountdownDisplaySec = -1
                followClickedOnCurrentProfile = false
                backTriggeredForCurrentProfile = false
                updateFloat("IG Bot · Arrêté", -1, -1, false)
            }
        }
    }

    private fun getSpeedMultiplier(speedMode: String): Double {
        return when (speedMode) {
            "Prudent" -> 1.5
            "Normal" -> 1.0
            "Rapide" -> 0.72
            "Turbo" -> 0.50
            "Ultra Pro" -> 0.35
            else -> 1.0
        }
    }

    private fun getLoopIntervalMs(): Long {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val speedMode = prefs.getString("speed_mode", "Normal") ?: "Normal"
        return when (speedMode) {
            "Prudent" -> 1400L
            "Normal" -> 1000L
            "Rapide" -> 700L
            "Turbo" -> 500L
            "Ultra Pro" -> 350L
            else -> 1000L
        }
    }

    private fun computeSyncedDelayMs(prefs: android.content.SharedPreferences): Long {
        val minDelaySec = prefs.getInt("min_delay_sec", 3).coerceAtLeast(1)
        val maxDelaySec = prefs.getInt("max_delay_sec", 6).coerceAtLeast(minDelaySec)
        val speedMode = prefs.getString("speed_mode", "Normal") ?: "Normal"
        val mult = getSpeedMultiplier(speedMode)

        val baseMs = Random.nextInt(minDelaySec, maxDelaySec + 1) * 1000L
        val minAllowedMs = when (speedMode) {
            "Ultra Pro" -> 350L
            "Turbo" -> 500L
            "Rapide" -> 750L
            "Normal" -> 1000L
            "Prudent" -> 1400L
            else -> 1000L
        }
        return (baseMs * mult).toLong().coerceAtLeast(minAllowedMs)
    }

    private fun internalReset() {
        handler.removeCallbacksAndMessages(null)
        currentStep = StepState.SELECT_TASK
        lastActionTime = System.currentTimeMillis()
        currentTargetWaitMs = computeSyncedDelayMs(getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        lastCountdownDisplaySec = -1
        lastWaitingLogTime = 0L
        lastClickedKey = ""
        lastClickedAt = 0L
        followClickedOnCurrentProfile = false
        followClickedAt = 0L
        backTriggeredForCurrentProfile = false
        updateFloat("IG Bot · Réinitialisé", -1, -1, false)
        publishLog("État du robot réinitialisé à l'étape 1/6.")
        handler.postDelayed(loopRunnable, getLoopIntervalMs())
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        currentStep = StepState.SELECT_TASK
        lastActionTime = System.currentTimeMillis()
        currentTargetWaitMs = computeSyncedDelayMs(getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        publishLog("Service prêt · Retour Chrome direct & vitesse synchronisée.")
        handler.removeCallbacks(loopRunnable)
        handler.postDelayed(loopRunnable, getLoopIntervalMs())
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isRunning || isPaused || event == null) return
        executeStrictStep(event)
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

    private fun executeStrictStep(event: AccessibilityEvent?) {
        if (!isRunning || isPaused) return

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val dailyLimit = prefs.getInt("daily_limit", 0)
        val longPauseEvery = prefs.getInt("long_pause_every", 40)
        val speedMode = prefs.getString("speed_mode", "Normal") ?: "Normal"

        if (dailyLimit > 0 && completedTasksCount >= dailyLimit) {
            isRunning = false
            publishLog("Limite journalière atteinte ($dailyLimit).")
            updateFloat("Limite atteinte", -1, -1, false)
            return
        }

        if (longPauseEvery > 0 && completedTasksCount > 0 && completedTasksCount % longPauseEvery == 0) {
            completedTasksCount++
            isPaused = true
            val pauseDurationMs = (45_000L * getSpeedMultiplier(speedMode)).toLong().coerceAtLeast(10_000L)
            val pauseSec = (pauseDurationMs / 1000L).toInt()
            publishLog("Pause longue (${pauseSec}s · $speedMode) après $longPauseEvery tâches...")
            updateFloat("Pause ${pauseSec}s", -1, -1, false)
            handler.postDelayed({
                if (isRunning) {
                    isPaused = false
                    lastActionTime = System.currentTimeMillis()
                    currentTargetWaitMs = computeSyncedDelayMs(prefs)
                    lastCountdownDisplaySec = -1
                    publishLog("Reprise de la boucle ($speedMode).")
                    updateFloat("IG Bot · $speedMode", -1, -1, false)
                }
            }, pauseDurationMs)
            return
        }

        val now = System.currentTimeMillis()
        if (currentTargetWaitMs <= 0L) {
            currentTargetWaitMs = computeSyncedDelayMs(prefs)
        }
        val remainingMs = currentTargetWaitMs - (now - lastActionTime)
        if (remainingMs > 0L) {
            return
        }

        val root = rootInActiveWindow ?: return
        val pkg = (event?.packageName?.toString() ?: root.packageName?.toString() ?: "").lowercase()
        val isOnInstagramApp = pkg.contains("instagram")
        val allTexts = collectAllTexts(root)
        val screenText = allTexts.joinToString(" ").lowercase()

        if (!isOnInstagramApp) {
            if (currentStep == StepState.FOLLOW_AND_BACK && backTriggeredForCurrentProfile) {
                currentStep = StepState.CLICK_VERIFY
                followClickedOnCurrentProfile = false
                backTriggeredForCurrentProfile = false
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
                val taskNode = findInstagramTaskNode(root)
                if (taskNode != null && !isForbidden(getNodeText(taskNode))) {
                    val label = getNodeText(taskNode)
                    val key = "1_task_${label.lowercase()}"
                    if (canClick(key, now, speedMode)) {
                        commitActionTiming(now, prefs)
                        markClick(key, now)
                        clickNode(taskNode, "1/6 Tâche IG · $speedMode")
                        publishLog("Étape 1/6 : tâche Instagram '$label' ($speedMode).")
                        currentStep = StepState.CLICK_START
                    }
                } else {
                    logWaiting(now, "Étape 1/6 : recherche d'une tâche Instagram...")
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
                    if (canClick(key, now, speedMode)) {
                        commitActionTiming(now, prefs)
                        markClick(key, now)
                        clickNode(startNode, "2/6 Commencer")
                        publishLog("Étape 2/6 : clic sur 'Commencer'.")
                        currentStep = StepState.CLICK_IG_LINK
                    }
                }
            }
            
            StepState.CLICK_IG_LINK -> {
                if (isOnInstagramApp) {
                    currentStep = StepState.FOLLOW_AND_BACK
                    return
                }
                val linkNode = findInstagramLinkOnlyNode(root)
                val key = "3_ig_link"
                if (canClick(key, now, speedMode)) {
                    commitActionTiming(now, prefs)
                    markClick(key, now)
                    followClickedOnCurrentProfile = false
                    backTriggeredForCurrentProfile = false
                    if (linkNode != null) {
                        clickLinkLeftZone(linkNode, "3/6 Lien IG · $speedMode")
                    } else {
                        val r = Rect()
                        root.getBoundsInScreen(r)
                        val x = (r.width() * 0.34f).toInt().coerceAtLeast(80)
                        val y = computeLinkBoxY(root, r)
                        updateFloat("3/6 Lien IG · $speedMode", x, y, true)
                        tapAt(x.toFloat(), y.toFloat())
                    }
                    publishLog("Étape 3/6 : clic sur le lien Instagram ($speedMode).")
                    currentStep = StepState.FOLLOW_AND_BACK
                }
            }

            StepState.FOLLOW_AND_BACK -> {
                if (!isOnInstagramApp) {
                    if (hasNode(root, listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier"))) {
                        currentStep = StepState.CLICK_VERIFY
                        followClickedOnCurrentProfile = false
                        backTriggeredForCurrentProfile = false
                    } else {
                        logWaiting(now, "Étape 4/6 : ouverture d'Instagram...")
                    }
                    return
                }

                if (!followClickedOnCurrentProfile) {
                    val followBtn = findExactFollowButton(root)
                    if (followBtn != null) {
                        val label = getNodeText(followBtn)
                        val key = "4_follow_btn"
                        if (canClick(key, now, speedMode)) {
                            commitActionTiming(now, prefs)
                            markClick(key, now)
                            followClickedOnCurrentProfile = true
                            followClickedAt = now
                            clickNode(followBtn, "4/6 $label · $speedMode")
                            publishLog("Étape 4/6 : clic '$label' sur Instagram ($speedMode).")
                        }
                    } else if (hasConfirmedFollowedState(allTexts)) {
                        followClickedOnCurrentProfile = true
                        followClickedAt = now
                        publishLog("Étape 4/6 : déjà suivi, retour immédiat vers Chrome.")
                    } else {
                        logWaiting(now, "Étape 4/6 : recherche du bouton 'Suivre'...")
                    }
                } else if (!backTriggeredForCurrentProfile) {
                    val minFollowWaitMs = (1200L * getSpeedMultiplier(speedMode)).toLong().coerceAtLeast(450L)
                    val stateConfirmed = hasConfirmedFollowedState(allTexts)
                    val followWaitElapsed = (now - followClickedAt) >= minFollowWaitMs
                    if (stateConfirmed || followWaitElapsed) {
                        backTriggeredForCurrentProfile = true
                        commitActionTiming(now, prefs)
                        updateFloat("4/6 Retour Chrome · $speedMode", -1, -1, false)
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
                    listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier")
                )
                if (verifyNode != null && !isForbidden(getNodeText(verifyNode))) {
                    val key = "5_verify"
                    if (canClick(key, now, speedMode)) {
                        commitActionTiming(now, prefs)
                        markClick(key, now)
                        completedTasksCount++
                        clickNode(verifyNode, "5/6 Vérifier (#$completedTasksCount)")
                        publishLog("Étape 5/6 : clic 'Vérifier mon abonnement' (#$completedTasksCount).")
                        currentStep = StepState.CLICK_NEXT_TASK
                    }
                } else {
                    logWaiting(now, "Étape 5/6 : attente de 'Vérifier mon abonnement'...")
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
                    if (canClick(key, now, speedMode)) {
                        commitActionTiming(now, prefs)
                        markClick(key, now)
                        clickNode(nextNode, "6/6 Tâche suivante")
                        publishLog("Étape 6/6 : clic 'Tâche suivante' -> étape 1/6.")
                        currentStep = StepState.SELECT_TASK
                    }
                } else if (hasNode(root, listOf("abonnement sur instagram"))) {
                    currentStep = StepState.SELECT_TASK
                } else {
                    logWaiting(now, "Étape 6/6 : attente de 'Tâche suivante'...")
                }
            }
        }
    }

    private fun commitActionTiming(now: Long, prefs: android.content.SharedPreferences) {
        lastActionTime = now
        currentTargetWaitMs = computeSyncedDelayMs(prefs)
        lastCountdownDisplaySec = -1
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

    private fun canClick(key: String, now: Long, speedMode: String): Boolean {
        val minSameKeyGapMs = when (speedMode) {
            "Ultra Pro" -> 700L
            "Turbo" -> 1000L
            "Rapide" -> 1400L
            "Normal" -> 2000L
            "Prudent" -> 2800L
            else -> 2000L
        }
        return key != lastClickedKey || (now - lastClickedAt) > minSameKeyGapMs
    }

    private fun markClick(key: String, now: Long) {
        lastClickedKey = key
        lastClickedAt = now
    }

    private fun hasNode(root: AccessibilityNodeInfo, keywords: List<String>): Boolean {
        return findNodeByKeywords(root, keywords) != null
    }

    private fun findInstagramTaskNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node).lowercase()
            if (text.contains("abonnement sur instagram") && !blockedPlatforms.any { text.contains(it) }) {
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

    private fun computeLinkBoxY(root: AccessibilityNodeInfo, screenRect: Rect): Int {
        val openNode = findNodeByKeywords(root, listOf("ouvrez le profil", "suivez-le"))
        val confirmNode = findNodeByKeywords(root, listOf("confirmez votre abonnement"))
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
