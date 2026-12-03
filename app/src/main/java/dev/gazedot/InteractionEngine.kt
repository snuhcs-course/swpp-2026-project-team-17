package dev.gazedot

import kotlin.math.hypot

enum class EyeState { OPEN, CLOSED, LEFT_WINK, RIGHT_WINK, UNCERTAIN, LOST }
sealed class EyeAction {
    data class Click(val point: Pair<Double, Double>) : EyeAction()
    data class Scroll(val direction: ScrollDirection) : EyeAction()
    data class ScrollMode(val enabled: Boolean) : EyeAction()
    data object Dictate : EyeAction()
    data object Cancel : EyeAction()
}

/** Dwell uses result receipt time; blink and scroll timing retains camera timestamps. */
class InteractionEngine(useBars:Boolean=false) {
    private val dwell = TutorialDwell()
    private val scroll = ScrollController(useBars)
    val bars get()=scroll.bars
    val scrollMode get() = scroll.enabled
    val progress get() = dwell.progress
    val pending get() = anchor != null

    internal fun setBottomScrollBand(band: BottomScrollBand) = scroll.setBottomBand(band)
    private var anchor: Pair<Double, Double>? = null
    private var anchorKey: String? = null
    private var selectedPoint: Pair<Double, Double>? = null
    private var selectedKey: String? = null
    private var previousFrame: Long? = null
    private var cooldownUntil = 0L
    private var interruptedAt: Long? = null
    private var lastTargetPoint: Pair<Double, Double>? = null

    private fun cancelDwell() {
        dwell.reset(); anchor = null; anchorKey = null
        interruptedAt = null; lastTargetPoint = null
    }

    private fun pauseDwell(now: Long, receivedAt: Long) {
        if (anchor == null) return
        if (interruptedAt == null) interruptedAt = receivedAt
        if (receivedAt - interruptedAt!! > 200) cancelDwell()
        else dwell.pause(now, receivedAt)
    }

    fun cancelClick() = cancelDwell()

    fun reset(preserveSelection: Boolean = false, preserveScrollMode: Boolean = false) {
        cancelDwell()
        if (!preserveSelection) { selectedPoint = null; selectedKey = null }
        if (preserveScrollMode) scroll.cancelPending() else scroll.reset()
        previousFrame = null; cooldownUntil = 0
    }

    private fun sameTarget(point: Pair<Double, Double>, key: String?, reference: Pair<Double, Double>, referenceKey: String?) =
        if (key != null || referenceKey != null) key != null && key == referenceKey
        else hypot(point.first - reference.first, point.second - reference.second) <= FIXATION_RADIUS

    fun update(
        now: Long,
        eye: EyeState,
        point: Pair<Double, Double>?,
        clickPoint: Pair<Double, Double>? = point,
        targetKey: String? = null,
        receivedAt: Long = now,
    ): List<EyeAction> {
        if (eye == EyeState.LOST || previousFrame?.let { now - it > 500 || now <= it } == true) {
            val cancelled = pending
            reset(preserveSelection = true); previousFrame = now
            return if (cancelled) listOf(EyeAction.Cancel) else emptyList()
        }
        previousFrame = now
        val scrolling = scroll.update(now, receivedAt, eye, point)
        if (scrolling.modeChanged != null) {
            cancelDwell()
            return listOf(EyeAction.ScrollMode(scrolling.modeChanged))
        }
        if (scroll.enabled) {
            cancelDwell()
            return scrolling.direction?.let { listOf(EyeAction.Scroll(it)) } ?: emptyList()
        }
        if (scrolling.doubleBlink) {
            cancelDwell(); cooldownUntil = now + 700
            return listOf(EyeAction.Dictate)
        }
        if (eye != EyeState.OPEN) {
            pauseDwell(now, receivedAt)
            return emptyList()
        }
        if (now < cooldownUntil) return emptyList()
        if (point == null || !point.first.isFinite() || !point.second.isFinite()) {
            pauseDwell(now, receivedAt)
            return emptyList()
        }
        if (point.first !in 0.0..1.0 || point.second !in 0.0..1.0) {
            cancelDwell(); selectedPoint = null; selectedKey = null
            return emptyList()
        }
        val target = clickPoint?.takeIf { it.first in 0.0..1.0 && it.second in 0.0..1.0 }
        if (target == null) { cancelDwell(); return emptyList() }
        // Only a brief departure into empty space near the previous point is
        // tolerated. A real neighbouring target always starts its own full dwell.
        if (anchorKey != null && targetKey == null && lastTargetPoint?.let {
                hypot(target.first-it.first, target.second-it.second) <= .02
            } == true) {
            pauseDwell(now, receivedAt)
            return emptyList()
        }
        if (interruptedAt != null) {
            if (receivedAt - interruptedAt!! > 200) cancelDwell()
            else dwell.pause(now, receivedAt)
            interruptedAt = null
        }
        selectedPoint?.let {
            if (sameTarget(target, targetKey, it, selectedKey)) return emptyList()
            selectedPoint = null; selectedKey = null
        }
        if (anchor?.let { sameTarget(target, targetKey, it, anchorKey) } != true) {
            cancelDwell(); anchor = target; anchorKey = targetKey
        }
        lastTargetPoint = target
        if (dwell.update(true, now, receivedAt)) {
            selectedPoint = target; selectedKey = targetKey
            cancelDwell()
            return listOf(EyeAction.Click(target))
        }
        return emptyList()
    }

    companion object {
        // Stable fixation is the fallback when no accessible button/field is available.
        const val FIXATION_RADIUS = 0.04
    }
}
