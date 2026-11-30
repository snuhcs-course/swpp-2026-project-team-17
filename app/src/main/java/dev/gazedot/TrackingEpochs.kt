package dev.gazedot

/** An app/window transition cancels interaction without discarding camera output. */
internal class TrackingEpochs {
    data class Snapshot(val tracking: Long, val actions: Long)
    @Volatile private var tracking = 0L
    @Volatile private var actions = 0L
    fun capture() = Snapshot(tracking, actions)
    fun acceptsFrame(snapshot: Snapshot) = snapshot.tracking == tracking
    fun acceptsActions(snapshot: Snapshot) = acceptsFrame(snapshot) && snapshot.actions == actions
    // Called on the service main thread; the analyzer only captures snapshots.
    fun cancelActions() { actions++ }
    fun resetTracking() { tracking++; actions++ }
}
