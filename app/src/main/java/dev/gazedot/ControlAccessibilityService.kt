package dev.gazedot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ControlAccessibilityService : AccessibilityService() {
    private val applicationWindow = ApplicationWindowTracker()
    private var writing: WritingController? = null
    private var busy=false
    private var navigationTargetActive = false
    private var lastDwellPoint: Pair<Double, Double>? = null
    private var lastDwellKey: String? = null
    private val navigationRegions = NavigationRegionsCache()
    private var systemNavigation = emptyList<Pair<Float, Int>>()
    private var systemNavigationAt = -1000L
    private val handler=Handler(Looper.getMainLooper())
    // Window context for the launcher-only app-drawer target. Refreshed from window events,
    // never per gaze frame.
    private var focusedApplication: ApplicationWindowKey? = null
    private var inputMethodVisible = false
    private var launcherPackage: String? = null
    private var launcherCheckedAt: Long? = null
    // Package where NoTouch last requested the app drawer. Its target stays hidden until an
    // explicit Back/Home/Recents request or until the user leaves that package, because the
    // drawer may now be open and the launcher state is no longer known.
    private var drawerRequestedIn: String? = null
    private var drawerGeneration = 0L
    override fun onServiceConnected() {
        instance=this
        navigationRegions.clear()
        writing?.close()
        writing = WritingController(this)
        busy = false
        drawerRequestedIn = null
        refreshWindowContext()
        applicationWindow.changed(focusedApplication)
        TrackerState.accessibilityConnected()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        writing?.onEvent(event)
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Scrolling can emit WINDOW_STATE_CHANGED without leaving the app/window.
            // Cancel stale clicks in that case, but keep the user's wink-selected mode.
            refreshWindowContext()
            if (applicationWindow.changed(focusedApplication)) TrackerState.cancelActions?.invoke()
            else revalidatePendingTarget()
        } else if (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // Keyboard/shade visibility only refreshes launcher context; it never cancels here.
            refreshWindowContext()
        } else if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            event?.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            // App content updates do not change the system navigation buttons.
            revalidatePendingTarget()
        }
    }
    @Suppress("DEPRECATION")
    private fun refreshWindowContext() {
        val visibleWindows = windows
        var focused: ApplicationWindowKey? = null
        var keyboard = false
        try {
            for (window in visibleWindows) {
                if (window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD) keyboard = true
                if (focused != null || window.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION ||
                    !window.isFocused) continue
                val root = window.root ?: continue
                try { focused = root.packageName?.toString()?.let { ApplicationWindowKey(it, window.id) } }
                finally { root.recycle() }
            }
        } finally { visibleWindows.forEach { it.recycle() } }
        val current = focused
        focusedApplication = current
        inputMethodVisible = keyboard
        // A transient null focus during the Home animation is not "leaving the launcher".
        if (drawerRequestedIn != null && current != null && current.packageName != drawerRequestedIn) drawerRequestedIn = null
    }

    /** The user's default HOME app, resolved by Android. A chooser/unset default is unsupported. */
    @Suppress("DEPRECATION")
    private fun defaultLauncher(): String? {
        val now = android.os.SystemClock.uptimeMillis()
        if (refreshDue(now, launcherCheckedAt, 5_000)) {
            launcherCheckedAt = now
            launcherPackage = AppDrawerSettings.launcherOrNull(runCatching {
                packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME),
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            }.getOrNull())
        }
        return launcherPackage
    }

    private fun appDrawerTargetAvailable() = AppDrawerSettings.targetAvailable(defaultLauncher(),
        focusedApplication?.packageName, inputMethodVisible, allowed(), drawerRequestedIn != null)

    /** Screen-pixel bounds of the visible 앱 목록 target, or null when it is not offered. */
    fun appDrawerTarget(): AppsRegion? {
        if (!appDrawerTargetAvailable()) return null
        // Same formula as the hit region; computed directly so drawing never refreshes the
        // navigation cache (whose three-button fallback depends on the current gaze row).
        val bounds = DisplaySpace.bounds(this)
        val density = resources.displayMetrics.density
        return AppsRegion.forDisplay(bounds.width(), bounds.height(), BottomScrollBand.forDisplay(
            bounds.height(), DisplaySpace.navigationBarBottomInset(this), density), density)
    }

    private fun revalidatePendingTarget() {
        if (navigationTargetActive) return
        val oldKey = lastDwellKey
        val currentKey = lastDwellPoint?.let { resolveDwellTargetKey(it) }
        if (oldKey == null || oldKey != currentKey) TrackerState.cancelPendingClick?.invoke()
    }

    /** Local identity only: label fingerprints stay in memory and are never uploaded. */
    @Suppress("DEPRECATION")
    fun dwellTargetKey(point: Pair<Double, Double>): String? {
        lastDwellPoint = point
        return resolveDwellTargetKey(point).also { lastDwellKey = it }
    }

    @Suppress("DEPRECATION")
    private fun resolveDwellTargetKey(point: Pair<Double, Double>): String? {
        navigationTargetActive = false
        if (!allowed()) return null
        val bounds = DisplaySpace.bounds(this)
        val screenX = point.first * bounds.width()
        val screenY = point.second * bounds.height()
        navigationTarget(screenX, screenY, bounds)?.let {
            navigationTargetActive = true
            return it.key
        }
        val x = screenX.toInt()
        val y = screenY.toInt()
        // The keyboard is a separate accessibility window, not a child of the message app.
        val visibleWindows = windows
        val keyboardRoot = try {
            visibleWindows.firstOrNull { window ->
                window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                    android.graphics.Rect().let { window.getBoundsInScreen(it); it.contains(x, y) }
            }?.root
        } finally { visibleWindows.forEach { it.recycle() } }
        val root = keyboardRoot ?: rootInActiveWindow ?: return null
        var bestArea = Long.MAX_VALUE
        var key: String? = null
        var visits = 0
        val screen = "${root.packageName}|${root.windowId}"
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (++visits > 350 || depth > 20 || !node.isVisibleToUser) return
            val rect = android.graphics.Rect()
            node.getBoundsInScreen(rect)
            if (node.isEnabled && (node.isClickable || node.isEditable) && rect.contains(x, y)) {
                val area = rect.width().toLong() * rect.height()
                if (area < bestArea) {
                    bestArea = area
                    // A suggestion can change text without moving. Keep only a local
                    // fingerprint so it must earn a fresh dwell after replacement.
                    key = "$screen|${node.viewIdResourceName}|${node.className}|$rect|${node.text?.toString()?.hashCode()}|${node.contentDescription?.toString()?.hashCode()}"
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { visit(child, depth + 1) } finally { child.recycle() }
            }
        }
        return try { visit(root, 0); key } finally { root.recycle() }
    }
    private fun reportInterrupted() {
        TrackerState.accessibilityDisconnected()
    }
    override fun onInterrupt() { drawerGeneration++; writing?.hide(); reportInterrupted() }
    override fun onDestroy() {
        drawerGeneration++
        writing?.close(); writing = null
        if (instance === this) {
            instance = null
            reportInterrupted()
        }
        handler.removeCallbacksAndMessages(null); super.onDestroy()
    }
    private fun allowed()=TrackerState.externalActionsAllowed() && !TrackerState.speaking
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        navigationRegions.clear()
        systemNavigationAt = -1000L
        systemNavigation = emptyList()
        navigationTargetActive = false
    }
    private fun regions(bounds: android.graphics.Rect, y: Double): NavigationRegions =
        navigationRegions.get(android.os.SystemClock.uptimeMillis(), bounds.width(), bounds.height()) {
            val modeId = resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
            // Do not convert a gesture handle or two-button mode into three buttons.
            val threeButtons = (modeId != 0 && runCatching { resources.getInteger(modeId) == 0 }.getOrDefault(false)) ||
                (y >= bounds.height()*.9 && navigationAction(0) != null)
            val inset = DisplaySpace.navigationBarBottomInset(this)
            val density = resources.displayMetrics.density
            val bottomScrollBand = BottomScrollBand.forDisplay(bounds.height(), inset, density)
            val statusInset = DisplaySpace.statusBarTopInset(this)
            NavigationRegions(bounds.width(), bounds.height(), inset, threeButtons, bottomScrollBand,
                statusInset, TopScrollBand.forDisplay(bounds.height(), statusInset, density),
                AppsRegion.forDisplay(bounds.width(), bounds.height(), bottomScrollBand, density))
        }
    private fun navigationTarget(x: Double, y: Double,
        bounds: android.graphics.Rect = DisplaySpace.bounds(this)): NavigationRegions.Target? =
        regions(bounds, y).target(x, y, appDrawerTargetAvailable())
    /** Resolve actual System UI order; Samsung can swap back and recents. */
    @Suppress("DEPRECATION")
    private fun navigationAction(column: Int): Int? {
        val now = android.os.SystemClock.uptimeMillis()
        if (now-systemNavigationAt >= 1000) {
            systemNavigationAt = now
            val found = mutableMapOf<Int, Float>()
            val bounds = DisplaySpace.bounds(this)
            val top = bounds.height()-DisplaySpace.navigationBarBottomInset(this)
            val visible = windows
            var visits = 0
            fun visit(node: AccessibilityNodeInfo, depth: Int) {
                if (++visits > 100 || depth > 12 || !node.isVisibleToUser) return
                val rect = android.graphics.Rect().also { node.getBoundsInScreen(it) }
                val action = when (node.viewIdResourceName?.substringAfterLast('/')) {
                    "back" -> GLOBAL_ACTION_BACK
                    "home" -> GLOBAL_ACTION_HOME
                    "recent_apps", "recents" -> GLOBAL_ACTION_RECENTS
                    else -> null
                }
                if (action != null && node.isEnabled && rect.width()>0 && rect.height()>0 &&
                    rect.centerY() >= top && rect.centerY() < bounds.height()) found[action]=rect.exactCenterX()
                for (i in 0 until node.childCount) {
                    val child=node.getChild(i) ?: continue
                    try { visit(child,depth+1) } finally { child.recycle() }
                }
            }
            try {
                for (window in visible) {
                    if (window.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) continue
                    val root=window.root ?: continue
                    try {
                        if (root.packageName?.toString()=="com.android.systemui") visit(root,0)
                    } finally { root.recycle() }
                }
            } finally { visible.forEach { it.recycle() } }
            systemNavigation = orderedSystemNavigation(found)
        }
        return systemNavigation.getOrNull(column)?.second
    }
    /**
     * Dispatch one dwell selection. Returns what was requested, or null if blocked/rejected.
     * A non-null result means Android accepted the request; it does not prove the outcome.
     */
    fun request(x: Float, y: Float): ControlRequest? {
        if(!allowed() || busy) { NoTouchTelemetry.event("control_result",mapOf("action" to "click","result" to "blocked")); return null }
        val navigation = navigationTarget(x.toDouble(),y.toDouble())
        val action = navigation?.takeIf { it.kind == NavigationRegions.Kind.BUTTON }?.let { navigationAction(it.column) }
        val request = routeSelection(navigation, when (action) {
            GLOBAL_ACTION_BACK -> ControlRequest.BACK
            GLOBAL_ACTION_HOME -> ControlRequest.HOME
            GLOBAL_ACTION_RECENTS -> ControlRequest.RECENTS
            else -> null
        })
        return when (request) {
            ControlRequest.BACK, ControlRequest.HOME, ControlRequest.RECENTS -> {
                val ok = performGlobalAction(action!!)
                NoTouchTelemetry.event("control_result",mapOf("action" to "navigation", "direction" to action.toString(),
                    "result" to if(ok) "accepted" else "rejected"))
                // An explicit system navigation re-establishes a known launcher state.
                if (ok) drawerRequestedIn = null
                request.takeIf { ok }
            }
            ControlRequest.NOTIFICATIONS -> {
                // A system panel request, never a swipe: nothing can land on the opened shade.
                NoTouchTelemetry.event("control_result",mapOf("action" to "notifications","result" to "requested"))
                val ok = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                NoTouchTelemetry.event("control_result",mapOf("action" to "notifications","result" to if(ok) "accepted" else "rejected"))
                request.takeIf { ok }
            }
            ControlRequest.APP_DRAWER -> request.takeIf { requestAppDrawer() }
            ControlRequest.CLICK -> {
                val ok = gesture(Path().apply { moveTo(navigation?.x ?: x,navigation?.y ?: y) },80,"click")
                // A navigation-button cell tap (no observed System UI row) is still explicit navigation.
                if (ok && navigation?.kind == NavigationRegions.Kind.BUTTON) drawerRequestedIn = null
                request.takeIf { ok }
            }
        }
    }

    /** Stage 1: Home returns the verified launcher to its workspace. Stage 2 re-verifies first. */
    private fun requestAppDrawer(): Boolean {
        val launcher = focusedApplication?.packageName
        if (!appDrawerTargetAvailable() || launcher == null) {
            NoTouchTelemetry.event("control_result",mapOf("action" to "app_drawer_home","result" to "blocked")); return false
        }
        val ok = performGlobalAction(GLOBAL_ACTION_HOME)
        NoTouchTelemetry.event("control_result",mapOf("action" to "app_drawer_home","result" to if(ok) "accepted" else "rejected"))
        if (!ok) return false
        drawerRequestedIn = launcher
        val generation = ++drawerGeneration
        handler.postDelayed({ continueAppDrawer(generation) }, AppDrawerSettings.HOME_SETTLE_MS)
        return true
    }

    private fun continueAppDrawer(generation: Long) {
        if (generation != drawerGeneration || instance !== this) return
        refreshWindowContext()
        if (!AppDrawerSettings.swipeAllowed(defaultLauncher(), focusedApplication?.packageName,
                inputMethodVisible, allowed(), busy)) {
            // Pause, help, recovery, a keyboard or another app makes the context ambiguous.
            NoTouchTelemetry.event("control_result",mapOf("action" to "app_drawer","result" to "cancelled_context"))
            TrackerState.actionStatus = "앱 목록 요청을 취소했어요"
            return
        }
        val bounds = DisplaySpace.bounds(this)
        val swipe = AppDrawerSettings.swipe(bounds.width(), bounds.height())
        gesture(Path().apply {
            moveTo(swipe.from.first.toFloat(), swipe.from.second.toFloat())
            lineTo(swipe.to.first.toFloat(), swipe.to.second.toFloat())
        }, swipe.durationMs, "app_drawer", "UP")
    }
    fun scroll(direction: ScrollDirection, width: Int, height: Int): Boolean {
        if(!allowed() || busy) { NoTouchTelemetry.event("control_result",mapOf("action" to "scroll","result" to "blocked","direction" to direction.name)); return false }
        val swipe = ScrollSettings.swipe(direction, width, height)
        return gesture(Path().apply {
            moveTo(swipe.from.first.toFloat(), swipe.from.second.toFloat())
            lineTo(swipe.to.first.toFloat(), swipe.to.second.toFloat())
        }, swipe.durationMs,"scroll",direction.name)
    }
    private fun gesture(path: Path, duration: Long, action: String, direction: String = "none"): Boolean {
        val began=android.os.SystemClock.uptimeMillis()
        fun record(result:String) { NoTouchTelemetry.event("control_result",mapOf("action" to action,
            "direction" to direction,"result" to result,"duration_ms" to (android.os.SystemClock.uptimeMillis()-began))) }
        record("requested")
        val description=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,duration)).build()
        busy=true
        val accepted=runCatching { dispatchGesture(description,object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { busy=false; record("completed") }
            override fun onCancelled(g: GestureDescription?) { busy=false; record("cancelled"); TrackerState.actionStatus="시스템에서 동작을 취소했습니다" }
        },handler) }.getOrDefault(false)
        if(!accepted) { busy=false; record("rejected") }
        return accepted
    }
    @Suppress("DEPRECATION")
    fun focusedEditor(): AccessibilityNodeInfo? {
        if(!allowed()) return null
        val root=rootInActiveWindow ?: return null
        val node=root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        root.recycle()
        if(node!=null && node.isEditable && node.isEnabled && node.isVisibleToUser && !node.isPassword) return node
        node?.recycle(); return null
    }
    @Suppress("DEPRECATION")
    fun insert(target: AccessibilityNodeInfo, original: String, start: Int, end: Int, spoken: String): Boolean {
        if(!allowed()) return false
        val current=focusedEditor() ?: return false
        try {
            if(current!=target || !target.refresh() || target.text?.toString().orEmpty()!=original ||
                (target.textSelectionStart>=0 && target.textSelectionStart!=start) ||
                (target.textSelectionEnd>=0 && target.textSelectionEnd!=end)) return false
            val a=start.coerceIn(0,original.length); val b=end.coerceIn(a,original.length)
            val newText=original.substring(0,a)+spoken+original.substring(b)
            val ok=target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,newText)
            })
            if(ok) target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION,Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,a+spoken.length)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,a+spoken.length)
            })
            return ok
        } finally { current.recycle() }
    }
    companion object { var instance: ControlAccessibilityService?=null; private set }
}
