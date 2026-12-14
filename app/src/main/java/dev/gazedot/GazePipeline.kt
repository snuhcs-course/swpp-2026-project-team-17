package dev.gazedot

enum class TrackingQuality { TRACKING, CLOSED, UNCERTAIN, LOST, OUT_OF_RANGE, STALE }

data class GazeSample(
    val timestampMs: Long,
    val quality: TrackingQuality,
    val features: EyeFeatures?,
    val rawPoint: Pair<Double, Double>?,
    val point: Pair<Double, Double>?,
    val dwellProgress: Float,
    val actions: List<EyeAction>,
    val scrollMode: Boolean = false,
) {
    /** Bias calibration must not learn display smoothing or pre-settle queued frames. */
    fun calibrationCheckPoint(nowMs: Long, targetAtMs: Long, settleMs: Long = 900): Pair<Double, Double>? =
        rawPoint?.takeIf {
            quality == TrackingQuality.TRACKING && nowMs-timestampMs in 0..250 &&
                timestampMs-targetAtMs >= settleMs && it.first.isFinite() && it.second.isFinite()
        }

    fun calibrationFeatures(nowMs: Long, after: Long, maxAgeMs: Long = 250): EyeFeatures? = features?.takeIf {
        timestampMs > after && nowMs - timestampMs in 0..maxAgeMs &&
            // GazePipeline emits features only for open, post-blink-settled eyes.
            // UNCERTAIN with features means the OLD screen mapping jumped, not that
            // raw eye detection failed. Recalibration must not inherit that decision.
            quality in listOf(TrackingQuality.TRACKING, TrackingQuality.OUT_OF_RANGE, TrackingQuality.UNCERTAIN)
    }
}

/** Calibrated prediction, robust fixation filtering and freshness-gated interaction. */
class GazePipeline(private val trackingMaxAgeMs: Long = 500, private val actionMaxAgeMs: Long = 500, useBars:Boolean=false) {
    private val interaction = InteractionEngine(useBars)
    val bars get()=interaction.bars
    private val stabilizer = GazeStabilizer()
    private var smoothed: Pair<Double, Double>? = null
    private var lastTimestamp: Long? = null
    private var model: GazeModel? = null
    private var lastPositionAt: Long? = null
    private var closureAt: Long? = null
    private var reopenedAt: Long? = null
    private var lastRawNavigationKey: String? = null
    val pending get() = interaction.pending

    internal fun setBottomScrollBand(band: BottomScrollBand) = interaction.setBottomScrollBand(band)

    fun cancelInteraction() = interaction.reset(preserveSelection = true)
    fun cancelPendingClick() = interaction.cancelClick()
    fun reset() {
        interaction.reset()
        smoothed = null
        lastPositionAt = null
        stabilizer.reset()
        lastTimestamp = null
        model = null
        closureAt = null; reopenedAt = null; lastRawNavigationKey = null
    }

