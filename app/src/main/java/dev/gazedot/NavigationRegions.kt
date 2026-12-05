package dev.gazedot

/** Invisible hit regions confined to the bottom three-button navigation bar. */
internal class NavigationRegions(private val width: Int, private val height: Int,
    private val inset: Int, private val threeButtons: Boolean, private val bottomScrollBand: BottomScrollBand) {
    data class Target(val column: Int, val x: Float, val y: Float) {
        val key get() = "system-navigation:$column"
    }
    fun target(x: Double, y: Double): Target? {
        if (!threeButtons || width <= 0 || height <= 0 || inset <= 0 || inset >= height ||
            !x.isFinite() || !y.isFinite() || x !in 0.0..width.toDouble() ||
            y !in (height-inset).toDouble()..height.toDouble()) return null
        val horizontalFraction = x / width
        if (bottomScrollBand.contains(horizontalFraction, y / height)) return null
        val column = (horizontalFraction * 3).toInt().coerceIn(0,2)
        // Tap the visible button row, not the screen's last pixel or icon perimeter.
        // Preserve the phone's own left/right button order instead of assuming it.
        return Target(column, ((column+.5)*width/3).toFloat(), (height-inset/2.0).toFloat())
    }
}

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
