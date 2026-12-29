package org.opencairn.cairn.core.data.recording

import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.RecordedActivity
import org.opencairn.cairn.core.domain.model.RecordedLap
import org.opencairn.cairn.core.domain.model.RecordedLeg
import org.opencairn.cairn.core.domain.model.RecordedPoint
import org.opencairn.cairn.core.domain.model.TimerChange
import kotlin.math.roundToLong

/**
 * Writes a recording as a FIT activity file: one session per leg, the laps of each leg, the
 * timer's starts and stops, and one record per kept point. cairn-core reads the legs from the
 * sessions, the moving time from the timer events and the time zone from [utcOffsetSeconds].
 *
 * The same input always gives the same bytes; core recognises a repeated upload by them.
 */
fun encodeFit(
    activity: RecordedActivity,
    utcOffsetSeconds: Int,
): ByteArray {
    val out = FitOutput()
    out.define(FILE_ID)
    out.data(
        FILE_ID,
        FILE_TYPE_ACTIVITY,
        MANUFACTURER_DEVELOPMENT,
        0,
        fitTime(activity.startMs),
        fitTime(activity.startMs),
    )
    // The sensors' fields are only in the file when a sensor was there: a recording without one
    // is byte for byte what it was before sensors were supported.
    val sensors = activity.points.any { it.fix.heartRate != null || it.fix.cadence != null || it.fix.powerW != null }
    listOf(EVENT, if (sensors) RECORD_SENSORS else RECORD, LAP, SESSION, ACTIVITY).forEach(out::define)

    // Everything in time order. At equal times: a stop, the lap and the session it ends, then
    // the start of what follows.
    val entries = ArrayList<Entry>()
    activity.timer.forEach { entries += Entry(it.timeMs, if (it.running) ORDER_START else ORDER_STOP) { timer(it) } }
    var lastSecond = -1L
    for (point in activity.points) {
        val second = fitTime(point.fix.timeMs)
        if (second == lastSecond) continue // FIT times are whole seconds; one record per second
        lastSecond = second
        entries += Entry(point.fix.timeMs, ORDER_RECORD) { record(point, sensors) }
    }
    var lapIndex = 0
    activity.legs.forEachIndexed { legIndex, leg ->
        val firstLap = lapIndex
        leg.laps.forEachIndexed { i, lap ->
            val index = lapIndex++
            entries += Entry(lap.endMs, ORDER_LAP) { lap(lap, leg, index, last = i == leg.laps.lastIndex) }
        }
        entries += Entry(leg.endMs, ORDER_SESSION) { session(leg, legIndex, firstLap) }
    }
    entries.sortedWith(compareBy<Entry> { it.timeMs }.thenBy { it.order }).forEach { it.write(out) }

    out.data(
        ACTIVITY,
        fitTime(activity.endMs),
        activity.timerMs,
        activity.legs.size.toLong(),
        if (activity.legs.size > 1) ACTIVITY_AUTO_MULTI_SPORT else ACTIVITY_MANUAL,
        EVENT_ACTIVITY,
        EVENT_TYPE_STOP,
        fitTime(activity.endMs) + utcOffsetSeconds,
    )
    return out.finish()
}

private class Entry(
    val timeMs: Long,
    val order: Int,
    val write: FitOutput.() -> Unit,
)

private fun FitOutput.timer(change: TimerChange) =
    data(EVENT, fitTime(change.timeMs), EVENT_TIMER, if (change.running) EVENT_TYPE_START else EVENT_TYPE_STOP_ALL)

private fun FitOutput.record(
    point: RecordedPoint,
    sensors: Boolean,
) {
    val fix = point.fix
    val position =
        arrayOf(
            fitTime(fix.timeMs),
            semicircles(fix.latitude),
            semicircles(fix.longitude),
            fix.altitudeM
                ?.let { ((it + ALTITUDE_OFFSET_M) * ALTITUDE_SCALE).roundToLong() }
                ?.takeIf { it in 0 until U16_INVALID },
            (point.distanceM * DISTANCE_SCALE).roundToLong(),
            fix.speedMps?.let { (it * SPEED_SCALE).roundToLong() }?.takeIf { it in 0 until U16_INVALID },
        )
    if (!sensors) {
        data(RECORD, *position)
        return
    }
    data(
        RECORD_SENSORS,
        *position,
        fix.heartRate?.toLong()?.takeIf { it in 0 until U8_INVALID },
        fix.cadence?.toLong()?.takeIf { it in 0 until U8_INVALID },
        fix.powerW?.toLong()?.takeIf { it in 0 until U16_INVALID },
    )
}

private fun FitOutput.lap(
    lap: RecordedLap,
    leg: RecordedLeg,
    index: Int,
    last: Boolean,
) = data(
    LAP,
    index.toLong(),
    fitTime(lap.endMs),
    EVENT_LAP,
    EVENT_TYPE_STOP,
    fitTime(lap.startMs),
    lap.endMs - lap.startMs,
    lap.timerMs,
    (lap.distanceM * DISTANCE_SCALE).roundToLong(),
    if (last) LAP_TRIGGER_SESSION_END else LAP_TRIGGER_MANUAL,
    leg.sport.fitSport().first,
)

private fun FitOutput.session(
    leg: RecordedLeg,
    index: Int,
    firstLap: Int,
) {
    val (sport, subSport) = leg.sport.fitSport()
    data(
        SESSION,
        index.toLong(),
        fitTime(leg.endMs),
        EVENT_SESSION,
        EVENT_TYPE_STOP,
        fitTime(leg.startMs),
        sport,
        subSport,
        leg.endMs - leg.startMs,
        leg.timerMs,
        (leg.distanceM * DISTANCE_SCALE).roundToLong(),
        firstLap.toLong(),
        leg.laps.size.toLong(),
        SESSION_TRIGGER_ACTIVITY_END,
    )
}