    fun process(timestampMs: Long, nowMs: Long, observation: EyeObservation,
        predictor: GazeModel?, actionsEnabled: Boolean,
        targetKey: ((Pair<Double, Double>) -> String?)? = null): GazeSample {
        if (timestampMs > nowMs || nowMs - timestampMs > trackingMaxAgeMs ||
            lastTimestamp?.let { timestampMs <= it } == true) {
            val hadDwell = pending
            // Reject stale input for actions without destroying the last good filter.
            cancelInteraction()
            return GazeSample(timestampMs, TrackingQuality.STALE, null, null, null, 0f,
                if (hadDwell) listOf(EyeAction.Cancel) else emptyList())
        }
        if (model !== predictor || lastTimestamp?.let { timestampMs - it > 1200 } == true) reset()
        model = predictor
        lastTimestamp = timestampMs
        if (observation.state == EyeState.LOST) {
            closureAt = null; reopenedAt = null
        } else if (observation.state in listOf(EyeState.CLOSED, EyeState.LEFT_WINK, EyeState.RIGHT_WINK)) {
            if (closureAt == null) closureAt = timestampMs
            reopenedAt = null
        } else if (observation.state == EyeState.OPEN && closureAt != null && reopenedAt == null) reopenedAt = timestampMs
        val settling = observation.state == EyeState.OPEN && reopenedAt?.let { timestampMs-it < 150 } == true
        val held = closureAt != null && timestampMs-closureAt!! <= 1200
        if (observation.state == EyeState.OPEN && !settling) { closureAt=null; reopenedAt=null }
        val features = observation.features.takeIf { observation.state == EyeState.OPEN && !settling }
        val position = features?.let { predictor?.predictForFiltering(it) }
        // Modest offscreen overscan avoids inward clipping bias. Bound extreme
        // extrapolations so one bad frame cannot leave a long filter tail.
        // A short detector dropout must not turn the next frame into an unsmoothed snap.
        // Retain filter history for 1.2 s, but display an old position for only 350 ms.
        if (lastPositionAt?.let { timestampMs - it > 1200 } == true) {
            stabilizer.reset(); smoothed = null; lastPositionAt = null
        }
        val filtered = position?.let { stabilizer.update(
            it.first.coerceIn(-.25,1.25) to it.second.coerceIn(-.25,1.25), timestampMs) }
        if (filtered != null) { smoothed = filtered.point; lastPositionAt = timestampMs }
        val displayHeld = lastPositionAt?.let { timestampMs-it in 0..350 } == true
        val displayPoint = smoothed.takeIf { filtered != null || held || displayHeld }
        val screenPoint=displayPoint?.let { it.first.coerceIn(0.0,1.0) to it.second.coerceIn(0.0,1.0) }
        // A three-button cell is deliberately wider than the point-spike threshold.
        // Require consecutive raw samples AND the displayed point in the same cell;
        // crossing a cell or losing eye evidence still cannot authorize selection.
        val displayKey = if (actionsEnabled && filtered != null) screenPoint?.let { targetKey?.invoke(it) } else null
        val rawNavigationKey = if (displayKey in listOf("system-navigation:0", "system-navigation:1", "system-navigation:2")) position?.let {
            targetKey?.invoke(it.first.coerceIn(0.0,1.0) to it.second.coerceIn(0.0,1.0))
        }?.takeIf { it == displayKey } else null
        // Restore the resolver's displayed-target state after the raw-position check.
        if (rawNavigationKey != null || displayKey?.startsWith("system-navigation:") == true)
            screenPoint?.let { targetKey?.invoke(it) }
        val stableNavigation = rawNavigationKey != null && rawNavigationKey == lastRawNavigationKey && rawNavigationKey == displayKey
        lastRawNavigationKey = rawNavigationKey
        val quality = when {
            settling || (filtered?.confirmed == false && !stableNavigation) -> TrackingQuality.UNCERTAIN
            features != null -> if (position == null) TrackingQuality.OUT_OF_RANGE else TrackingQuality.TRACKING
            observation.state == EyeState.LOST -> TrackingQuality.LOST
            observation.state == EyeState.CLOSED -> TrackingQuality.CLOSED
            else -> TrackingQuality.UNCERTAIN
        }
        val actions = if (actionsEnabled && predictor != null && nowMs-timestampMs in 0..actionMaxAgeMs) {
            // Coordinate conversion failure is not face loss: pause movement without clearing the mode.
            val eye = observation.state
            interaction.update(timestampMs, eye, if (quality == TrackingQuality.TRACKING) screenPoint else null, targetKey = if (quality == TrackingQuality.TRACKING) displayKey else null, receivedAt = nowMs)
        } else {
            val hadDwell = pending
            cancelInteraction()
            if (hadDwell) listOf(EyeAction.Cancel) else emptyList()
        }
        return GazeSample(timestampMs, quality, features, position, screenPoint, interaction.progress, actions, interaction.scrollMode)
    }
}
