package dev.gazedot

/** Only fresh, consecutive camera samples can complete a selection. */
internal class TutorialDwell {
    private var startedAt: Long? = null
    private var lastSampleAt: Long? = null
    private var lastReceivedAt: Long? = null
    var progress = 0f
        private set

    fun reset() {
        startedAt = null
        lastSampleAt = null
        lastReceivedAt = null
        progress = 0f
    }

    /** Pause without counting unobserved time. Used only by external selection. */
    fun pause(sampleAt: Long, now: Long) {
        val previous = lastReceivedAt ?: return
        startedAt = startedAt?.plus((now - previous).coerceAtLeast(0))
        lastSampleAt = sampleAt
        lastReceivedAt = now
    }

    fun expire(now: Long) {
        if (lastReceivedAt?.let { now - it > MAX_SAMPLE_GAP_MS } == true) reset()
    }

    fun update(inside: Boolean, sampleAt: Long, now: Long): Boolean {
        if (!inside || now - sampleAt !in 0..500 ||
            lastSampleAt?.let { sampleAt < it } == true) {
            reset()
            return false
        }
        expire(now)
        // UI heartbeats can read the same camera result again. Do not reset a
        // fixation or advance its clock without a newly captured observation.
        if (lastSampleAt == sampleAt) return false
        if (lastSampleAt?.let { sampleAt - it > MAX_SAMPLE_GAP_MS } == true) reset()
        // Validate capture age separately from the time spent receiving valid gaze results.
        if (startedAt == null) startedAt = now
        lastSampleAt = sampleAt
        lastReceivedAt = now
        progress = ((now - startedAt!!) / DURATION_MS.toFloat()).coerceIn(0f, 1f)
        return progress >= 1f
    }

    companion object {
        const val DURATION_MS = 1_000L
        // The existing camera emits at most ~15 fps. A missing stream must not count as a fixation.
        const val MAX_SAMPLE_GAP_MS = 500L
    }
}

/** Bounds are actual screen pixels, including the view's window/inset offset. */
internal data class TutorialButtonBounds(val left: Int, val top: Int, val width: Int, val height: Int) {
    fun contains(gaze: ScreenGaze, displayWidth: Int, displayHeight: Int, rounded: Boolean = true): Boolean {
        if (displayWidth <= 0 || displayHeight <= 0 || width <= 0 || height <= 0 ||
            !gaze.valid || gaze.x !in 0.0..1.0 || gaze.y !in 0.0..1.0) return false
        val (x, y) = DisplayCoordinates(displayWidth, displayHeight).inView(gaze, left, top)
        if (x < 0 || x >= width || y < 0 || y >= height) return false
        if (!rounded) return true
        val radius = minOf(width, height) / 2.0
        val dx = x - x.coerceIn(radius, width - radius)
        val dy = y - y.coerceIn(radius, height - radius)
        return dx * dx + dy * dy <= radius * radius
    }
}
