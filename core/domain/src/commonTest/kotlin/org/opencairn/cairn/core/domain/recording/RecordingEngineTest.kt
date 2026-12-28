package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.RecordedPoint
import org.opencairn.cairn.core.domain.model.RecorderState
import org.opencairn.cairn.core.domain.model.RecordingEvent
import org.opencairn.cairn.core.domain.model.RecordingEventKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One degree of latitude is about 111 195 m, so this step is about 10 m. */
private const val STEP_10M = 10.0 / 111_195.0
private const val SECOND = 1000L

class RecordingEngineTest {
    private val engine = RecordingEngine()
    private val kept = ArrayList<RecordedPoint>()

    private fun event(
        kind: RecordingEventKind,
        second: Int,
        sport: ActivityType? = null,
    ) = engine.apply(RecordingEvent(kind, second * SECOND, sport))

    /** A fix [metres] north of the origin at [second]. */
    private fun fix(
        second: Int,
        metres: Double,
        accuracy: Double? = 5.0,
        altitude: Double? = null,
    ): RecordedPoint? =
        engine
            .accept(LocationFix(second * SECOND, metres / 10.0 * STEP_10M, 8.0, altitude, 3.0, accuracy))
            ?.also { kept += it }

    private fun live() = assertNotNull(engine.snapshot())

    @Test
    fun countsDistanceAndTimeWhileRecording() {
        event(RecordingEventKind.START, 0, ActivityType.RUN)
        for (s in 0..10) fix(s, s * 4.0)
        val live = live()
        assertEquals(RecorderState.RECORDING, live.state)
        assertEquals(ActivityType.RUN, live.sport)
        assertEquals(40.0, live.distanceM, 0.05)
        assertEquals(15_000, live.timer.at(15 * SECOND))
        assertEquals(3.0, live.speedMps)
        assertEquals(11, kept.size)
    }

    @Test
    fun anApproximateFixIsShownButNeverKept() {
        event(RecordingEventKind.START, 0, ActivityType.RUN)
        val near = LocationFix(1 * SECOND, 1.0, 8.0, accuracyM = 20.0, approximate = true)
        assertNull(engine.accept(near))
        assertEquals(near, live().lastFix)
        assertEquals(0.0, live().distanceM)
        // The satellites take over, and an approximate fix no longer replaces theirs.
        fix(2, 0.0)
        assertNull(engine.accept(near.copy(timeMs = 3 * SECOND)))
        assertEquals(false, live().lastFix?.approximate)
        assertEquals(2 * SECOND, live().lastFix?.timeMs)
        // Unless they have been silent for a while.
        assertNull(engine.accept(near.copy(timeMs = 40 * SECOND)))
        assertEquals(true, live().lastFix?.approximate)
        fix(41, 10.0)
        assertEquals(10.0, live().distanceM, 0.05)
    }

    @Test
    fun pauseStopsTimeAndDistance() {
        event(RecordingEventKind.START, 0, ActivityType.RIDE)
        fix(1, 0.0)
        fix(2, 10.0)
        event(RecordingEventKind.PAUSE, 3)
        // Moved 500 m while paused: neither kept nor counted, but the position is known.
        assertNull(fix(60, 500.0))
        assertEquals(RecorderState.PAUSED, live().state)
        assertNull(live().speedMps)
        assertEquals(60 * SECOND, live().lastFix?.timeMs)
        assertEquals(3_000, live().timer.at(100 * SECOND))
        event(RecordingEventKind.RESUME, 63)
        fix(64, 500.0)
        fix(65, 510.0)
        val live = live()
        assertEquals(20.0, live.distanceM, 0.05)
        assertEquals(3_000 + 7_000, live.timer.at(70 * SECOND))
        assertEquals(4, kept.size)
    }

    @Test
    fun ignoresEventsThatDoNotApply() {
        assertNull(event(RecordingEventKind.LAP, 0))
        assertNull(event(RecordingEventKind.PAUSE, 0))
        assertNotNull(event(RecordingEventKind.START, 0, ActivityType.RUN))
        assertNull(event(RecordingEventKind.START, 1, ActivityType.RUN))
        assertNull(event(RecordingEventKind.RESUME, 1))
        assertNotNull(event(RecordingEventKind.PAUSE, 2))
        assertNull(event(RecordingEventKind.PAUSE, 3))
        assertNull(event(RecordingEventKind.LAP, 3))
        assertNotNull(event(RecordingEventKind.FINISH, 4))
        assertNull(event(RecordingEventKind.RESUME, 5))
        assertFalse(engine.active)
        assertNull(engine.snapshot())
    }

    @Test
    fun aClockThatWentBackDoesNotReorderEvents() {
        event(RecordingEventKind.START, 10, ActivityType.RUN)
        val lap = assertNotNull(event(RecordingEventKind.LAP, 5))
        assertEquals(10 * SECOND, lap.timeMs)
    }

    @Test
    fun dropsNoiseBadFixesAndJumps() {
        event(RecordingEventKind.START, 0, ActivityType.WALK)
        assertNotNull(fix(1, 0.0))
        assertNull(fix(2, 1.0), "a metre of movement is noise")
        assertNull(fix(3, 40.0, accuracy = 80.0), "an inaccurate fix")
        assertNull(fix(4, 2_000.0), "a jump no one can make")
        assertNull(fix(1, 20.0), "a fix older than the last kept one")
        // Standing still: one point every ten seconds keeps the file continuous, without distance.
        assertNotNull(fix(11, 1.0))
        assertEquals(0.0, live().distanceM)
        // Slow movement adds up from the last counted position, not from the last kept point.
        assertNotNull(fix(12, 3.5))
        assertEquals(3.5, live().distanceM, 0.05)
    }

