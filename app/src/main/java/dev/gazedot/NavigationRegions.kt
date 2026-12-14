package dev.gazedot

import kotlin.math.roundToInt

/**
 * Invisible system-navigation hit regions, kept separate from the content-scroll bands:
 * - the status-bar strip at the very top requests the notification shade;
 * - the bottom three-button navigation bar maps to Back/Home/Recents (observed order);
 * - an optional, visibly drawn "앱 목록" target appears only in a verified launcher context.
 * Each region resolves to one stable dwell key, so the existing one-shot selection prevents
 * repeated requests while gaze stays on the same target.
 */
internal class NavigationRegions(private val width: Int, private val height: Int,
    private val inset: Int, private val threeButtons: Boolean, private val bottomScrollBand: BottomScrollBand,
    private val statusInset: Int = 0, private val topScrollBand: TopScrollBand? = null,
    val appsRegion: AppsRegion? = null) {
    enum class Kind { BUTTON, NOTIFICATIONS, APP_DRAWER }
    data class Target(val column: Int, val x: Float, val y: Float, val kind: Kind = Kind.BUTTON) {
        val key get() = when (kind) {
            Kind.BUTTON -> "system-navigation:$column"
            Kind.NOTIFICATIONS -> "system-navigation:notifications"
            Kind.APP_DRAWER -> "system-navigation:apps"
        }
    }

    /** Bottom edge (px, exclusive) of the notification strip; 0 when no status bar is reported. */
    val notificationStripBottom: Int get() {
        if (statusInset <= 0 || height <= 0 || statusInset >= height) return 0
        // Never reach the content-scroll band or the left/right bars (which start at 10%).
        val bandStart = topScrollBand?.let { (it.startFraction * height).toInt() } ?: statusInset
        return minOf(statusInset, bandStart, (height * .1).toInt())
    }

    fun target(x: Double, y: Double, appsAvailable: Boolean = false): Target? {
        if (width <= 0 || height <= 0 || !x.isFinite() || !y.isFinite() || x !in 0.0..width.toDouble()) return null
        val strip = notificationStripBottom
        if (strip > 0 && y >= 0.0 && y < strip)
            return Target(-1, (width / 2.0).toFloat(), (strip / 2.0).toFloat(), Kind.NOTIFICATIONS)
        if (appsAvailable) appsRegion?.takeIf { it.contains(x, y) }?.let {
            return Target(-1, it.centerX.toFloat(), it.centerY.toFloat(), Kind.APP_DRAWER)
        }
        // Include the small gap below the scroll band, never the band itself.
        val navigationTop = minOf((height-inset).toDouble(), bottomScrollBand.endFraction * height)
        if (!threeButtons || inset <= 0 || inset >= height ||
            y <= navigationTop || y > height.toDouble()) return null
        val horizontalFraction = x / width
        if (bottomScrollBand.contains(horizontalFraction, y / height)) return null
        val column = (horizontalFraction * 3).toInt().coerceIn(0,2)
        // Tap the visible button row, not the screen's last pixel or icon perimeter.
        // Preserve the phone's own left/right button order instead of assuming it.
        return Target(column, ((column+.5)*width/3).toFloat(), (height-inset/2.0).toFloat())
    }
}

/** Visible launcher-only target, centred just above the bottom content-scroll band. */
data class AppsRegion(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    fun contains(x: Double, y: Double) = x in left..right && y in top..bottom

    companion object {
        internal fun forDisplay(widthPx: Int, heightPx: Int, bottomBand: BottomScrollBand, density: Float): AppsRegion? {
            if (widthPx <= 0 || heightPx <= 0) return null
            val gap = (8 * density).roundToInt().coerceAtLeast(1)
            val bottom = bottomBand.startFraction * heightPx - gap
            val top = bottom - (48 * density).roundToInt().coerceAtLeast(1)
            // A tiny or landscape-like display has no safe space for another target.
            if (top < heightPx * .5) return null
            return AppsRegion(widthPx * .3, top, widthPx * .7, bottom)
        }
    }
}

/** What a dwell selection asked Android to do. Only the request is known here, not the outcome. */
enum class ControlRequest { CLICK, BACK, HOME, RECENTS, NOTIFICATIONS, APP_DRAWER }

/** Route a resolved region. A system button without an observed action falls back to a cell tap. */
internal fun routeSelection(target: NavigationRegions.Target?, observedButton: ControlRequest?): ControlRequest = when (target?.kind) {
    null -> ControlRequest.CLICK
    NavigationRegions.Kind.NOTIFICATIONS -> ControlRequest.NOTIFICATIONS
    NavigationRegions.Kind.APP_DRAWER -> ControlRequest.APP_DRAWER
    NavigationRegions.Kind.BUTTON -> observedButton ?: ControlRequest.CLICK
}

