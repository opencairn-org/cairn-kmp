package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.RecordedActivity
import org.opencairn.cairn.core.domain.model.RecordedLap
import org.opencairn.cairn.core.domain.model.RecordedLeg
import org.opencairn.cairn.core.domain.model.RecordedPoint
import org.opencairn.cairn.core.domain.model.RecordingEdit
import org.opencairn.cairn.core.domain.model.TimerChange

/**
 * What is left of [activity] after the user's changes: the start and the end cut off, whole
 * sports taken out, the sport renamed. Pure, so the screen can show the result before it is
 * saved. Null when nothing is left.
 *
 * [RecordingEdit.droppedLegs] counts the sports of [activity] as recorded, whatever is cut off.
 */
fun RecordingEdit.applyTo(activity: RecordedActivity): RecordedActivity? {
    val from = maxOf(trimStartMs ?: activity.startMs, activity.startMs)
    val to = minOf(trimEndMs ?: activity.endMs, activity.endMs)
    if (to <= from) return null
    var result = activity.only(from, to)
    // From the back, so that the times of the sports before stay those of the recording.
    for ((index, leg) in activity.legs.withIndex().reversed()) {
        if (index in droppedLegs) result = result.without(maxOf(leg.startMs, from), minOf(leg.endMs, to))
    }
    if (result.legs.isEmpty()) return null
    val renamed = sport?.takeIf { result.legs.size == 1 }?.let { listOf(result.legs.single().copy(sport = it)) }
    return result.copy(legs = renamed ?: result.legs)
}

/** Only [from, to] of the activity. */
private fun RecordedActivity.only(
    from: Long,
    to: Long,
): RecordedActivity {
    val distance = DistanceAt(points)
    val gone = distance.at(from)
    val kept =
        points
            .filter { it.fix.timeMs in from..to }
            .map { RecordedPoint(it.fix, (it.distanceM - gone).coerceAtLeast(0.0)) }
    val clipped =
        legs.mapNotNull { leg ->
            val start = maxOf(leg.startMs, from)
            val end = minOf(leg.endMs, to)
            if (end <= start) null else leg.clip(start, end, timer, distance)
        }
    return RecordedActivity(clipped, kept, timer.only(from, to))
}

/**
 * The activity without the sport from [from] to [to]. A moment on the border between two sports
 * belongs to the later one, so the end is taken out only when nothing follows.
 */
private fun RecordedActivity.without(
    from: Long,
    to: Long,
): RecordedActivity {
    if (to <= from) return this
    val last = to >= endMs
    val gone = DistanceAt(points).between(from, to)
    val kept =
        points.mapNotNull { point ->
            when {
                point.fix.timeMs < from -> point
                point.fix.timeMs < to || last -> null
                else -> RecordedPoint(point.fix, (point.distanceM - gone).coerceAtLeast(0.0))
            }
        }
    val others = legs.filterNot { it.startMs >= from && it.endMs <= to }
    return RecordedActivity(others, kept, timer.without(from, to, last))
}

private fun RecordedLeg.clip(
    start: Long,
    end: Long,
    timer: List<TimerChange>,
    distance: DistanceAt,
): RecordedLeg {
    if (start == startMs && end == endMs) return this
    val clippedLaps =
        laps.mapNotNull { lap ->
            val from = maxOf(lap.startMs, start)
            val to = minOf(lap.endMs, end)
            if (to <= from) null else RecordedLap(from, to, timerBetween(timer, from, to), distance.between(from, to))
        }
    return RecordedLeg(sport, start, end, timerBetween(timer, start, end), distance.between(start, end), clippedLaps)
}

/** The timer's starts and stops inside [from, to], still alternating. */
private fun List<TimerChange>.only(
    from: Long,
    to: Long,
): List<TimerChange> {
    val out = ArrayList<TimerChange>()
    if (runningBefore(from)) out += TimerChange(from, true)
    out += filter { it.timeMs in from..to }
    if (out.lastOrNull()?.running == true) out += TimerChange(to, false)
    return out.alternating()
}

/** The timer's starts and stops with [from, to] taken out: stopped at its start, going on after it. */
private fun List<TimerChange>.without(
    from: Long,
    to: Long,
    last: Boolean,
): List<TimerChange> {
    val out = ArrayList<TimerChange>()
    out += filter { it.timeMs < from }
    if (out.lastOrNull()?.running == true) out += TimerChange(from, false)
    if (!last) {
        if (runningBefore(to)) out += TimerChange(to, true)
        out += filter { it.timeMs >= to }
    }
    return out.alternating()
}

private fun List<TimerChange>.runningBefore(timeMs: Long) = lastOrNull { it.timeMs < timeMs }?.running == true

/** Two starts or two stops in a row say nothing new. */
private fun List<TimerChange>.alternating() =
    filterIndexed { index, change -> index == 0 || this[index - 1].running != change.running }
