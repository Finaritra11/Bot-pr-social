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
    private var waitingOnInstagram = false
    private var instagramActionDone = false
    private var lastClickedFingerprint = ""

    private val forbiddenTexts = listOf(
        "le lien ne marche pas",
        "le lien ne fonctionne pas",
        "link doesn't work",
        "link does not work"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        publishLog("Service d'accessibilité connecté.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isRunning || isPaused || event == null) return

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
            .coerceAtLeast(1100L)

        val now = System.currentTimeMillis()
        if (now - lastActionTime < delayMs) return

        val root = rootInActiveWindow ?: return
        val pkg = (event.packageName?.toString() ?: root.packageName?.toString() ?: "").lowercase()
        val allTexts = collectAllTexts(root).map { it.lowercase() }

        if (pkg.contains("instagram") || waitingOnInstagram) {
            if (!instagramActionDone) {
                val actionNode = findClickableNodeByKeywords(
                    root,
                    listOf("suivre", "follow", "s'abonner", "s’abonner", "j'aime", "j’aime", "like")
                )
                if (actionNode != null) {
                    val label = getNodeText(actionNode)
                    if (!isForbidden(label) && !isAlreadyFollowedText(label)) {
                        lastActionTime = now
                        performNodeOrGestureClick(actionNode, "IG : $label")
                        instagramActionDone = true
                        publishLog("Instagram : action '$label' effectuée.")
                        handler.postDelayed({
                            if (isRunning && !isPaused) {
                                performGlobalAction(GLOBAL_ACTION_BACK)
                                publishLog("Retour vers PR.SOCIAL...")
                                updateFloat("Retour PR.SOCIAL", -1, -1, false)
                            }
                        }, 1500L)
                    }
                }
            } else if (!pkg.contains("instagram")) {
                waitingOnInstagram = false
                instagramActionDone = false
            }
            return
        }

        val continueNode = findClickableNodeByKeywords(root, listOf("continuer", "continue"))
        if (continueNode != null && !isForbidden(getNodeText(continueNode))) {
            lastActionTime = now
            performNodeOrGestureClick(continueNode, "Continuer")
            publishLog("PR.SOCIAL : clic sur 'Continuer'.")
            return
        }

        val verifyNode = findClickableNodeByKeywords(
            root,
            listOf("vérifier mon abonnement", "verifier mon abonnement", "vérifier", "verifier", "check")
        )
        if (verifyNode != null && !isForbidden(getNodeText(verifyNode))) {
            val fp = "verify_${getNodeText(verifyNode)}_${allTexts.size}"
            if (fp != lastClickedFingerprint) {
                lastActionTime = now
                lastClickedFingerprint = fp
                performNodeOrGestureClick(verifyNode, "Vérification (${completedTasksCount + 1})")
                completedTasksCount++
                publishLog("PR.SOCIAL : vérification cliquée ($completedTasksCount).")
            }
            return
        }

        val hasInstagramTask = allTexts.any {
            it.contains("abonnement sur instagram") || it.contains("instagram")
        }
        if (hasInstagramTask) {
            val startNode = findClickableNodeByKeywords(
                root,
                listOf("commencer", "start", "exécuter", "executer")
            )
            if (startNode != null && !isForbidden(getNodeText(startNode))) {
                val fp = "start_${getNodeText(startNode)}_${allTexts.size}"
                if (fp != lastClickedFingerprint) {
                    lastActionTime = now
                    lastClickedFingerprint = fp
                    waitingOnInstagram = true
                    instagramActionDone = false
                    performNodeOrGestureClick(startNode, "Commencer IG")
                    publishLog("PR.SOCIAL : clic sur 'Commencer' (Instagram).")
                }
            }
        }
    }

    private fun performNodeOrGestureClick(node: AccessibilityNodeInfo, stepLabel: String) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val cx = rect.centerX()
        val cy = rect.centerY()
        updateFloat(stepLabel, cx, cy, true)

        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (cx > 0 && cy > 0) {
                    tapAt(cx.toFloat(), cy.toFloat())
                }
                return
            }
            current = current.parent
        }
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (cx > 0 && cy > 0) {
            tapAt(cx.toFloat(), cy.toFloat())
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

    private fun isAlreadyFollowedText(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower == "suivi(e)" ||
            lower == "abonné" ||
            lower == "déjà abonné" ||
            lower == "following" ||
            lower == "requested" ||
            lower == "demandé"
    }

    private fun getNodeText(node: AccessibilityNodeInfo): String {
        return (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
    }

    private fun findClickableNodeByKeywords(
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
                    return node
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
}