/** FIT sport and sub-sport, as cairn-core's upload parser maps them back to its types. */
internal fun ActivityType.fitSport(): Pair<Long, Long> =
    when (this) {
        ActivityType.UNSPECIFIED -> 0L to 0L

        ActivityType.RUN -> 1L to 0L

        ActivityType.RIDE -> 2L to 0L

        ActivityType.TRANSITION -> 3L to 0L

        ActivityType.ELLIPTICAL -> 4L to 15L

        ActivityType.SWIM -> 5L to 18L

        // a phone records position: open water
        ActivityType.TENNIS -> 8L to 0L

        ActivityType.WORKOUT -> 10L to 0L

        ActivityType.WALK -> 11L to 0L

        ActivityType.SKI -> 13L to 0L

        ActivityType.SNOWBOARD -> 14L to 0L

        ActivityType.ROW -> 15L to 0L

        ActivityType.HIKE -> 17L to 0L

        ActivityType.GOLF -> 25L to 0L

        ActivityType.SKATE -> 30L to 0L

        ActivityType.CLIMB -> 31L to 0L

        ActivityType.SUP -> 37L to 0L

        ActivityType.SURF -> 38L to 0L

        ActivityType.KAYAK -> 41L to 0L

        ActivityType.WHEELCHAIR -> 2L to 12L // hand cycling
    }

/** Seconds since the FIT epoch (1989-12-31T00:00:00Z). */
private fun fitTime(epochMs: Long): Long = epochMs.floorDiv(1000L) - FIT_EPOCH_OFFSET_S

private fun semicircles(degrees: Double): Long = (degrees * SEMICIRCLES_PER_DEGREE).roundToLong()

private const val FIT_EPOCH_OFFSET_S = 631_065_600L
private const val SEMICIRCLES_PER_DEGREE = 2147483648.0 / 180.0
private const val ALTITUDE_OFFSET_M = 500.0
private const val ALTITUDE_SCALE = 5.0
private const val DISTANCE_SCALE = 100.0
private const val SPEED_SCALE = 1000.0
private const val U16_INVALID = 0xFFFFL
private const val U8_INVALID = 0xFFL

private const val FILE_TYPE_ACTIVITY = 4L
private const val MANUFACTURER_DEVELOPMENT = 255L
private const val EVENT_TIMER = 0L
private const val EVENT_SESSION = 8L
private const val EVENT_LAP = 9L
private const val EVENT_ACTIVITY = 26L
private const val EVENT_TYPE_START = 0L
private const val EVENT_TYPE_STOP = 1L
private const val EVENT_TYPE_STOP_ALL = 4L
private const val LAP_TRIGGER_MANUAL = 0L
private const val LAP_TRIGGER_SESSION_END = 7L
private const val SESSION_TRIGGER_ACTIVITY_END = 0L
private const val ACTIVITY_MANUAL = 0L
private const val ACTIVITY_AUTO_MULTI_SPORT = 1L

private const val ORDER_STOP = 0
private const val ORDER_LAP = 1
private const val ORDER_SESSION = 2
private const val ORDER_START = 3
private const val ORDER_RECORD = 4

private const val TIMESTAMP = 253
private const val MESSAGE_INDEX = 254

// Message layouts: global message number, then (field number, type) in the order `data` takes them.
private val FILE_ID =
    FitMessage(0, 0, 0 to FitType.ENUM, 1 to FitType.U16, 2 to FitType.U16, 3 to FitType.U32Z, 4 to FitType.U32)
private val EVENT = FitMessage(1, 21, TIMESTAMP to FitType.U32, 0 to FitType.ENUM, 1 to FitType.ENUM)
private val RECORD =
    FitMessage(
        2,
        20,
        TIMESTAMP to FitType.U32,
        0 to FitType.S32,
        1 to FitType.S32,
        2 to FitType.U16,
        5 to FitType.U32,
        6 to FitType.U16,
    )

// The same local type as RECORD: a file has one or the other. Heart rate, cadence, power.
private val RECORD_SENSORS =
    FitMessage(
        2,
        20,
        TIMESTAMP to FitType.U32,
        0 to FitType.S32,
        1 to FitType.S32,
        2 to FitType.U16,
        5 to FitType.U32,
        6 to FitType.U16,
        3 to FitType.U8,
        4 to FitType.U8,
        7 to FitType.U16,
    )
private val LAP =
    FitMessage(
        3,
        19,
        MESSAGE_INDEX to FitType.U16,
        TIMESTAMP to FitType.U32,
        0 to FitType.ENUM,
        1 to FitType.ENUM,
        2 to FitType.U32,
        7 to FitType.U32,
        8 to FitType.U32,
        9 to FitType.U32,
        24 to FitType.ENUM,
        25 to FitType.ENUM,
    )
private val SESSION =
    FitMessage(
        4,
        18,
        MESSAGE_INDEX to FitType.U16,
        TIMESTAMP to FitType.U32,
        0 to FitType.ENUM,
        1 to FitType.ENUM,
        2 to FitType.U32,
        5 to FitType.ENUM,
        6 to FitType.ENUM,
        7 to FitType.U32,
        8 to FitType.U32,
        9 to FitType.U32,
        25 to FitType.U16,
        26 to FitType.U16,
        28 to FitType.ENUM,
    )
private val ACTIVITY =
    FitMessage(
        5,
        34,
        TIMESTAMP to FitType.U32,
        0 to FitType.U32,
        1 to FitType.U16,
        2 to FitType.ENUM,
        3 to FitType.ENUM,
        4 to FitType.ENUM,
        5 to FitType.U32,
    )