    @Test
    fun lapsAndLegsRestartTheirOwnCounters() {
        event(RecordingEventKind.START, 0, ActivityType.SWIM)
        fix(0, 0.0)
        fix(10, 30.0)
        event(RecordingEventKind.LAP, 10)
        fix(20, 60.0)
        assertEquals(2, live().lapIndex)
        assertEquals(30.0, live().lapDistanceM, 0.05)
        assertEquals(10_000, live().lapTimer.at(20 * SECOND))
        event(RecordingEventKind.LEG, 20, ActivityType.TRANSITION)
        event(RecordingEventKind.PAUSE, 25)
        // Choosing the next sport while paused starts its timer.
        event(RecordingEventKind.LEG, 40, ActivityType.RIDE)
        fix(41, 60.0)
        fix(50, 160.0)
        val live = live()
        assertEquals(RecorderState.RECORDING, live.state)
        assertEquals(ActivityType.RIDE, live.sport)
        assertEquals(3, live.legIndex)
        assertEquals(1, live.lapIndex)
        assertEquals(100.0, live.legDistanceM, 0.05)
        assertEquals(160.0, live.distanceM, 0.05)
        assertEquals(10_000, live.legTimer.at(50 * SECOND))
        assertEquals(20_000 + 5_000 + 10_000, live.timer.at(50 * SECOND))
    }

    @Test
    fun countsClimbsAboveTheNoise() {
        event(RecordingEventKind.START, 0, ActivityType.HIKE)
        val altitudes = listOf(100.0, 101.0, 102.0, 104.0, 103.0, 99.0, 104.0)
        altitudes.forEachIndexed { i, alt -> fix(i, i * 5.0, altitude = alt) }
        // 100 → 104 counts (4 m); 99 → 104 counts (5 m); the metre steps in between do not.
        assertEquals(9.0, live().ascentM, 1e-9)
    }

    @Test
    fun restoreGivesTheSameState() {
        event(RecordingEventKind.START, 0, ActivityType.RUN)
        for (s in 0..20) fix(s, s * 4.0, altitude = 100.0 + s)
        event(RecordingEventKind.LAP, 20)
        event(RecordingEventKind.PAUSE, 21)
        event(RecordingEventKind.RESUME, 30)
        for (s in 31..40) fix(s, 80.0 + (s - 30) * 4.0, altitude = 120.0)
        val restored = RecordingEngine().apply { restore(engine.events, kept) }
        assertEquals(live(), restored.snapshot())
        assertTrue(restored.active)
        // And both continue alike.
        val next = LocationFix(41 * SECOND, 124.0 / 10.0 * STEP_10M, 8.0, 120.0, 3.0, 5.0)
        assertEquals(engine.accept(next), restored.accept(next))
    }

    @Test
    fun summarizesLegsLapsAndTimer() {
        event(RecordingEventKind.START, 0, ActivityType.SWIM)
        for (s in 0..10) fix(s, s * 4.0)
        event(RecordingEventKind.LAP, 5)
        event(RecordingEventKind.LEG, 10, ActivityType.TRANSITION)
        event(RecordingEventKind.LEG, 15, ActivityType.RUN)
        fix(16, 40.0)
        fix(20, 60.0)
        event(RecordingEventKind.PAUSE, 20)
        event(RecordingEventKind.RESUME, 50)
        fix(51, 60.0)
        fix(60, 100.0)
        event(RecordingEventKind.FINISH, 60)
        val activity = assertNotNull(summarizeRecording(engine.events, kept))
        assertEquals(
            listOf(ActivityType.SWIM, ActivityType.TRANSITION, ActivityType.RUN),
            activity.legs.map { it.sport },
        )
        val (swim, change, run) = activity.legs
        assertEquals(listOf(20.0, 20.0), swim.laps.map { it.distanceM }.map { kotlin.math.round(it) })
        assertEquals(listOf(5_000L, 5_000L), swim.laps.map { it.timerMs })
        assertEquals(5_000, change.timerMs)
        assertEquals(0.0, change.distanceM)
        assertEquals(45 * SECOND, run.endMs - run.startMs)
        assertEquals(15_000, run.timerMs)
        assertEquals(60.0, run.distanceM, 0.1)
        assertEquals(100.0, activity.distanceM, 0.1)
        assertEquals(30_000, activity.timerMs)
        assertEquals(
            listOf(0L to true, 20L to false, 50L to true, 60L to false),
            activity.timer.map { it.timeMs / SECOND to it.running },
        )
    }

    @Test
    fun summarizesAnUnfinishedRecordingUpToNow() {
        event(RecordingEventKind.START, 0, ActivityType.RIDE)
        fix(1, 0.0)
        fix(9, 80.0)
        val activity = assertNotNull(summarizeRecording(engine.events, kept, endMs = 10 * SECOND))
        assertEquals(10_000, activity.legs.single().timerMs)
        assertEquals(80.0, activity.distanceM, 0.1)
        assertNull(summarizeRecording(emptyList(), kept))
    }

    @Test
    fun trackBufferStaysSmallAndKeepsTheNewestPoint() {
        val buffer = TrackBuffer(capacity = 8)
        assertTrue(buffer.points().isEmpty())
        for (i in 0 until 1000) buffer.add(GeoPoint(i.toDouble(), 0.0))
        val points = buffer.points()
        assertTrue(points.size <= 9, "kept ${points.size} points")
        assertEquals(0.0, points.first().latitude)
        assertEquals(999.0, points.last().latitude)
        assertEquals(points.sortedBy { it.latitude }, points)
        buffer.clear()
        assertTrue(buffer.points().isEmpty())
    }
}
