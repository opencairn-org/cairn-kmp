package org.opencairn.cairn.core.data.recording

import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.RecordedActivity
import org.opencairn.cairn.core.domain.model.RecordedPoint
import org.opencairn.cairn.core.domain.model.RecordingEvent
import org.opencairn.cairn.core.domain.model.RecordingEventKind
import org.opencairn.cairn.core.domain.recording.RecordingEngine
import org.opencairn.cairn.core.domain.recording.summarizeRecording
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** 2026-06-01T08:00:00Z. */
internal const val FIXTURE_START_MS = 1_780_300_800_000L

/**
 * A short triathlon as the recorder would produce it: a swim with two laps, a transition, a
 * ride with a pause, a transition and a run. The same file is a test fixture of cairn-core's
 * upload parser (internal/fileimport/testdata), which pins that core reads what the app writes.
 */
internal fun fixtureTriathlon(): RecordedActivity {
    val engine = RecordingEngine()
    val points = ArrayList<RecordedPoint>()
    var metres = 0.0

    fun event(
        kind: RecordingEventKind,
        second: Int,
        sport: ActivityType? = null,
    ) = engine.apply(RecordingEvent(kind, FIXTURE_START_MS + second * 1000L, sport))

    fun move(
        seconds: IntRange,
        speed: Double,
    ) {
        for (s in seconds) {
            metres += speed
            val fix =
                LocationFix(
                    timeMs = FIXTURE_START_MS + s * 1000L + 250,
                    latitude = 47.0 + metres / 111_195.0,
                    longitude = 8.0,
                    altitudeM = 400.0 + s / 10.0,
                    speedMps = speed,
                    accuracyM = 4.0,
                )
            engine.accept(fix)?.let { points += it }
        }
    }
    event(RecordingEventKind.START, 0, ActivityType.SWIM)
    move(0..59, 1.0)
    event(RecordingEventKind.LAP, 60)
    move(60..119, 1.0)
    event(RecordingEventKind.LEG, 120, ActivityType.TRANSITION)
    event(RecordingEventKind.LEG, 150, ActivityType.RIDE)
    move(150..269, 8.0)
    event(RecordingEventKind.PAUSE, 270)
    event(RecordingEventKind.RESUME, 300)
    move(300..389, 8.0)
    event(RecordingEventKind.LEG, 390, ActivityType.TRANSITION)
    event(RecordingEventKind.LEG, 410, ActivityType.RUN)
    move(410..529, 3.0)
    event(RecordingEventKind.FINISH, 530)
    return assertNotNull(summarizeRecording(engine.events, points))
}

class FitWriterTest {
    private val bytes = encodeFit(fixtureTriathlon(), utcOffsetSeconds = 7200)

    @Test
    fun writesAValidContainer() {
        assertEquals(14, bytes[0].toInt())
        assertEquals(".FIT", bytes.copyOfRange(8, 12).decodeToString())
        val dataSize = (0..3).sumOf { (bytes[4 + it].toInt() and 0xFF) shl (8 * it) }
        assertEquals(bytes.size - 14 - 2, dataSize)
        // A CRC over data that ends in its own CRC is zero.
        assertEquals(0, crc16(bytes, 0, 14))
        assertEquals(0, crc16(bytes, 0, bytes.size))
        // The first message defines and writes file_id (global message 0), type "activity".
        assertEquals(0x40, bytes[14].toInt())
        assertEquals(0, bytes[17].toInt() + bytes[18].toInt())
    }

    @Test
    fun theSameRecordingGivesTheSameBytes() {
        assertContentEquals(bytes, encodeFit(fixtureTriathlon(), utcOffsetSeconds = 7200))
    }

    @Test
    fun matchesTheFixtureCairnCoreIsTestedWith() {
        val update = System.getenv("CAIRN_UPDATE_GOLDEN")
        if (!update.isNullOrBlank()) {
            File("src/desktopTest/resources/recording/triathlon.fit").writeBytes(bytes)
        }
        val golden =
            assertNotNull(
                javaClass.getResourceAsStream("/recording/triathlon.fit"),
                "fixture missing",
            ).readBytes()
        assertContentEquals(golden, bytes, "the writer's output changed; see FitWriterTest for how to update")
    }

    /**
     * Recorded where there is no position (indoors): a workout of 100 s with a pause of 20 s and
     * one manual lap, and not a single point. Also a fixture of cairn-core's parser.
     */
    @Test
    fun aRecordingWithoutPositionsMatchesItsFixture() {
        val engine = RecordingEngine()

        fun event(
            kind: RecordingEventKind,
            second: Int,
            sport: ActivityType? = null,
        ) = engine.apply(RecordingEvent(kind, FIXTURE_START_MS + second * 1000L, sport))
        event(RecordingEventKind.START, 0, ActivityType.WORKOUT)
        event(RecordingEventKind.PAUSE, 40)
        event(RecordingEventKind.RESUME, 60)
        event(RecordingEventKind.LAP, 80)
        event(RecordingEventKind.FINISH, 100)
        val indoor = encodeFit(assertNotNull(summarizeRecording(engine.events, emptyList())), utcOffsetSeconds = 3600)
        assertEquals(0, crc16(indoor, 0, indoor.size))
        if (!System.getenv("CAIRN_UPDATE_GOLDEN").isNullOrBlank()) {
            File("src/desktopTest/resources/recording/indoor.fit").writeBytes(indoor)
        }
        val golden = assertNotNull(javaClass.getResourceAsStream("/recording/indoor.fit"), "fixture missing")
        assertContentEquals(golden.readBytes(), indoor)
    }

    /** A record with sensors is three fields longer; the values sit at its end. */
    @Test
    fun whatTheSensorsSaidIsInTheRecords() {
        val engine = RecordingEngine()
        engine.apply(RecordingEvent(RecordingEventKind.START, FIXTURE_START_MS, ActivityType.RIDE))
        val points =
            (1..3).mapNotNull { i ->
                engine.accept(
                    LocationFix(
                        timeMs = FIXTURE_START_MS + i * 1000L,
                        latitude = 47.0 + i * 0.0002,
                        longitude = 8.0,
                        accuracyM = 3.0,
                        heartRate = 150,
                        cadence = 90,
                        powerW = 300,
                    ),
                )
            }
        engine.apply(RecordingEvent(RecordingEventKind.FINISH, FIXTURE_START_MS + 5000))
        assertEquals(3, points.size)
        val with = encodeFit(assertNotNull(summarizeRecording(engine.events, points)), utcOffsetSeconds = 0)
        val bare = points.map { it.copy(fix = it.fix.copy(heartRate = null, cadence = null, powerW = null)) }
        val without = encodeFit(assertNotNull(summarizeRecording(engine.events, bare)), utcOffsetSeconds = 0)
        assertEquals(0, crc16(with, 0, with.size))
        // Three more fields in the definition (3 bytes each) and 4 more bytes in each of 3 records.
        assertEquals(without.size + 3 * 3 + 3 * 4, with.size)
        // Heart rate 150, cadence 90, power 300 (little-endian) follow each other in every record.
        val values = byteArrayOf(150.toByte(), 90, 0x2C, 0x01)
        val found = with.indices.count { at -> values.indices.all { with.getOrNull(at + it) == values[it] } }
        assertEquals(3, found)
    }

    @Test
    fun everySportHasAFitSport() {
        // Core maps a sport it does not know to "workout"; two sports must not share a mapping.
        val mapped = ActivityType.entries.map { it.fitSport() }
        assertEquals(mapped.size, mapped.toSet().size)
    }
}
