package dev.gazedot

import kotlin.math.roundToInt

internal data class BottomScrollBand(val startFraction: Double, val endFraction: Double, val centerPx: Int) {
    fun contains(x: Double, y: Double): Boolean = coversX(x) && y in startFraction..endFraction

    companion object {
        fun coversX(x: Double): Boolean = x in .1.. .9

        fun forDisplay(heightPx: Int, navigationInsetPx: Int, density: Float): BottomScrollBand {
            val height = heightPx.coerceAtLeast(1)
            val gap = (8 * density).roundToInt().coerceAtLeast(1)
            val bottom = (height - navigationInsetPx.coerceAtLeast(0) - gap).coerceIn(1, height)
            val bandHeight = (48 * density).roundToInt().coerceAtLeast(1).coerceAtMost(bottom)
            val top = bottom - bandHeight
            return BottomScrollBand(top.toDouble() / height, bottom.toDouble() / height, top + bandHeight / 2)
        }
    }
}

/**
 * Content scroll-up band placed below the status bar, mirroring [BottomScrollBand] above the
 * navigation buttons. The status-bar strip itself is reserved for the notification target
 * (see [NavigationRegions]), so content scrolling and system navigation never share pixels.
 */
internal data class TopScrollBand(val startFraction: Double, val endFraction: Double, val centerPx: Int) {
    fun contains(x: Double, y: Double): Boolean = BottomScrollBand.coversX(x) && y in startFraction..endFraction

    companion object {
        fun forDisplay(heightPx: Int, statusInsetPx: Int, density: Float): TopScrollBand {
            val height = heightPx.coerceAtLeast(2)
            val gap = (8 * density).roundToInt().coerceAtLeast(1)
            val top = (statusInsetPx.coerceAtLeast(0) + gap).coerceIn(1, height - 1)
            val bandHeight = (48 * density).roundToInt().coerceAtLeast(1).coerceAtMost(height - top)
            return TopScrollBand(top.toDouble() / height, (top + bandHeight).toDouble() / height, top + bandHeight / 2)
        }
    }
}

/** Thin visible strip with a wider gaze hit region. No motion survives invalid input. */
class EdgeScrollBar(private val verticalOnly: Boolean = false) {
    var direction:ScrollDirection?=null; private set
    var ownsInput=false; private set
    var progress=0f; private set
    private var candidate:ScrollDirection?=null
    private var since=0L
    private var lastAt=0L
    private var lastInside=0L
    private var lastScroll=0L
    // Defaults keep the NoTouch home/tutorial screens unchanged; the external-app pipeline
    // sets display-derived bands so the status bar stays free for the notification target.
    private var upStart=0.0
    private var upEnd=.06
    private var downStart=.94
    private var downEnd=1.0
    internal fun setBottomBand(band: BottomScrollBand) {
        downStart = band.startFraction
        downEnd = band.endFraction
    }
    internal fun setTopBand(band: TopScrollBand) {
        upStart = band.startFraction
        upEnd = band.endFraction
    }
    fun reset(){direction=null;candidate=null;ownsInput=false;progress=0f;lastAt=0;lastScroll=0}
    fun update(at:Long,now:Long,eye:EyeState,p:Pair<Double,Double>?):ScrollDirection? {
        if(at<=lastAt || now-at !in 0..500 || eye!=EyeState.OPEN || p==null) { reset();return null }
        if(lastAt>0 && at-lastAt>500)reset()
        lastAt=at
        val next=when {
            p.first in .1.. .9 && p.second >= upStart && p.second <= upEnd -> ScrollDirection.UP
            BottomScrollBand.coversX(p.first) && p.second >= downStart && p.second <= downEnd -> ScrollDirection.DOWN
            !verticalOnly && p.second in .1.. .9 && p.first in 0.0.. .06 -> ScrollDirection.LEFT
            !verticalOnly && p.second in .1.. .9 && p.first in .94.. 1.0 -> ScrollDirection.RIGHT
            else -> null // corners deliberately have no competing directions
        }
        ownsInput=next!=null
        if(next==null){candidate=null;progress=0f;if(now-lastInside>500)direction=null;return null}
        lastInside=now
        if(next!=candidate){candidate=next;since=now;direction=null;progress=0f;return null}
        val elapsed=now-since
        if(elapsed>=300)direction=next
        progress=((elapsed-300)/500f).coerceIn(0f,1f)
        if(elapsed>=800 && (lastScroll==0L || now-lastScroll>=1100)) {lastScroll=now;return next}
        return null
    }
}
