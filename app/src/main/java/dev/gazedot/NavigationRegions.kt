package dev.gazedot

/** Invisible hit regions confined to the bottom three-button navigation bar. */
internal class NavigationRegions(private val width: Int, private val height: Int,
    private val inset: Int, private val threeButtons: Boolean) {
    data class Target(val column: Int, val x: Float, val y: Float) {
        val key get() = "system-navigation:$column"
    }
    fun target(x: Double, y: Double): Target? {
        if (!threeButtons || width <= 0 || height <= 0 || inset <= 0 || inset >= height ||
            !x.isFinite() || !y.isFinite() || x !in 0.0..width.toDouble() ||
            y !in (height-inset).toDouble()..height.toDouble()) return null
        val column = (x / width * 3).toInt().coerceIn(0,2)
        // Tap the visible button row, not the screen's last pixel or icon perimeter.
        // Preserve the phone's own left/right button order instead of assuming it.
        return Target(column, ((column+.5)*width/3).toFloat(), (height-inset/2.0).toFloat())
    }
}
