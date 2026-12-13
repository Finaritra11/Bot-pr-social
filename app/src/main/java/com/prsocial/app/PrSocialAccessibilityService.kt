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

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var isPaused: Boolean = false

        @Volatile
        var completedTasksCount: Int = 0
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastActionTime = 0L
    private var lastScanLogTime = 0L
    private var waitingOnInstagram = false
    private var instagramActionDone = false
    private var lastStepKey = ""
    private var lastStepTime = 0L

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

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isRunning && !isPaused) {
                runCycle(null)
            }
            handler.postDelayed(this, 1400L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        publishLog("Service d'accessibilité prêt.")
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, 1400L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isRunning || isPaused || event == null) return
        runCycle(event)
    }

    private fun runCycle(event: AccessibilityEvent?) {
        if (!isRunning || isPaused) return

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val dailyLimit = prefs.getInt("daily_limit", 0)
        val minDelaySec = prefs.getInt("min_delay_sec", 3).coerceAtLeast(1)
        val maxDelaySec = prefs.getInt("max_delay_sec", 6).coerceAtLeast(minDelaySec)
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
            publishLog("Pause longue (45s) après $longPauseEvery tâches...")
            updateFloat("Pause longue 45s", -1, -1, false)
            handler.postDelayed({
                if (isRunning) {
                    isPaused = false
                    publishLog("Reprise après pause longue.")
                    updateFloat("IG Bot · Actif", -1, -1, false)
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
        if (now - lastActionTime < delayMs) return

        val root = rootInActiveWindow ?: return
        val pkg = (event?.packageName?.toString() ?: root.packageName?.toString() ?: "").lowercase()
        val allTexts = collectAllTexts(root)
        val screenLower = allTexts.joinToString(" ").lowercase()

        // 1. Dans Instagram / Insta Lite -> cliquer Suivre puis revenir sur PR.SOCIAL
        if (pkg.contains("instagram") || waitingOnInstagram) {
            if (!instagramActionDone) {
                val followNode = findNodeByKeywords(
                    root,
                    listOf("suivre", "follow", "s'abonner", "s’abonner")
                )
                if (followNode != null) {
                    val label = getNodeText(followNode)
                    if (!isForbidden(label) && !isAlreadyFollowed(label)) {
                        lastActionTime = now
                        instagramActionDone = true
                        clickNode(followNode, "IG : $label")
                        publishLog("Instagram : clic sur '$label'.")
                        handler.postDelayed({
                            if (isRunning && !isPaused) {
                                performGlobalAction(GLOBAL_ACTION_BACK)
                                publishLog("Retour vers PR.SOCIAL...")
                                updateFloat("Retour PR.SOCIAL", -1, -1, false)
                            }
                        }, 1600L)
                        return
                    }
                }
            } else if (!pkg.contains("instagram")) {
                waitingOnInstagram = false
                instagramActionDone = false
            }
            return
        }

        // 2. Après vérification -> cliquer "Tâche suivante"
        val nextTaskNode = findNodeByKeywords(root, listOf("tâche suivante", "tache suivante", "next task"))
        if (nextTaskNode != null && !isForbidden(getNodeText(nextTaskNode))) {
            val key = "next_task"
            if (canRunStep(key, now)) {
                lastActionTime = now
                markStep(key, now)
                waitingOnInstagram = false
                instagramActionDone = false
                clickNode(nextTaskNode, "Tâche suivante")
                publishLog("PR.SOCIAL : clic sur 'Tâche suivante'.")
            }
            return
        }

        // 3. Tâche en cours -> cliquer "Vérifier mon abonnement"
        val verifyNode = findNodeByKeywords(
            root,
            listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier")
        )
        if (verifyNode != null && !isForbidden(getNodeText(verifyNode))) {
            val key = "verify_${getNodeText(verifyNode).lowercase()}"
            if (canRunStep(key, now)) {
                lastActionTime = now
                markStep(key, now)
                completedTasksCount++
                clickNode(verifyNode, "Vérifier (${completedTasksCount})")
                publishLog("PR.SOCIAL : clic 'Vérifier mon abonnement' (#$completedTasksCount).")
            }
            return
        }

        // 4. Modale "En cours" -> cliquer uniquement sur le LIEN Instagram (jamais la flèche)
        val isTaskInProgress = screenLower.contains("en cours") && screenLower.contains("instagram")
        if (isTaskInProgress) {
            val key = "open_ig_link"
            if (canRunStep(key, now)) {
                val linkNode = findInstagramLinkOnlyNode(root)
                lastActionTime = now
                markStep(key, now)
                waitingOnInstagram = true
                instagramActionDone = false

                if (linkNode != null) {
                    clickInstagramLinkZone(linkNode)
                } else {
                    val screenRect = Rect()
                    root.getBoundsInScreen(screenRect)
                    val linkX = (screenRect.width() * 0.36f).toInt().coerceAtLeast(80)
                    val linkY = findInstagramBoxCenterY(root, screenRect)
                    updateFloat("Lien Instagram", linkX, linkY, true)
                    tapAt(linkX.toFloat(), linkY.toFloat())
                }
                publishLog("PR.SOCIAL : clic sur le lien Instagram.")
            }
            return
        }

        // 5. Modale tâche Instagram -> cliquer "Commencer"
        val startNode = findNodeByKeywords(root, listOf("commencer", "start"))
        if (startNode != null && !isForbidden(getNodeText(startNode))) {
            val key = "start_${getNodeText(startNode).lowercase()}"
            if (canRunStep(key, now)) {
                lastActionTime = now
                markStep(key, now)
                clickNode(startNode, "Commencer")
                publishLog("PR.SOCIAL : clic sur 'Commencer'.")
            }
            return
        }

        // 6. Liste des tâches -> cliquer uniquement une tâche "Abonnement sur Instagram"
        val igTaskNode = findInstagramTaskListNode(root)
        if (igTaskNode != null && !isForbidden(getNodeText(igTaskNode))) {
            val label = getNodeText(igTaskNode)
            val key = "task_${label.lowercase()}"
            if (canRunStep(key, now)) {
                lastActionTime = now
                markStep(key, now)
                clickNode(igTaskNode, "Tâche : $label")
                publishLog("PR.SOCIAL : sélection tâche Instagram '$label'.")
            }
            return
        }

        if (now - lastScanLogTime > 8000L) {
            lastScanLogTime = now
            publishLog("En attente d'une tâche Instagram sur PR.SOCIAL...")
        }
    }

    private fun findInstagramLinkOnlyNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node).lowercase()
            if (text.isNotEmpty() && !isForbidden(text) && !text.contains("↗")) {
                if (text.contains("instagram.com") || text.contains("www.instagram") || text.startsWith("http")) {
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

    private fun findInstagramBoxCenterY(root: AccessibilityNodeInfo, screenRect: Rect): Int {
        val openStepNode = findNodeByKeywords(root, listOf("ouvrez le profil", "suivez-le"))
        val confirmNode = findNodeByKeywords(root, listOf("confirmez votre abonnement"))
        val openRect = Rect()
        val confirmRect = Rect()
        openStepNode?.getBoundsInScreen(openRect)
        confirmNode?.getBoundsInScreen(confirmRect)

        if (!openRect.isEmpty && !confirmRect.isEmpty && confirmRect.top > openRect.bottom) {
            return (openRect.bottom + confirmRect.top) / 2
        }
        return (screenRect.height() * 0.68f).toInt().coerceAtLeast(200)
    }

    private fun clickInstagramLinkZone(node: AccessibilityNodeInfo) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        // Clique sur la partie gauche/centrale du lien texte, loin de la flèche à droite
        val linkX = (rect.left + (rect.width() * 0.35f)).toInt().coerceAtLeast(rect.left + 12)
        val linkY = rect.centerY()

        updateFloat("Lien Instagram", linkX, linkY, true)
        if (linkX > 0 && linkY > 0) {
            tapAt(linkX.toFloat(), linkY.toFloat())
        }
        performClickOnHierarchy(node)
    }

    private fun findInstagramTaskListNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = getNodeText(node).lowercase()
            if (text.contains("abonnement sur instagram")) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && !blockedPlatforms.any { text.contains(it) }) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun canRunStep(key: String, now: Long): Boolean {
        return key != lastStepKey || (now - lastStepTime) > 3500L
    }

    private fun markStep(key: String, now: Long) {
        lastStepKey = key
        lastStepTime = now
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

    private fun clickNode(node: AccessibilityNodeInfo, stepLabel: String) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val clickX = rect.centerX()
        val clickY = rect.centerY()

        updateFloat(stepLabel, clickX, clickY, true)
        performClickOnHierarchy(node)
        if (clickX > 0 && clickY > 0) {
            tapAt(clickX.toFloat(), clickY.toFloat())
        }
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

    private fun isAlreadyFollowed(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower == "suivi(e)" ||
            lower == "suivi" ||
            lower == "suivie" ||
            lower == "abonné" ||
            lower == "déjà abonné" ||
            lower == "following" ||
            lower == "requested" ||
            lower == "demandé"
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
        handler.removeCallbacks(pollRunnable)
        super.onDestroy()
    }
}
