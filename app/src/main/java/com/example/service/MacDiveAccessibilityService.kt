package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.core.CursorAgentBus
import com.example.core.CursorAgentEvent
import com.example.core.GuardRuntimeState
import com.example.core.PrivacyRedactor
import java.util.Locale

class MacDiveAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        GuardRuntimeState.setAccessibilityConnected(true)
        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Screen control active"))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui" || pkg.contains("inputmethod")) return

        val isProtected = GuardRuntimeState.bankingGuardEnabled &&
            GuardRuntimeState.protectedPackages.contains(pkg)
        GuardRuntimeState.setActiveProtectedPackage(if (isProtected) pkg else null)
        if (isProtected) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Protected app — paused", isBlocked = true))
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        GuardRuntimeState.setAccessibilityConnected(false)
        GuardRuntimeState.setActiveProtectedPackage(null)
    }

    private fun isGuardBlocking(): Boolean {
        return GuardRuntimeState.bankingGuardEnabled && GuardRuntimeState.activeProtectedPackage.value != null
    }

    private fun getScreenDimensions(): Pair<Float, Float> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().toFloat() to bounds.height().toFloat()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.getRealMetrics(dm)
            val w = if (dm.widthPixels > 0) dm.widthPixels.toFloat() else 1080f
            val h = if (dm.heightPixels > 0) dm.heightPixels.toFloat() else 2400f
            w to h
        }
    }

    private fun getActiveRoots(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        try {
            rootInActiveWindow?.let { list.add(it) }
            windows?.forEach { win ->
                val root = win.root
                if (root != null && root.packageName?.toString() != packageName) {
                    if (list.none { it == root }) list.add(root)
                }
            }
        } catch (_: Exception) { }
        return list
    }

    private fun collectNodes(root: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (root == null) return
        out.add(root)
        val count = root.childCount
        for (i in 0 until count) {
            val child = try { root.getChild(i) } catch (_: Exception) { null }
            collectNodes(child, out)
        }
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    fun clickByQuery(rawQuery: String): String {
        if (isGuardBlocking()) {
            return "Blocked: protected banking/UPI app is open."
        }
        val query = rawQuery.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return "Tell me which button or item to click."

        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }

        if (allNodes.isEmpty()) {
            return "No active screen content found right now."
        }

        // Ordinal shortcuts like "first", "second", "third", "pehla", "doosra"
        val ordinalIndex = when {
            query.contains("first") || query.contains("pehla") || query.contains("1st") -> 0
            query.contains("second") || query.contains("doosra") || query.contains("2nd") -> 1
            query.contains("third") || query.contains("teesra") || query.contains("3rd") -> 2
            else -> null
        }

        val (screenW, screenH) = getScreenDimensions()

        var bestNode: AccessibilityNodeInfo? = null
        var bestLabel = rawQuery.trim()
        var bestScore = 0

        if (ordinalIndex != null) {
            val clickables = allNodes.filter { n ->
                if (!n.isVisibleToUser || !n.isClickable) return@filter false
                val r = Rect()
                n.getBoundsInScreen(r)
                val label = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
                label.length >= 2 && r.width() > 40 && r.height() > 40 &&
                    r.centerY() > screenH * 0.10f && r.centerY() < screenH * 0.90f
            }
            val target = clickables.getOrNull(ordinalIndex)
            if (target != null) {
                bestNode = target
                bestLabel = (target.text ?: target.contentDescription)?.toString()?.trim().orEmpty().ifEmpty { "Item ${ordinalIndex + 1}" }
                bestScore = 100
            }
        }

        if (bestNode == null) {
            val queryTokens = query.split(Regex("\\s+")).filter { it.length >= 2 }
            for (node in allNodes) {
                if (!node.isVisibleToUser) continue
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val resId = node.viewIdResourceName?.substringAfterLast("/")?.replace("_", " ").orEmpty()
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() <= 0 || rect.height() <= 0 || rect.centerY() < 0 || rect.centerY() > screenH) continue

                val candidate = listOf(text, desc, resId)
                var score = 0
                var matchedLabel = text.ifEmpty { desc.ifEmpty { resId } }

                for (field in candidate) {
                    val f = field.lowercase(Locale.ROOT)
                    if (f.isEmpty()) continue
                    score = maxOf(
                        score,
                        when {
                            f == query -> 100
                            f.startsWith(query) -> 85
                            f.contains(query) -> 70
                            query.contains(f) && f.length >= 3 -> 55
                            queryTokens.isNotEmpty() && queryTokens.all { f.contains(it) } -> 65
                            queryTokens.any { f.contains(it) } -> 35
                            else -> 0
                        }
                    )
                    if (score >= 70 && field.isNotBlank()) matchedLabel = field
                }
                if (score > 0 && (node.isClickable || findClickableAncestor(node) != null)) {
                    score += 12
                }
                if (score > bestScore && score >= 45) {
                    bestScore = score
                    bestNode = findClickableAncestor(node) ?: node
                    bestLabel = matchedLabel.take(28).ifEmpty { rawQuery.trim() }
                }
            }
        }

        val targetNode = bestNode ?: return "Couldn't find \"$rawQuery\" on the current screen."
        val bounds = Rect()
        targetNode.getBoundsInScreen(bounds)
        val cx = bounds.centerX().toFloat().coerceIn(24f, screenW - 24f)
        val cy = bounds.centerY().toFloat().coerceIn(24f, screenH - 24f)

        CursorAgentBus.emit(CursorAgentEvent.MoveAndTap(cx, cy, "Tap: $bestLabel"))

        // Delay tap slightly so user visually sees the glowing cursor glide onto the button first
        mainHandler.postDelayed({
            if (!isGuardBlocking()) {
                val tapped = dispatchTapAt(cx, cy)
                if (!tapped) {
                    try { targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Exception) { }
                }
            }
        }, 340L)

        return "Tapping $bestLabel."
    }

    fun typeText(textToType: String, submit: Boolean = false): String {
        if (isGuardBlocking()) {
            return "Blocked: typing disabled inside protected banking/UPI app."
        }
        val value = textToType.trim()
        if (value.isEmpty()) return "Tell me what to type."

        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }

        val target = allNodes.firstOrNull { it.isVisibleToUser && it.isEditable && it.isFocused }
            ?: allNodes.firstOrNull { it.isVisibleToUser && it.isEditable }
            ?: return "No text box found on the current screen."

        val bounds = Rect()
        target.getBoundsInScreen(bounds)
        val (screenW, screenH) = getScreenDimensions()
        val cx = bounds.centerX().toFloat().coerceIn(24f, screenW - 24f)
        val cy = bounds.centerY().toFloat().coerceIn(24f, screenH - 24f)

        CursorAgentBus.emit(CursorAgentEvent.MoveAndTap(cx, cy, "Typing…"))

        mainHandler.postDelayed({
            if (!isGuardBlocking()) {
                try {
                    target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                    }
                    target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        mainHandler.postDelayed({
                            try {
                                target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                            } catch (_: Exception) { }
                        }, 180L)
                    }
                } catch (_: Exception) { }
            }
        }, 320L)

        return "Typing \"$value\"."
    }

    fun scrollOrSwipe(direction: String): String {
        if (isGuardBlocking()) {
            return "Blocked: gestures disabled inside protected banking/UPI app."
        }
        val (w, h) = getScreenDimensions()
        val (sx, sy, ex, ey, label) = when (direction.uppercase(Locale.ROOT)) {
            "DOWN", "NEXT_REEL" -> listOf(w * 0.5f, h * 0.76f, w * 0.5f, h * 0.24f) to "Scroll down"
            "UP", "PREV_REEL" -> listOf(w * 0.5f, h * 0.28f, w * 0.5f, h * 0.78f) to "Scroll up"
            "LEFT" -> listOf(w * 0.84f, h * 0.5f, w * 0.16f, h * 0.5f) to "Swipe left"
            "RIGHT" -> listOf(w * 0.16f, h * 0.5f, w * 0.84f, h * 0.5f) to "Swipe right"
            else -> listOf(w * 0.5f, h * 0.74f, w * 0.5f, h * 0.26f) to "Scroll down"
        }.let { (coords, lbl) -> Quintuple(coords[0], coords[1], coords[2], coords[3], lbl) }

        CursorAgentBus.emit(CursorAgentEvent.SwipeGesture(sx, sy, ex, ey, label))

        mainHandler.postDelayed({
            if (!isGuardBlocking()) {
                dispatchSwipe(sx, sy, ex, ey, 360L)
            }
        }, 120L)

        return "$label."
    }

    fun runCursorDemo(): String {
        val (w, h) = getScreenDimensions()
        CursorAgentBus.emit(CursorAgentEvent.MoveOnly(w * 0.25f, h * 0.32f, "Cursor active"))
        mainHandler.postDelayed({
            CursorAgentBus.emit(CursorAgentEvent.MoveOnly(w * 0.75f, h * 0.44f, "Targeting ready"))
        }, 420L)
        mainHandler.postDelayed({
            CursorAgentBus.emit(CursorAgentEvent.MoveAndTap(w * 0.50f, h * 0.52f, "Cursor test OK"))
        }, 880L)
        return "Live cursor ready. Say click, type, or scroll on any app."
    }

    fun readVisibleScreen(): String {
        if (isGuardBlocking()) {
            return "Screen reading paused inside protected banking/UPI app."
        }
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }
        val buttons = allNodes
            .filter { it.isVisibleToUser && (it.isClickable || findClickableAncestor(it) != null) }
            .mapNotNull { (it.text ?: it.contentDescription)?.toString()?.trim() }
            .filter { it.length in 2..32 }
            .map { PrivacyRedactor.redact(it) }
            .distinct()
            .take(6)
        val texts = allNodes
            .filter { it.isVisibleToUser && !it.isClickable }
            .mapNotNull { it.text?.toString()?.trim() }
            .filter { it.length in 3..42 && it !in buttons }
            .map { PrivacyRedactor.redact(it) }
            .distinct()
            .take(4)

        return when {
            buttons.isEmpty() && texts.isEmpty() ->
                "Abhi screen par koi readable button nahi dikh raha."
            buttons.isNotEmpty() && texts.isNotEmpty() ->
                "Buttons: ${buttons.joinToString(", ")}. Screen text: ${texts.joinToString(", ")}."
            buttons.isNotEmpty() ->
                "Tap karne ke liye buttons hain: ${buttons.joinToString(", ")}."
            else ->
                "Screen par dikh raha hai: ${texts.joinToString(", ")}."
        }
    }

    private fun dispatchTapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 65L))
            .build()
        return try {
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    private fun dispatchSwipe(sx: Float, sy: Float, ex: Float, ey: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        return try {
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    fun performVoiceGlobalAction(actionName: String): Boolean {
        val actionId = when (actionName.uppercase(Locale.ROOT)) {
            "HOME" -> GLOBAL_ACTION_HOME
            "BACK" -> GLOBAL_ACTION_BACK
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
            "QUICK_SETTINGS" -> GLOBAL_ACTION_QUICK_SETTINGS
            "POWER" -> GLOBAL_ACTION_POWER_DIALOG
            "SCREENSHOT" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            "LOCK" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return false
            else -> return false
        }
        return performGlobalAction(actionId)
    }

    private data class Quintuple<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)

    companion object {
        @Volatile
        var instance: MacDiveAccessibilityService? = null
            private set
    }
}
