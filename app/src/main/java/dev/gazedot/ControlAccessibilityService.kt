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
    override fun onServiceConnected() {
        instance=this
        navigationRegions.clear()
        writing?.close()
        writing = WritingController(this)
        busy = false
        applicationWindow.changed(focusedApplicationWindow())
        TrackerState.accessibilityConnected()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        writing?.onEvent(event)
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Scrolling can emit WINDOW_STATE_CHANGED without leaving the app/window.
            // Cancel stale clicks in that case, but keep the user's wink-selected mode.
            if (applicationWindow.changed(focusedApplicationWindow())) TrackerState.cancelActions?.invoke()
            else revalidatePendingTarget()
        } else if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            event?.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            // App content updates do not change the system navigation buttons.
            revalidatePendingTarget()
        }
    }
    @Suppress("DEPRECATION")
    private fun focusedApplicationWindow(): ApplicationWindowKey? {
        val visibleWindows = windows
        return try {
            val window = visibleWindows.firstOrNull {
                it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
            } ?: return null
            val root = window.root ?: return null
            try { root.packageName?.toString()?.let { ApplicationWindowKey(it, window.id) } }
            finally { root.recycle() }
        } finally { visibleWindows.forEach { it.recycle() } }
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
    override fun onInterrupt() { writing?.hide(); reportInterrupted() }
    override fun onDestroy() {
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
    private fun navigationTarget(x: Double, y: Double,
        bounds: android.graphics.Rect = DisplaySpace.bounds(this)): NavigationRegions.Target? {
        val regions = navigationRegions.get(android.os.SystemClock.uptimeMillis(), bounds.width(), bounds.height()) {
            val modeId = resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
            // Do not convert a gesture handle or two-button mode into three buttons.
            val threeButtons = (modeId != 0 && runCatching { resources.getInteger(modeId) == 0 }.getOrDefault(false)) ||
                (y >= bounds.height()*.9 && navigationAction(0) != null)
            val inset = DisplaySpace.navigationBarBottomInset(this)
            val bottomScrollBand = BottomScrollBand.forDisplay(bounds.height(), inset, resources.displayMetrics.density)
            NavigationRegions(bounds.width(), bounds.height(), inset, threeButtons, bottomScrollBand)
        }
        return regions.target(x,y)
    }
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
    fun tap(x: Float, y: Float): Boolean {
        if(!allowed() || busy) { NoTouchTelemetry.event("control_result",mapOf("action" to "click","result" to "blocked")); return false }
        val navigation = navigationTarget(x.toDouble(),y.toDouble())
        val action = navigation?.let { navigationAction(it.column) }
        if (action != null) {
            val ok = performGlobalAction(action)
            NoTouchTelemetry.event("control_result",mapOf("action" to "navigation", "direction" to action.toString(),
                "result" to if(ok) "accepted" else "rejected"))
            return ok
        }
        return gesture(Path().apply { moveTo(navigation?.x ?: x,navigation?.y ?: y) },80,"click")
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
