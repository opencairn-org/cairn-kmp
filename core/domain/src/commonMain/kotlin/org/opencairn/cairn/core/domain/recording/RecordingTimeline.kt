package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.RecordedActivity
import org.opencairn.cairn.core.domain.model.RecordedLap
import org.opencairn.cairn.core.domain.model.RecordedLeg
import org.opencairn.cairn.core.domain.model.RecordedPoint
import org.opencairn.cairn.core.domain.model.RecordingEvent
import org.opencairn.cairn.core.domain.model.RecordingEventKind
import org.opencairn.cairn.core.domain.model.TimerChange

/**
 * Reduces a recording's event log and kept points to legs, laps and timer changes. Pure: the
 * same log always gives the same activity, so a file can be rebuilt after the app was killed.
 *
 * [endMs] closes a recording that has no FINISH event yet (an export while recording).
 * Returns null when the log does not start with START.
 */
fun summarizeRecording(
    events: List<RecordingEvent>,
    points: List<RecordedPoint>,
    endMs: Long? = null,
): RecordedActivity? {
    val start = events.firstOrNull()?.takeIf { it.kind == RecordingEventKind.START } ?: return null
    val finish = events.firstOrNull { it.kind == RecordingEventKind.FINISH }
    val end = maxOf(finish?.timeMs ?: endMs ?: events.last().timeMs, start.timeMs)
    val used = events.takeWhile { it.kind != RecordingEventKind.FINISH }
    val timer = timerChanges(used, end)
    val distance = DistanceAt(points)
    val legs = ArrayList<RecordedLeg>()
    var sport = start.sport ?: ActivityType.WORKOUT
    var legStart = start.timeMs
    var lapStarts = mutableListOf(start.timeMs)

    fun closeLeg(at: Long) {
        val bounds = lapStarts + at
        val laps =
            bounds.zipWithNext { from, to ->
                RecordedLap(from, to, timerBetween(timer, from, to), distance.between(from, to))
            }
        legs +=
            RecordedLeg(sport, legStart, at, timerBetween(timer, legStart, at), distance.between(legStart, at), laps)
    }
    for (event in used.drop(1)) {
        when (event.kind) {
            RecordingEventKind.LAP -> {
                lapStarts += event.timeMs
            }

            RecordingEventKind.LEG -> {
                closeLeg(event.timeMs)
                sport = event.sport ?: ActivityType.WORKOUT
                legStart = event.timeMs
                lapStarts = mutableListOf(event.timeMs)
            }

            else -> {}
        }
    }
    closeLeg(end)
    return RecordedActivity(legs, points, timer)
}

/** The timer's starts and stops, closed at [end] when it is still running there. */
internal fun timerChanges(
    events: List<RecordingEvent>,
    end: Long,
): List<TimerChange> {
    val open = openTimerChanges(events)
    return if (open.lastOrNull()?.running == true) open + TimerChange(end, false) else open
}

/** The timer's starts and stops as the events give them; a new leg resumes a paused timer. */
internal fun openTimerChanges(events: List<RecordingEvent>): List<TimerChange> {
    val out = ArrayList<TimerChange>()
    for (event in events) {
        val on =
            when (event.kind) {
                RecordingEventKind.START, RecordingEventKind.RESUME, RecordingEventKind.LEG -> true
                RecordingEventKind.PAUSE, RecordingEventKind.FINISH -> false
                RecordingEventKind.LAP -> continue
            }
        if (on != (out.lastOrNull()?.running ?: false)) out += TimerChange(event.timeMs, on)
    }
    return out
}

/** How long the timer ran inside [from, to]. An open last interval runs to [to]. */
internal fun timerBetween(
    timer: List<TimerChange>,
    from: Long,
    to: Long,
): Long {
    var total = 0L
    var since: Long? = null
    for (change in timer) {
        if (change.running) {
            since = change.timeMs
        } else {
            since?.let { total += overlap(it, change.timeMs, from, to) }
            since = null
        }
    }
    since?.let { total += overlap(it, to, from, to) }
    return total
}

private fun overlap(
    a: Long,
    b: Long,
    from: Long,
    to: Long,
): Long = (minOf(b, to) - maxOf(a, from)).coerceAtLeast(0)

/** Distance covered up to a moment, from the cumulative distance on the kept points. */
internal class DistanceAt(
    private val points: List<RecordedPoint>,
) {
    /** The distance on the last point at or before [timeMs]; 0 before the first point. */
    fun at(timeMs: Long): Double {
        var lo = 0
        var hi = points.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (points[mid].fix.timeMs <= timeMs) lo = mid + 1 else hi = mid
        }
        return if (lo == 0) 0.0 else points[lo - 1].distanceM
    }

    fun between(
        from: Long,
        to: Long,
    ): Double = (at(to) - at(from)).coerceAtLeast(0.0)
}
