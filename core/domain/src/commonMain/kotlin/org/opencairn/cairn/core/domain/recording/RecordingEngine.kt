package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.LiveLap
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.RecordedPoint
import org.opencairn.cairn.core.domain.model.RecorderState
import org.opencairn.cairn.core.domain.model.RecordingEvent
import org.opencairn.cairn.core.domain.model.RecordingEventKind
import org.opencairn.cairn.core.domain.model.TimerReading

/**
 * The state of one recording: applies what the user does and the fixes the device delivers, and
 * says which fixes are worth keeping. Holds no clock and does no I/O; the caller stores the
 * events and the points this returns, and [restore] rebuilds the state from them.
 *
 * Not thread-safe: the recorder calls it from one coroutine at a time.
 */
class RecordingEngine {
    private val log = ArrayList<RecordingEvent>()
    private var finished = false
    private var distanceM = 0.0
    private var legStartDistanceM = 0.0
    private var lapStartDistanceM = 0.0
    private val laps = ArrayList<LiveLap>()
    private var ascentM = 0.0
    private var altitudeRefM: Double? = null

    /** The last kept point, for ordering and for the "keep one every few seconds" rule. */
    private var lastKept: LocationFix? = null

    /** Where the distance was last counted from; null right after a start or resume. */
    private var anchor: LocationFix? = null
    private var newest: LocationFix? = null

    val events: List<RecordingEvent> get() = log

    /** True from START until FINISH. */
    val active: Boolean get() = log.isNotEmpty() && !finished

    private val running: Boolean get() = active && openTimerChanges(log).lastOrNull()?.running == true

    /**
     * Applies [event] and returns it with its time moved forward to the previous event's when the
     * clock went backwards, or null when it does not apply in the current state (a pause while
     * paused, a lap before the start).
     */
    fun apply(event: RecordingEvent): RecordingEvent? {
        if (!accepts(event.kind)) return null
        val at = maxOf(event.timeMs, log.lastOrNull()?.timeMs ?: event.timeMs)
        val applied = event.copy(timeMs = at)
        when (applied.kind) {
            RecordingEventKind.PAUSE, RecordingEventKind.RESUME -> {
                anchor = null
            }

            RecordingEventKind.LAP -> {
                val from = log.last { it.kind != RecordingEventKind.PAUSE && it.kind != RecordingEventKind.RESUME }
                laps += LiveLap(timerBetween(openTimerChanges(log), from.timeMs, at), distanceM - lapStartDistanceM)
                lapStartDistanceM = distanceM
            }

            RecordingEventKind.LEG -> {
                laps.clear()
                legStartDistanceM = distanceM
                lapStartDistanceM = distanceM
            }

            RecordingEventKind.FINISH -> {
                finished = true
            }

            RecordingEventKind.START -> {}
        }
        log += applied
        return applied
    }

    private fun accepts(kind: RecordingEventKind): Boolean =
        when (kind) {
            RecordingEventKind.START -> log.isEmpty()
            RecordingEventKind.PAUSE, RecordingEventKind.LAP -> running
            RecordingEventKind.RESUME -> active && !running
            RecordingEventKind.LEG, RecordingEventKind.FINISH -> active
        }

    /**
     * Takes a fix and returns the point to keep, or null when it adds nothing: the timer is
     * stopped, the fix is too inaccurate or out of order, or the device has hardly moved since
     * the last kept point.
     */
    fun accept(fix: LocationFix): RecordedPoint? {
        if (!active) return null
        newest = newerFix(newest, fix)
        // An approximate fix is only shown.
        if (fix.approximate) return null
        val last = lastKept
        val usable =
            running &&
                (fix.accuracyM ?: 0.0) <= MAX_ACCURACY_M &&
                fix.timeMs >= log.first().timeMs &&
                (last == null || fix.timeMs > last.timeMs)
        return if (usable) place(fix, last) else null
    }

