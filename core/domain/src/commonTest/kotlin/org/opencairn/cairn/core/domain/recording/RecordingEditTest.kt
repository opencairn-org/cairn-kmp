package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.RecordedActivity
import org.opencairn.cairn.core.domain.model.RecordedPoint
import org.opencairn.cairn.core.domain.model.RecordingEdit
import org.opencairn.cairn.core.domain.model.RecordingEvent
import org.opencairn.cairn.core.domain.model.RecordingEventKind
import org.opencairn.cairn.core.domain.model.TimerChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val S = 1000L

class RecordingEditTest {
    /**
     * Swim to 100 s, a change-over to 160 s, then a ride to 500 s with a stop from 300 s to 360 s.
     * A point every 10 s while the timer runs, 2 m/s throughout.
     */
    private fun triathlon(): RecordedActivity {
        val events =
            listOf(
                RecordingEvent(RecordingEventKind.START, 0, ActivityType.SWIM),
                RecordingEvent(RecordingEventKind.LEG, 100 * S, ActivityType.TRANSITION),
                RecordingEvent(RecordingEventKind.LEG, 160 * S, ActivityType.RIDE),
                RecordingEvent(RecordingEventKind.PAUSE, 300 * S),
                RecordingEvent(RecordingEventKind.RESUME, 360 * S),
                RecordingEvent(RecordingEventKind.FINISH, 500 * S),
            )
        var metres = 0.0
        val points =
            (0..500 step 10).filter { it <= 300 || it >= 360 }.map { second ->
                RecordedPoint(LocationFix(second * S, 48.0, 11.0), metres).also { metres += 20.0 }
            }
        return assertNotNull(summarizeRecording(events, points))
    }

    @Test
    fun withoutChangesTheRecordingStaysAsItIs() {
        val recorded = triathlon()
        assertEquals(recorded, RecordingEdit(title = "Race").applyTo(recorded))
    }

    @Test
    fun cutsOffTheStartAndTheEnd() {
        val edited = assertNotNull(RecordingEdit(trimStartMs = 50 * S, trimEndMs = 450 * S).applyTo(triathlon()))
        assertEquals(listOf(50 * S, 100 * S, 160 * S), edited.legs.map { it.startMs })
        assertEquals(450 * S, edited.endMs)
        assertEquals(listOf(50 * S, 60 * S, 230 * S), edited.legs.map { it.timerMs })
        assertEquals(100.0, edited.legs.first().distanceM)
        assertEquals(
            listOf(
                TimerChange(50 * S, true),
                TimerChange(300 * S, false),
                TimerChange(360 * S, true),
                TimerChange(450 * S, false),
            ),
            edited.timer,
        )
        // The points start where the recording now starts, and count the distance from there.
        assertEquals(
            50 * S,
            edited.points
                .first()
                .fix.timeMs,
        )
        assertEquals(0.0, edited.points.first().distanceM)
        assertEquals(
            450 * S,
            edited.points
                .last()
                .fix.timeMs,
        )
    }

    @Test
    fun takesAWholeSportOut() {
        val recorded = triathlon()
        val edited = assertNotNull(RecordingEdit(droppedLegs = setOf(1)).applyTo(recorded))
        assertEquals(listOf(ActivityType.SWIM, ActivityType.RIDE), edited.legs.map { it.sport })
        assertEquals(recorded.legs[0], edited.legs[0])
        assertEquals(recorded.legs[2], edited.legs[1])
        assertEquals(
            listOf(
                TimerChange(0, true),
                TimerChange(100 * S, false),
                TimerChange(160 * S, true),
                TimerChange(300 * S, false),
                TimerChange(360 * S, true),
                TimerChange(500 * S, false),
            ),
            edited.timer,
        )
        assertEquals(emptyList(), edited.points.filter { it.fix.timeMs in 100 * S until 160 * S })
        // The distance on the points goes on without the stretch taken out.
        val after = edited.points.first { it.fix.timeMs >= 160 * S }
        assertEquals(recorded.legs[0].distanceM, after.distanceM)
    }

    @Test
    fun renamesTheSportOfASingleSportRecording() {
        val recorded = triathlon()
        val onlyRide = RecordingEdit(droppedLegs = setOf(0, 1), sport = ActivityType.WALK)
        assertEquals(listOf(ActivityType.WALK), onlyRide.applyTo(recorded)?.legs?.map { it.sport })
        // With several sports left there is no one sport to rename.
        val all = RecordingEdit(sport = ActivityType.RUN).applyTo(recorded)
        assertEquals(recorded.legs.map { it.sport }, all?.legs?.map { it.sport })
    }

    @Test
    fun nothingLeftIsNoRecording() {
        val recorded = triathlon()
        assertNull(RecordingEdit(trimStartMs = 400 * S, trimEndMs = 400 * S).applyTo(recorded))
        assertNull(RecordingEdit(droppedLegs = setOf(0, 1, 2)).applyTo(recorded))
    }
}