/** Status text for an accepted request. Wording says "요청" because dispatch is not proof of navigation. */
internal fun requestStatus(request: ControlRequest?): String = when (request) {
    null -> "선택을 실행하지 못했습니다"
    ControlRequest.CLICK -> "클릭 요청"
    ControlRequest.BACK -> "뒤로 가기 요청"
    ControlRequest.HOME -> "홈 요청"
    ControlRequest.RECENTS -> "최근 앱 요청"
    ControlRequest.NOTIFICATIONS -> "알림창 열기 요청"
    ControlRequest.APP_DRAWER -> "앱 목록 열기 요청"
}

internal fun scrollRequestStatus(direction: ScrollDirection, accepted: Boolean): String = if (!accepted) "스크롤을 실행하지 못했습니다"
    else when (direction) {
        ScrollDirection.UP -> "위로 스크롤 요청"
        ScrollDirection.DOWN -> "아래로 스크롤 요청"
        ScrollDirection.LEFT -> "왼쪽으로 스크롤 요청"
        ScrollDirection.RIGHT -> "오른쪽으로 스크롤 요청"
    }

/**
 * Launcher app-drawer request. There is no Android global action for an app drawer, so NoTouch
 * first requests Home (which returns a launcher to its workspace, closing folders or an open
 * drawer), waits, re-verifies that the default launcher is focused, then sends one upward swipe.
 * The swipe has its own geometry; content-scroll parameters are unchanged.
 */
internal object AppDrawerSettings {
    const val LABEL = "앱 목록"
    const val HOME_SETTLE_MS = 600L
    const val SWIPE_START_FRACTION = .75
    const val SWIPE_END_FRACTION = .35
    const val SWIPE_DURATION_MS = 250L
    // The chooser ("android" ResolverActivity) means no default launcher is set.
    private val UNRESOLVED = setOf("android")

    fun launcherOrNull(resolvedPackage: String?): String? =
        resolvedPackage?.takeIf { it.isNotBlank() && it !in UNRESOLVED }

    fun swipe(width: Int, height: Int) = ScrollSwipe(width / 2.0 to height * SWIPE_START_FRACTION,
        width / 2.0 to height * SWIPE_END_FRACTION, SWIPE_DURATION_MS)

    /** Whether to show/accept the 앱 목록 target. Package identity alone never sends a swipe. */
    fun targetAvailable(launcher: String?, focusedPackage: String?, inputMethodVisible: Boolean,
        actionsAllowed: Boolean, requestPending: Boolean): Boolean =
        actionsAllowed && !inputMethodVisible && !requestPending && launcher != null && focusedPackage == launcher

    /** Second stage after Home: every condition is re-read; anything ambiguous cancels the swipe. */
    fun swipeAllowed(launcher: String?, focusedPackage: String?, inputMethodVisible: Boolean,
        actionsAllowed: Boolean, gestureBusy: Boolean): Boolean =
        actionsAllowed && !gestureBusy && !inputMethodVisible && launcher != null && focusedPackage == launcher
}

/** True when a value cached at [last] (null = never) should be reloaded. Never overflows. */
internal fun refreshDue(now: Long, last: Long?, intervalMs: Long): Boolean =
    last == null || now < last || now - last >= intervalMs

/** Refresh system navigation configuration at most once a second, not per gaze frame. */
internal class NavigationRegionsCache {
    private var cached: NavigationRegions? = null
    private var width = 0
    private var height = 0
    private var refreshedAt = Long.MIN_VALUE
    fun clear() { cached = null }
    fun get(now: Long, width: Int, height: Int, load: () -> NavigationRegions): NavigationRegions {
        if (cached == null || this.width != width || this.height != height ||
            now < refreshedAt || now-refreshedAt >= 1000) {
            cached = load()
            this.width = width; this.height = height; refreshedAt = now
        }
        return cached!!
    }
}

/** Only a complete, unambiguous observed button row may authorize global actions. */
internal fun orderedSystemNavigation(buttons: Map<Int, Float>): List<Pair<Float, Int>> {
    if (buttons.size != 3 || buttons.values.any { !it.isFinite() } || buttons.values.toSet().size != 3) return emptyList()
    return buttons.map { it.value to it.key }.sortedBy { it.first }
}

/** A service/overlay can report zero insets even in explicit three-button mode. */
internal fun navigationBottomInset(reported: Int, resourceHeight: Int, mode: Int?): Int =
    if(reported>0) reported else if(mode==0) resourceHeight.coerceAtLeast(0) else 0