    private fun place(
        fix: LocationFix,
        last: LocationFix?,
    ): RecordedPoint? {
        // The first point after a start or resume: the way here was not recorded.
        val from = anchor ?: return keep(fix, moved = 0.0, newAnchor = true)
        val moved = haversineMeters(from.latitude, from.longitude, fix.latitude, fix.longitude)
        val seconds = (fix.timeMs - from.timeMs) / MS_PER_SECOND
        return when {
            seconds > 0 && moved / seconds > MAX_SPEED_MPS -> null
            moved >= MIN_MOVE_M -> keep(fix, moved, newAnchor = true)
            last != null && fix.timeMs - last.timeMs >= STILL_INTERVAL_MS -> keep(fix, moved = 0.0, newAnchor = false)
            else -> null
        }
    }

    private fun keep(
        fix: LocationFix,
        moved: Double,
        newAnchor: Boolean,
    ): RecordedPoint {
        distanceM += moved
        if (newAnchor) anchor = fix
        lastKept = fix
        climb(fix.altitudeM)
        return RecordedPoint(fix, distanceM)
    }

    /** Counts a climb only once it exceeds the noise of GPS altitude. */
    private fun climb(altitudeM: Double?) {
        altitudeM ?: return
        val ref = altitudeRefM
        when {
            ref == null -> {
                altitudeRefM = altitudeM
            }

            altitudeM - ref >= CLIMB_STEP_M -> {
                ascentM += altitudeM - ref
                altitudeRefM = altitudeM
            }

            ref - altitudeM >= CLIMB_STEP_M -> {
                altitudeRefM = altitudeM
            }
        }
    }

    /** Rebuilds the state from a stored recording; [points] are the kept points in time order. */
    fun restore(
        events: List<RecordingEvent>,
        points: List<RecordedPoint>,
    ) {
        check(log.isEmpty()) { "restore needs a new engine" }
        var next = 0
        for (event in events) {
            while (next < points.size && points[next].fix.timeMs <= event.timeMs) replay(points[next++])
            apply(event)
        }
        while (next < points.size) replay(points[next++])
    }

    private fun replay(point: RecordedPoint) {
        distanceM = point.distanceM
        anchor = point.fix
        lastKept = point.fix
        newest = point.fix
        climb(point.fix.altitudeM)
    }

    /** Null before START and after FINISH. */
    fun snapshot(plan: List<ActivityType> = emptyList()): LiveRecording? {
        if (!active) return null
        val timer = openTimerChanges(log)
        val runningSince = timer.last().takeIf { it.running }?.timeMs
        val upTo = timer.last().timeMs
        val legStart = log.last { it.kind == RecordingEventKind.START || it.kind == RecordingEventKind.LEG }
        val lapStart = log.last { it.kind != RecordingEventKind.PAUSE && it.kind != RecordingEventKind.RESUME }

        // A lap or leg begun while the timer runs counts from its own start, not the timer's.
        fun reading(from: Long) = TimerReading(timerBetween(timer, from, upTo), runningSince?.let { maxOf(it, from) })
        return LiveRecording(
            state = if (runningSince != null) RecorderState.RECORDING else RecorderState.PAUSED,
            sport = legStart.sport ?: ActivityType.WORKOUT,
            legIndex = log.count { it.kind == RecordingEventKind.LEG } + 1,
            lapIndex = log.subList(log.lastIndexOf(legStart), log.size).count { it.kind == RecordingEventKind.LAP } + 1,
            startedAtMs = log.first().timeMs,
            timer = reading(log.first().timeMs),
            legTimer = reading(legStart.timeMs),
            lapTimer = reading(lapStart.timeMs),
            distanceM = distanceM,
            legDistanceM = distanceM - legStartDistanceM,
            lapDistanceM = distanceM - lapStartDistanceM,
            ascentM = ascentM,
            speedMps = newest?.speedMps?.takeIf { runningSince != null },
            lastFix = newest,
            plan = plan,
            laps = laps.toList(),
        )
    }

    private companion object {
        /** A fix less accurate than this says too little about where the device is. */
        const val MAX_ACCURACY_M = 50.0

        /** Below this the movement is GPS noise; it also sets the smallest step of the track. */
        const val MIN_MOVE_M = 3.0

        /** Standing still, one point is kept this often so the file has no long holes. */
        const val STILL_INTERVAL_MS = 10_000L

        /** A jump faster than this (250 km/h) is a wrong fix. */
        const val MAX_SPEED_MPS = 70.0
        const val CLIMB_STEP_M = 3.0
        const val MS_PER_SECOND = 1000.0
    }
}
