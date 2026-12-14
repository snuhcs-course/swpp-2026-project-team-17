package dev.gazedot

import kotlin.math.*

/** Gentle display interpolation, normalized to a 66 ms frame interval.
 * Large uncorroborated samples can move the display but never authorize an action.
 * In particular, displacement from a lagging cursor must not freeze its range.
 */
class GazeStabilizer {
    data class Result(val point: Pair<Double, Double>, val confirmed: Boolean)
    private var point: Pair<Double, Double>? = null
    private var at: Long? = null
    private var previousRaw: Pair<Double, Double>? = null
    fun reset() { point=null; at=null; previousRaw=null }
    fun update(raw: Pair<Double, Double>, time: Long): Result {
        val old=point
        if(old==null) { point=raw; at=time; previousRaw=raw; return Result(raw,true) }
        val confirmed=previousRaw?.let { hypot(raw.first-it.first,raw.second-it.second)<=.15 } ?: false
        // Missing observations are not evidence of continuous motion. On resume,
        // apply one normal frame, rather than spending the whole blink catching up.
        val elapsed=(time-(at?:time)).coerceAtLeast(0)
        val dt=(if(elapsed > 150) 66L else elapsed).toDouble()
        val alpha=1-(1-.28).pow(dt/66.0)
        val next=old.first+alpha*(raw.first-old.first) to old.second+alpha*(raw.second-old.second)
        point=next; at=time; previousRaw=raw
        return Result(next,confirmed)
    }
}
