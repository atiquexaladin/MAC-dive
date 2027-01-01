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
import com.example.core.HinglishTransliterator
import com.example.core.PhoneMapStore
import com.example.core.PrivacyRedactor
import com.example.core.ScannedIconItem
import java.util.Locale

data class ScreenUiElement(
    val id: Int,
    val label: String,
    val role: String,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val bounds: Rect,
    val resourceId: String,
)

data class ScreenSnapshot(
    val packageName: String,
    val elements: List<ScreenUiElement>,
    val blockedByGuard: Boolean = false,
) {
    fun toPromptText(maxElements: Int = 36): String {
        if (blockedByGuard) return "(Blocked: protected banking/UPI app is active.)"
        if (elements.isEmpty()) return ""
        return elements.take(maxElements).joinToString("\n") { el ->
            val tags = buildList {
                add(el.role)
                if (el.isEditable) add("editable")
                if (el.isClickable) add("clickable")
                if (el.isScrollable) add("scrollable")
            }.joinToString(",")
            val safeLabel = PrivacyRedactor.redact(el.label.take(48))
            "[${el.id}] ($tags) \"$safeLabel\""
        }
    }
}

class MacDiveAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var lastSnapshotNodes: Map<Int, AccessibilityNodeInfo> = emptyMap()
    @Volatile private var lastForegroundPackage: String = ""
    @Volatile private var lastContentChangeMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        PhoneMapStore.init(this)
        GuardRuntimeState.setAccessibilityConnected(true)
        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Screen control active"))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            lastContentChangeMs = System.currentTimeMillis()
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui" || pkg.contains("inputmethod")) return

        lastForegroundPackage = pkg
        lastContentChangeMs = System.currentTimeMillis()
        GuardRuntimeState.setForegroundPackage(pkg)

        val isProtected = GuardRuntimeState.bankingGuardEnabled &&
            (GuardRuntimeState.protectedPackages.contains(pkg) || PrivacyRedactor.isLikelyBankingPackage(pkg))
        GuardRuntimeState.setActiveProtectedPackage(if (isProtected) pkg else null)
        if (isProtected) {
            lastSnapshotNodes = emptyMap()
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Protected app — paused", isBlocked = true))
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        lastSnapshotNodes = emptyMap()
        GuardRuntimeState.setAccessibilityConnected(false)
        GuardRuntimeState.setActiveProtectedPackage(null)
    }

    fun getCurrentPackage(): String {
        val activePkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        return activePkg?.takeIf { it.isNotBlank() && it != "com.android.systemui" } ?: lastForegroundPackage
    }

    fun isGuardBlocking(): Boolean {
        if (!GuardRuntimeState.bankingGuardEnabled) return false
        val activePkg = getCurrentPackage()
        if (activePkg.isNotBlank() &&
            activePkg != packageName &&
            (GuardRuntimeState.protectedPackages.contains(activePkg) || PrivacyRedactor.isLikelyBankingPackage(activePkg))
        ) {
            GuardRuntimeState.setActiveProtectedPackage(activePkg)
            return true
        }
        return GuardRuntimeState.activeProtectedPackage.value != null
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
            rootInActiveWindow?.let { root ->
                if (root.packageName?.toString() != packageName) list.add(root)
            }
            windows?.forEach { win ->
                val root = win.root
                if (root != null && root.packageName?.toString() != packageName) {
                    if (list.none { it == root }) list.add(root)
                }
            }
            // Fallback to own app root only if nothing else exists (for in-app cursor demos)
            if (list.isEmpty()) {
                rootInActiveWindow?.let { list.add(it) }
            }
        } catch (_: Exception) { }
        return list
    }

    private fun collectNodes(
        root: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int = 0,
    ) {
        if (root == null || depth > 22 || out.size >= 450) return
        out.add(root)
        val count = root.childCount.coerceAtMost(60)
        for (i in 0 until count) {
            if (out.size >= 450) break
            val child = try { root.getChild(i) } catch (_: Exception) { null }
            collectNodes(child, out, depth + 1)
        }
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur
            cur = try { cur.parent } catch (_: Exception) { null }
            depth++
        }
        return null
    }

    /**
     * Captures a compact, numbered interactive UI snapshot for screen automation.
     * Each element gets a stable [id] for the current turn so an agent/LLM can accurately click or type into it.
     */
    fun captureScreenSnapshot(maxElements: Int = 42): ScreenSnapshot {
        val pkg = getCurrentPackage()
        if (isGuardBlocking()) {
            lastSnapshotNodes = emptyMap()
            return ScreenSnapshot(packageName = pkg, elements = emptyList(), blockedByGuard = true)
        }
        val (screenW, screenH) = getScreenDimensions()
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }

        val elements = mutableListOf<ScreenUiElement>()
        val nodeMap = mutableMapOf<Int, AccessibilityNodeInfo>()
        val seenKeys = mutableSetOf<String>()
        var nextId = 1

        for (node in allNodes) {
            if (elements.size >= maxElements) break
            if (!node.isVisibleToUser) continue
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() < 18 || rect.height() < 18) continue
            if (rect.bottom <= 0 || rect.top >= screenH || rect.right <= 0 || rect.left >= screenW) continue

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()?.trim().orEmpty()
            } else {
                ""
            }
            val resId = node.viewIdResourceName?.substringAfterLast("/")?.replace("_", " ")?.trim().orEmpty()
            val label = text.ifEmpty { desc.ifEmpty { hint.ifEmpty { resId } } }
            val interactive = node.isClickable || node.isEditable || node.isScrollable
            if (!interactive && label.length < 3) continue
            if (label.isBlank() && !node.isEditable) continue

            val dedupeKey = "${label.lowercase(Locale.ROOT)}:${rect.left / 24}:${rect.top / 24}"
            if (!seenKeys.add(dedupeKey)) continue

            val role = when {
                node.isEditable -> "input"
                node.className?.toString()?.contains("Button", ignoreCase = true) == true -> "button"
                node.className?.toString()?.contains("Switch", ignoreCase = true) == true ||
                    node.className?.toString()?.contains("CheckBox", ignoreCase = true) == true -> "toggle"
                node.isScrollable -> "list"
                node.isClickable -> "button"
                else -> "text"
            }

            val id = nextId++
            nodeMap[id] = if (node.isEditable) node else (findClickableAncestor(node) ?: node)
            elements.add(
                ScreenUiElement(
                    id = id,
                    label = PrivacyRedactor.redact(label.ifBlank { role }),
                    role = role,
                    isClickable = node.isClickable || findClickableAncestor(node) != null,
                    isEditable = node.isEditable,
                    isScrollable = node.isScrollable,
                    bounds = rect,
                    resourceId = resId,
                )
            )
        }

        lastSnapshotNodes = nodeMap
        return ScreenSnapshot(packageName = pkg, elements = elements, blockedByGuard = false)
    }

    fun clickByNodeId(nodeId: Int): Boolean {
        if (isGuardBlocking()) return false
        val node = lastSnapshotNodes[nodeId] ?: return false
        return performTapOnNode(node, "Item #$nodeId")
    }

    /**
     * Checks whether the foreground window is actually the phone's Home launcher or app drawer
     * so we never accidentally tap random in-app text or swipe inside unrelated apps.
     */
    fun isLikelyHomeLauncher(defaultHomePkg: String?): Boolean {
        val pkg = getCurrentPackage().lowercase(Locale.ROOT)
        if (pkg.isBlank()) return false
        if (!defaultHomePkg.isNullOrBlank() && pkg == defaultHomePkg.lowercase(Locale.ROOT)) return true
        return knownLauncherKeywords.any { pkg.contains(it) }
    }

    /**
     * Searches the currently visible launcher / app-drawer screen for an app icon matching
     * [rawAppQuery] with STRICT exact-name matching.
     *
     * Never matches "YT Studio" / "YouTube Studio" / "YouTube Music" when asked for "YouTube",
     * and never matches "Google Photos" / "Google Maps" when asked for "Google".
     */
    fun findAndClickVisibleAppIcon(
        rawAppQuery: String,
        resolvedLabel: String? = null,
    ): Boolean {
        if (isGuardBlocking()) return false
        val cleanQuery = normalizeAppLabel(HinglishTransliterator.toHinglish(rawAppQuery))
        if (cleanQuery.isEmpty()) return false

        val exactTargets = buildSet {
            add(cleanQuery)
            resolvedLabel?.let { lbl ->
                val norm = normalizeAppLabel(lbl)
                if (norm.isNotEmpty()) add(norm)
            }
            // Only add canonical 1-to-1 full/short names — never fuzzy substrings!
            when (cleanQuery) {
                "youtube", "you tube", "yt" -> {
                    add("youtube")
                    add("you tube")
                }
                "youtube studio", "yt studio" -> {
                    add("youtube studio")
                    add("yt studio")
                }
                "youtube music", "yt music" -> {
                    add("youtube music")
                    add("yt music")
                }
                "whatsapp", "wp", "wa" -> add("whatsapp")
                "instagram", "insta" -> add("instagram")
                "facebook", "fb" -> add("facebook")
                "calculator", "calc" -> add("calculator")
                "gmail", "mail", "email" -> add("gmail")
                "playstore", "play store" -> add("play store")
                "setting", "settings" -> add("settings")
                "map", "maps" -> {
                    add("maps")
                    add("google maps")
                }
                "photo", "photos" -> {
                    add("photos")
                    add("google photos")
                }
                "google" -> add("google")
                "chrome" -> add("chrome")
                "camera", "cam" -> add("camera")
                "spotify" -> add("spotify")
                "telegram" -> add("telegram")
            }
        }

        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }
        if (allNodes.isEmpty()) return false

        val (screenW, screenH) = getScreenDimensions()
        var bestNode: AccessibilityNodeInfo? = null
        var bestLabel = resolvedLabel?.takeIf { it.isNotBlank() } ?: rawAppQuery.trim()
        var bestScore = 0

        for (node in allNodes) {
            if (!node.isVisibleToUser || node.isEditable) continue
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() < 32 || rect.height() < 32) continue
            // Ignore wide widgets/banners and status bar / gesture pill
            if (rect.width() > screenW * 0.45f || rect.height() > screenH * 0.25f) continue
            if (rect.centerY() < screenH * 0.05f || rect.centerY() > screenH * 0.96f) continue

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.isEmpty() && desc.isEmpty()) continue

            for (field in listOf(text, desc)) {
                val normalized = normalizeAppLabel(field)
                if (normalized.isEmpty() || normalized.length > 36) continue

                // STRICT equality only (or exact "<name>, <unread/folder badge>" stripped safely).
                val baseBeforeComma = normalized.substringBefore(",").trim()
                val matchesExact = exactTargets.contains(normalized) || exactTargets.contains(baseBeforeComma)
                if (!matchesExact) continue

                val clickable = findClickableAncestor(node) ?: if (node.isClickable) node else null
                var score = if (normalized in exactTargets) 120 else 110
                if (clickable != null) score += 20
                if (rect.width() in 48..320 && rect.height() in 48..360) score += 10
                if (score > bestScore) {
                    bestScore = score
                    bestNode = clickable ?: node
                    bestLabel = field.substringBefore(",").trim().take(24)
                }
            }
        }

        val target = bestNode ?: return false
        return performTapOnNode(target, bestLabel)
    }

    private fun normalizeAppLabel(raw: String): String {
        return raw.lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Scans all visible app icons and folders on the active Home/Drawer page along with
     * their normalized screen position and dock flag so MACdive learns where every app lives.
     */
    fun scanVisibleLauncherIcons(): List<ScannedIconItem> {
        if (isGuardBlocking()) return emptyList()
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }
        if (allNodes.isEmpty()) return emptyList()

        val (screenW, screenH) = getScreenDimensions()
        val seen = LinkedHashMap<String, ScannedIconItem>()

        for (node in allNodes) {
            if (!node.isVisibleToUser || node.isEditable) continue
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() < 32 || rect.height() < 32) continue
            if (rect.width() > screenW * 0.45f || rect.height() > screenH * 0.25f) continue
            if (rect.centerY() < screenH * 0.05f || rect.centerY() > screenH * 0.96f) continue

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val rawLabel = (if (text.isNotEmpty()) text else desc).substringBefore(",").trim()
            if (rawLabel.length < 2 || rawLabel.length > 32) continue

            val norm = normalizeAppLabel(rawLabel)
            if (norm.length < 2) continue
            if (norm in ignoredLauncherLabels) continue

            val isFolder = desc.contains("folder", ignoreCase = true) ||
                node.className?.toString()?.contains("Folder", ignoreCase = true) == true
            val normX = (rect.centerX() / screenW).coerceIn(0f, 1f)
            val normY = (rect.centerY() / screenH).coerceIn(0f, 1f)
            val isDock = normY >= 0.80f

            if (!seen.containsKey(norm)) {
                seen[norm] = ScannedIconItem(
                    label = rawLabel,
                    normX = normX,
                    normY = normY,
                    isDock = isDock,
                    isFolder = isFolder,
                )
            }
        }
        return seen.values.toList()
    }

    /**
     * Compact stable fingerprint of the currently visible launcher page's icons.
     * Used to detect immediately when a swipe hits the last Home screen page!
     */
    fun getVisiblePageFingerprint(): String {
        val icons = scanVisibleLauncherIcons()
        if (icons.isEmpty()) return ""
        return icons.filter { !it.isDock }
            .map { normalizeAppLabel(it.label) }
            .distinct()
            .sorted()
            .joinToString("|")
    }

    /**
     * Finds and clicks a visible Home screen folder by exact/normalized name so MACdive can
     * open the folder with the glowing mouse cursor and click the target app inside.
     */
    fun findAndClickVisibleFolder(folderName: String): Boolean {
        val targetNorm = normalizeAppLabel(folderName)
        if (targetNorm.isEmpty()) return false
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }
        val (screenW, screenH) = getScreenDimensions()

        for (node in allNodes) {
            if (!node.isVisibleToUser || node.isEditable) continue
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() < 40 || rect.height() < 40 || rect.width() > screenW * 0.45f) continue
            if (rect.centerY() < screenH * 0.05f || rect.centerY() > screenH * 0.96f) continue
            val text = normalizeAppLabel(node.text?.toString().orEmpty())
            val desc = normalizeAppLabel(node.contentDescription?.toString().orEmpty())
            if (text == targetNorm || desc == targetNorm || desc.startsWith("$targetNorm folder")) {
                val clickable = findClickableAncestor(node) ?: if (node.isClickable) node else node
                return performTapOnNode(clickable, folderName)
            }
        }
        return false
    }

    private val ignoredLauncherLabels = setOf(
        "search", "google search", "voice search", "lens", "home", "back", "recents",
        "overview", "all apps", "apps", "page", "indicator", "close", "done",
    )

    private val knownLauncherKeywords = listOf(
        "launcher",
        "miui.home",
        "trebuchet",
        "quickstep",
        "nexuslauncher",
        "sec.android.app.launcher",
        "oppo.launcher",
        "vivo.launcher",
        "bbk.launcher",
        "nothing.launcher",
        "oneplus.launcher",
        "hilauncher",
        "transsion.hilauncher",
        "lawnchair",
        "nova",
        "home",
    )

    fun clickByQueryResult(rawQuery: String): Pair<Boolean, String> {
        if (isGuardBlocking()) {
            return false to "Blocked: protected banking/UPI app is open."
        }
        val query = rawQuery.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return false to "Tell me which button or item to click."

        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }

        if (allNodes.isEmpty()) {
            return false to "No active screen content found right now."
        }

        val ordinalIndex = when {
            query.contains("first") || query.contains("pehla") || query.contains("1st") -> 0
            query.contains("second") || query.contains("doosra") || query.contains("2nd") -> 1
            query.contains("third") || query.contains("teesra") || query.contains("3rd") -> 2
            query.contains("fourth") || query.contains("chautha") || query.contains("4th") -> 3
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
                bestLabel = (target.text ?: target.contentDescription)?.toString()?.trim().orEmpty()
                    .ifEmpty { "Item ${ordinalIndex + 1}" }
                bestScore = 100
            }
        }

        if (bestNode == null) {
            val queryTokens = query.split(Regex("\\s+")).filter { it.length >= 2 }
            for (node in allNodes) {
                if (!node.isVisibleToUser) continue
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    node.hintText?.toString()?.trim().orEmpty()
                } else {
                    ""
                }
                val resId = node.viewIdResourceName?.substringAfterLast("/")?.replace("_", " ").orEmpty()
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() <= 0 || rect.height() <= 0 || rect.centerY() < 0 || rect.centerY() > screenH) continue

                val candidates = listOf(text, desc, hint, resId)
                var score = 0
                var matchedLabel = text.ifEmpty { desc.ifEmpty { hint.ifEmpty { resId } } }

                for (field in candidates) {
                    val f = field.lowercase(Locale.ROOT)
                    if (f.isEmpty()) continue
                    val fieldScore = when {
                        f == query -> 100
                        f.startsWith(query) -> 88
                        f.contains(query) -> 74
                        query.contains(f) && f.length >= 3 -> 58
                        queryTokens.isNotEmpty() && queryTokens.all { f.contains(it) } -> 68
                        queryTokens.any { f.contains(it) } -> 36
                        else -> 0
                    }
                    if (fieldScore > score) {
                        score = fieldScore
                        if (field.isNotBlank()) matchedLabel = field
                    }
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

        val targetNode = bestNode ?: return false to "Couldn't find \"$rawQuery\" on the current screen."
        val ok = performTapOnNode(targetNode, bestLabel)
        return ok to if (ok) "Tapping $bestLabel." else "Could not tap $bestLabel."
    }

    fun clickByQuery(rawQuery: String): String = clickByQueryResult(rawQuery).second

    private fun performTapOnNode(targetNode: AccessibilityNodeInfo, label: String): Boolean {
        val bounds = Rect()
        targetNode.getBoundsInScreen(bounds)
        val (screenW, screenH) = getScreenDimensions()
        val hasValidBounds = bounds.width() > 8 && bounds.height() > 8 &&
            bounds.bottom > 0 && bounds.top < screenH &&
            bounds.right > 0 && bounds.left < screenW
        if (!hasValidBounds) {
            return runCatching { targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
        }
        val cx = bounds.centerX().toFloat().coerceIn(24f, screenW - 24f)
        val cy = bounds.centerY().toFloat().coerceIn(24f, screenH - 24f)

        CursorAgentBus.emit(CursorAgentEvent.MoveAndTap(cx, cy, "Tap: ${label.take(24)}", Rect(bounds)))

        mainHandler.postDelayed({
            if (!isGuardBlocking()) {
                val dispatched = dispatchTapAt(
                    x = cx,
                    y = cy,
                    onCancelled = {
                        runCatching { targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                    },
                )
                if (!dispatched) {
                    runCatching { targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                }
            }
        }, 300L)
        return true
    }

    fun typeText(textToType: String, submit: Boolean = false, targetNodeId: Int? = null): String {
        if (isGuardBlocking()) {
            return "Blocked: typing disabled inside protected banking/UPI app."
        }
        val value = textToType.trim()
        if (value.isEmpty()) return "Tell me what to type."

        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        getActiveRoots().forEach { collectNodes(it, allNodes) }

        val target = (targetNodeId?.let { lastSnapshotNodes[it] }?.takeIf { it.isEditable })
            ?: allNodes.firstOrNull { it.isVisibleToUser && it.isEditable && it.isFocused }
            ?: allNodes.firstOrNull { node ->
                if (!node.isVisibleToUser || !node.isEditable) return@firstOrNull false
                val id = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
                id.contains("search") || id.contains("query") || id.contains("input") || id.contains("edit")
            }
            ?: allNodes.firstOrNull { it.isVisibleToUser && it.isEditable }

        if (target == null) {
            // Smart fallback: tap Search button/icon first if user wants to type a search
            val (clickedSearch, _) = clickByQueryResult("search")
            if (clickedSearch) {
                mainHandler.postDelayed({
                    if (!isGuardBlocking()) {
                        val refreshed = mutableListOf<AccessibilityNodeInfo>()
                        getActiveRoots().forEach { collectNodes(it, refreshed) }
                        val newInput = refreshed.firstOrNull { it.isVisibleToUser && it.isEditable }
                        if (newInput != null) {
                            setTextAndOptionallySubmit(newInput, value, submit)
                        }
                    }
                }, 480L)
                return "Opening search and typing \"$value\"."
            }
            return "No text box found on the current screen."
        }

        val bounds = Rect()
        target.getBoundsInScreen(bounds)
        val (screenW, screenH) = getScreenDimensions()
        val cx = bounds.centerX().toFloat().coerceIn(24f, screenW - 24f)
        val cy = bounds.centerY().toFloat().coerceIn(24f, screenH - 24f)

        CursorAgentBus.emit(CursorAgentEvent.MoveAndTap(cx, cy, "Typing…", Rect(bounds)))

        mainHandler.postDelayed({
            if (!isGuardBlocking()) {
                setTextAndOptionallySubmit(target, value, submit)
            }
        }, 260L)

        return "Typing \"$value\"."
    }

    private fun setTextAndOptionallySubmit(target: AccessibilityNodeInfo, value: String, submit: Boolean) {
        runCatching {
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                mainHandler.postDelayed({
                    runCatching {
                        target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    }
                }, 200L)
            }
        }
    }

    fun scrollOrSwipe(direction: String): String {
        if (isGuardBlocking()) {
            return "Blocked: gestures disabled inside protected banking/UPI app."
        }
        val dir = direction.uppercase(Locale.ROOT)
        val (w, h) = getScreenDimensions()
        val (sx, sy, ex, ey, label) = when (dir) {
            "DOWN", "NEXT_REEL" -> listOf(w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f) to if (dir == "NEXT_REEL") "Next reel" else "Scroll down"
            "UP", "PREV_REEL" -> listOf(w * 0.5f, h * 0.26f, w * 0.5f, h * 0.80f) to if (dir == "PREV_REEL") "Previous reel" else "Scroll up"
            "LEFT" -> listOf(w * 0.84f, h * 0.5f, w * 0.16f, h * 0.5f) to "Swipe left"
            "RIGHT" -> listOf(w * 0.16f, h * 0.5f, w * 0.84f, h * 0.5f) to "Swipe right"
            else -> listOf(w * 0.5f, h * 0.74f, w * 0.5f, h * 0.26f) to "Scroll down"
        }.let { (coords, lbl) -> Quintuple(coords[0], coords[1], coords[2], coords[3], lbl) }

        CursorAgentBus.emit(CursorAgentEvent.SwipeGesture(sx, sy, ex, ey, label))

        val performScrollFallback: () -> Unit = {
            if (dir == "DOWN" || dir == "UP" || dir == "NEXT_REEL" || dir == "PREV_REEL") {
                val allNodes = mutableListOf<AccessibilityNodeInfo>()
                getActiveRoots().forEach { collectNodes(it, allNodes) }
                val scrollable = allNodes.firstOrNull { it.isVisibleToUser && it.isScrollable }
                val scrollAction = if (dir == "DOWN" || dir == "NEXT_REEL") {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                }
                runCatching { scrollable?.performAction(scrollAction) }
            }
        }

        mainHandler.postDelayed({
            if (!isGuardBlocking()) {
                val ok = dispatchSwipe(
                    sx = sx,
                    sy = sy,
                    ex = ex,
                    ey = ey,
                    durationMs = if (dir.contains("REEL")) 260L else 360L,
                    onCancelled = performScrollFallback,
                )
                if (!ok) {
                    performScrollFallback()
                }
            }
        }, 110L)

        return "$label."
    }

    fun runCursorDemo(): String {
        val (w, h) = getScreenDimensions()
        CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
        val target1 = Rect((w * 0.14f).toInt(), (h * 0.28f).toInt(), (w * 0.48f).toInt(), (h * 0.36f).toInt())
        val target2 = Rect((w * 0.52f).toInt(), (h * 0.42f).toInt(), (w * 0.88f).toInt(), (h * 0.50f).toInt())
        CursorAgentBus.emit(CursorAgentEvent.MoveOnly(target1.exactCenterX(), target1.exactCenterY(), "Scanning UI…", target1))
        mainHandler.postDelayed({
            CursorAgentBus.emit(CursorAgentEvent.MoveAndTap(target2.exactCenterX(), target2.exactCenterY(), "Target locked", target2))
        }, 560L)
        mainHandler.postDelayed({
            CursorAgentBus.emit(CursorAgentEvent.SwipeGesture(w * 0.5f, h * 0.68f, w * 0.5f, h * 0.36f, "Scroll ready", 420L))
        }, 1350L)
        mainHandler.postDelayed({
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
        }, 2150L)
        return "Live cursor ready. Say click, type, or scroll on any app."
    }

    fun readVisibleScreen(): String {
        if (isGuardBlocking()) {
            return "Screen reading paused inside protected banking/UPI app."
        }
        val snapshot = captureScreenSnapshot(maxElements = 24)
        val buttons = snapshot.elements
            .filter { it.isClickable || it.isEditable }
            .map { it.label }
            .filter { it.length in 2..30 }
            .distinct()
            .take(6)
        val texts = snapshot.elements
            .filter { !it.isClickable && !it.isEditable }
            .map { it.label }
            .filter { it.length in 3..42 && it !in buttons }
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

    private fun dispatchTapAt(
        x: Float,
        y: Float,
        onCancelled: (() -> Unit)? = null,
    ): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 65L))
            .build()
        val callback = if (onCancelled != null) {
            object : GestureResultCallback() {
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onCancelled()
                }
            }
        } else {
            null
        }
        return try {
            dispatchGesture(gesture, callback, mainHandler)
        } catch (_: Exception) {
            false
        }
    }

    private fun dispatchSwipe(
        sx: Float,
        sy: Float,
        ex: Float,
        ey: Float,
        durationMs: Long,
        onCancelled: (() -> Unit)? = null,
    ): Boolean {
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        val callback = if (onCancelled != null) {
            object : GestureResultCallback() {
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onCancelled()
                }
            }
        } else {
            null
        }
        return try {
            dispatchGesture(gesture, callback, mainHandler)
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
