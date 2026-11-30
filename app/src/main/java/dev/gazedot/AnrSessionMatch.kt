package dev.gazedot

internal data class ProcessSession(val id: String, val pid: Int, val started: Long)
internal object AnrSessionMatch {
    fun find(records: List<ProcessSession>, pid: Int, exited: Long): String? {
        // A reused PID must never attribute a later untracked process to an old session.
        val latest = records.filter { it.started <= exited }.maxByOrNull { it.started }
        return latest?.takeIf { it.pid == pid }?.id
    }
}
