package org.opencairn.cairn.core.data.recording

import cairn.v1.GetInstanceInfoResponse
import cairn.v1.PresignActivityUploadResponse
import cairn.v1.UpdateActivityRequest
import cairn.v1.UpdateActivityResponse
import cairn.v1.UploadActivityRequest
import cairn.v1.UploadActivityResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.opencairn.cairn.core.data.FakeCore
import org.opencairn.cairn.core.data.Reply
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.CUE_KILOMETRE_M
import org.opencairn.cairn.core.domain.model.CUE_MILE_M
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.RecorderState
import org.opencairn.cairn.core.domain.model.RecordingCue
import org.opencairn.cairn.core.domain.model.RecordingEdit
import org.opencairn.cairn.core.domain.model.RecordingSettings
import org.opencairn.cairn.core.domain.model.SensorDevice
import org.opencairn.cairn.core.domain.model.UploadFailure
import org.opencairn.cairn.core.domain.repository.RecorderPlatform
import org.opencairn.cairn.core.domain.repository.RecorderReadiness
import org.opencairn.cairn.core.domain.repository.TrackingMode
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private class FakeDevice : RecorderPlatform {
    override val supported = true
    override val online = MutableSharedFlow<Unit>()
    override var onFixes: (suspend (List<LocationFix>) -> Unit)? = null
    val modes = ArrayList<Pair<TrackingMode, Boolean>>()
    var shared: Pair<String, ByteArray>? = null
    var chosenSensors = emptyList<SensorDevice>()

    override fun setSensors(chosen: List<SensorDevice>) {
        chosenSensors = chosen
    }

    override fun readiness() = RecorderReadiness.READY

    override suspend fun requestPermission() = true

    override fun openSettings() = Unit

    override fun setTracking(
        mode: TrackingMode,
        keepCpuAwake: Boolean,
    ) {
        if (modes.lastOrNull() != mode to keepCpuAwake) modes += mode to keepCpuAwake
    }

    val cues = ArrayList<Pair<RecordingCue, Boolean>>()

    override fun announce(
        cue: RecordingCue,
        voice: Boolean,
    ) {
        cues += cue to voice
    }

    override fun utcOffsetSeconds(atMs: Long) = 3600

    override suspend fun share(
        name: String,
        bytes: ByteArray,
    ) {
        shared = name to bytes
    }
}

class ActivityRecorderTest {
    private class TestClock(
        var ms: Long = FIXTURE_START_MS,
    ) : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(ms)
    }

    private val clock = TestClock()
    private val device = FakeDevice()
    private var stored: ByteArray? = null
    private var imported: UploadActivityRequest? = null

    private fun recorder(core: FakeCore) =
        ActivityRecorderImpl(
            core.db,
            core.scope,
            core.http,
            device,
            core.dispatchers,
            CoroutineScope(Dispatchers.Unconfined),
            clock,
        )

    /** A server with object storage: an upload URL, the PUT to it, the import. */
    private fun FakeCore.acceptsUploads(vararg ids: String = arrayOf("a1")) {
        on("ActivityService/PresignActivityUpload") {
            Reply.Ok(
                PresignActivityUploadResponse(
                    blob_id = "uploads/u1/x.fit",
                    upload_url = "https://store.test/put/x.fit",
                    required_headers = mapOf("Content-Type" to "application/vnd.ant.fit"),
                ),
            )
        }
        routes["/put/x.fit"] = { body ->
            stored = body
            Reply.Text("")
        }
        on("ActivityService/UploadActivity") { body ->
            imported = UploadActivityRequest.ADAPTER.decode(body)
            Reply.Ok(UploadActivityResponse(activity_id = ids.first(), activity_ids = ids.toList()))
        }
    }

    /** Ends the recording and waits for the upload attempt the finish starts. */
    private suspend fun ActivityRecorderImpl.finishAndWait() {
        finish().getOrThrow()
        saveReview(RecordingEdit()).getOrThrow()
        uploadPending()
    }

    /** Moves [seconds] seconds north at 5 m/s, one fix a second, delivered one by one. */
    private suspend fun move(
        seconds: Int,
        batch: Boolean = false,
    ) {
        val fixes =
            (1..seconds).map {
                clock.ms += 1000
                val metres = (clock.ms - FIXTURE_START_MS) / 1000 * 5.0
                LocationFix(clock.ms, 47.0 + metres / 111_195.0, 8.0, 400.0, 5.0, 4.0)
            }
        val deliver = assertNotNull(device.onFixes)
        if (batch) deliver(fixes) else fixes.forEach { deliver(listOf(it)) }
    }

    @Test
    fun recordsOfflineAndUploadsWhenTheServerIsBack() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            core.online = false
            recorder.setVisible(true)
            recorder.start(ActivityType.RUN).getOrThrow()
            move(20)
            recorder.lap()
            move(10)
            recorder.pause()
            clock.ms += 60_000
            recorder.resume()
            move(10)
            val live = assertNotNull(recorder.live.value)
            assertEquals(RecorderState.RECORDING, live.state)
            assertEquals(2, live.lapIndex)
            assertEquals(40_000, live.timer.at(clock.ms))
            assertTrue(live.distanceM > 185, "distance ${live.distanceM}")
            assertTrue(recorder.trackPoints.value.size > 10)

            recorder.finishAndWait()
            assertNull(recorder.live.value)
            val waiting = recorder.pending.first().single()
            assertEquals(listOf(ActivityType.RUN), waiting.sports)
            assertEquals(40_000, waiting.timerMs)
            assertEquals(UploadFailure.OFFLINE, waiting.failure)
            assertNull(stored)

            core.online = true
            core.acceptsUploads("a1")
            // The connection coming back starts the upload; wait for that attempt to end.
            device.online.emit(Unit)
            recorder.uploadPending()
            assertTrue(recorder.pending.first().isEmpty())
            assertEquals(listOf("a1"), recorder.uploaded.value)
            assertEquals("cairn-recording-${FIXTURE_START_MS / 1000}.fit", imported?.filename)
            assertEquals("uploads/u1/x.fit", imported?.blob_id)
            val sent = assertNotNull(stored)
            assertEquals(0, crc16(sent, 0, sent.size))
            // Nothing of the recording stays on the device.
            assertTrue(
                core.db.recordingQueries
                    .pointsOf(waiting.id)
                    .executeAsList()
                    .isEmpty(),
            )
            assertTrue(
                core.db.recordingQueries
                    .eventsOf(waiting.id)
                    .executeAsList()
                    .isEmpty(),
            )
            recorder.dismissUploaded()
            assertTrue(recorder.uploaded.value.isEmpty())
        }

    @Test
    fun aRetrySendsTheSameBytes() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.start(ActivityType.RIDE).getOrThrow()
            move(30, batch = true)
            core.on(
                "ActivityService/PresignActivityUpload",
            ) { Reply.Failure("internal", HttpStatusCode.InternalServerError) }
            recorder.finishAndWait()
            val waiting = recorder.pending.first().single()
            assertEquals(UploadFailure.REJECTED, waiting.failure)
            val first =
                core.db.recordingQueries
                    .fitOf(waiting.id)
                    .executeAsOne()
                    .fit
            recorder.exportFit(waiting.id).getOrThrow()
            assertContentEquals(first, device.shared?.second)
            core.acceptsUploads()
            recorder.uploadPending()
            assertContentEquals(first, stored)
        }

    @Test
    fun aServerWithoutObjectStorageGetsAFormUpload() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            core.on(
                "ActivityService/PresignActivityUpload",
            ) { Reply.Failure("unavailable", HttpStatusCode.ServiceUnavailable) }
            core.routes["/api/activities/upload"] =
                { Reply.Text("""{"activity_id":"a1","activity_ids":["a1","a2","a3"]}""") }
            recorder.start(ActivityType.SWIM, plan = listOf(ActivityType.TRANSITION, ActivityType.RIDE)).getOrThrow()
            move(10)
            recorder.finishAndWait()
            assertEquals(listOf("a1", "a2", "a3"), recorder.uploaded.value)
            assertTrue(recorder.pending.first().isEmpty())
        }

    @Test
    fun namesWhyTheServerRefused() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)

            suspend fun failureOf(
                code: String,
                status: HttpStatusCode,
            ): UploadFailure? {
                core.on("ActivityService/PresignActivityUpload") { Reply.Failure(code, status) }
                recorder.uploadPending()
                return recorder.pending
                    .first()
                    .single()
                    .failure
            }
            recorder.start(ActivityType.WALK).getOrThrow()
            move(5)
            core.online = false
            recorder.finishAndWait()
            core.online = true
            assertEquals(UploadFailure.NOT_ALLOWED, failureOf("permission_denied", HttpStatusCode.Forbidden))
            assertEquals(UploadFailure.QUOTA, failureOf("resource_exhausted", HttpStatusCode.TooManyRequests))
            assertEquals(UploadFailure.REJECTED, failureOf("invalid_argument", HttpStatusCode.BadRequest))
            recorder.discardPending(
                recorder.pending
                    .first()
                    .single()
                    .id,
            )
            assertTrue(recorder.pending.first().isEmpty())
        }

    @Test
    fun picksUpARecordingTheAppWasKilledIn() =
        runTest {
            val core = FakeCore().signIn()
            val first = recorder(core)
            first.setVisible(true)
            first.start(ActivityType.SWIM, plan = listOf(ActivityType.TRANSITION, ActivityType.RIDE)).getOrThrow()
            move(12, batch = true)
            first.nextLeg(ActivityType.TRANSITION)
            move(3)
            val before = assertNotNull(first.live.value)
            assertEquals(listOf(ActivityType.RIDE), before.plan)

            // A new process: a new recorder over the same database.
            val second = recorder(core)
            assertNull(second.live.value)
            second.restore()
            val after = assertNotNull(second.live.value)
            assertEquals(ActivityType.TRANSITION, after.sport)
            assertEquals(2, after.legIndex)
            assertEquals(before.plan, after.plan)
            // Points arrive one by one and are stored every few seconds: at most the last few are lost.
            assertTrue(before.distanceM - after.distanceM < 30, "lost ${before.distanceM - after.distanceM} m")
            assertEquals(before.timer.at(clock.ms), after.timer.at(clock.ms))
            second.nextLeg(ActivityType.RIDE)
            move(5)
            second.finishAndWait()
            assertEquals(
                listOf(ActivityType.SWIM, ActivityType.TRANSITION, ActivityType.RIDE),
                second.pending
                    .first()
                    .single()
                    .sports,
            )
        }

    @Test
    fun asksTheDeviceForOnlyWhatItNeeds() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.start(ActivityType.RUN).getOrThrow()
            recorder.setVisible(true)
            recorder.updateSettings { it.copy(keepCpuAwake = true) }
            recorder.pause()
            recorder.resume()
            recorder.setVisible(false)
            recorder.discard()
            assertEquals(
                listOf(
                    TrackingMode.BATCHED to false,
                    TrackingMode.REALTIME to false,
                    TrackingMode.REALTIME to true,
                    TrackingMode.IDLE to false,
                    TrackingMode.REALTIME to true,
                    TrackingMode.BATCHED to true,
                    TrackingMode.OFF to false,
                ),
                device.modes,
            )
            assertNull(
                core.db.recordingQueries
                    .activeRecording()
                    .executeAsOneOrNull(),
            )
            assertTrue(recorder.settings.value.keepCpuAwake)
            // The choice outlives the app.
            assertTrue(recorder(core).settings.value.keepCpuAwake)
        }

    @Test
    fun warmsUpThePositionWhileTheRecordScreenShows() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.setVisible(true)
            assertEquals(listOf(TrackingMode.WARMUP to false), device.modes)
            val here = LocationFix(clock.ms, 48.0, 11.0, accuracyM = 4.0)
            device.onFixes?.invoke(listOf(here))
            assertEquals(here, recorder.standby.value)
            // A position from the networks does not push the satellites' aside.
            device.onFixes?.invoke(listOf(here.copy(timeMs = clock.ms + 1000, approximate = true)))
            assertEquals(here, recorder.standby.value)
            recorder.start(ActivityType.RUN).getOrThrow()
            assertNull(recorder.standby.value)
            recorder.discard()
            recorder.setVisible(false)
            assertEquals(
                listOf(TrackingMode.WARMUP, TrackingMode.REALTIME, TrackingMode.WARMUP, TrackingMode.OFF),
                device.modes.map { it.first },
            )
        }

    @Test
    fun keepsTheDisplayOnOnlyWhileRecordingOnScreen() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.updateSettings { it.copy(keepScreenOn = true) }
            recorder.setVisible(true)
            assertEquals(false, recorder.screenWanted.value)
            recorder.start(ActivityType.RUN).getOrThrow()
            assertEquals(true, recorder.screenWanted.value)
            recorder.pause()
            assertEquals(false, recorder.screenWanted.value)
            recorder.resume()
            recorder.setVisible(false)
            assertEquals(false, recorder.screenWanted.value)
        }

    @Test
    fun exportsTheRecordingInProgress() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.start(ActivityType.HIKE).getOrThrow()
            move(8)
            recorder.exportFit(null).getOrThrow()
            val (name, bytes) = assertNotNull(device.shared)
            assertTrue(name.endsWith(".fit"))
            assertEquals(0, crc16(bytes, 0, bytes.size))
            assertNotNull(recorder.live.value, "exporting does not end the recording")
        }

    @Test
    fun offersMultisportFromCoreEightOn() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            assertFalse(recorder.multisportAvailable(), "an unknown version does not have it")
            core.on("AuthService/GetInstanceInfo") { Reply.Ok(GetInstanceInfoResponse(version = "0.7.7")) }
            assertFalse(recorder.multisportAvailable())
            core.on("AuthService/GetInstanceInfo") { Reply.Ok(GetInstanceInfoResponse(version = "v0.8.0")) }
            assertTrue(recorder.multisportAvailable())
            assertTrue(recorder.uploadAllowed(), "a token that does not list its scopes is not refused up front")
            assertTrue(versionAtLeast("0.10.2", "0.8.0"))
            assertTrue(versionAtLeast("0.8.0-rc1", "0.8.0"))
            assertTrue(versionAtLeast("1.0", "0.8.0"))
            assertFalse(versionAtLeast("0.7.99", "0.8.0"))
            assertFalse(versionAtLeast("dev", "0.8.0"))
            assertFalse(versionAtLeast(null, "0.8.0"))
        }

    /** One fix a second for [seconds], [metresPerSecond] north each time. */
    private suspend fun walk(
        seconds: Int,
        metresPerSecond: Double,
        fromMetres: Double = 0.0,
    ): Double {
        var metres = fromMetres
        repeat(seconds) {
            clock.ms += 1000
            metres += metresPerSecond
            val fix =
                LocationFix(
                    clock.ms,
                    48.0 + metres / METRES_PER_DEGREE,
                    11.0,
                    speedMps = metresPerSecond,
                    accuracyM = 4.0,
                )
            device.onFixes?.invoke(listOf(fix))
        }
        return metres
    }

    @Test
    fun stopsTheTimerWhileStandingStill() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.updateSettings { it.copy(autoPause = true) }
            recorder.setVisible(false)
            recorder.start(ActivityType.RUN).getOrThrow()
            val reached = walk(20, 3.0)
            walk(30, 0.0, reached)
            val standing = assertNotNull(recorder.live.value)
            assertEquals(RecorderState.PAUSED, standing.state)
            assertTrue(standing.autoPaused)
            // The position source stays on: it is what notices the user moving again.
            assertEquals(TrackingMode.BATCHED, device.modes.last().first)
            // 20 s moving, then the few seconds it takes to be sure.
            assertEquals(26_000, standing.timer.at(clock.ms))
            walk(10, 3.0, reached)
            val moving = assertNotNull(recorder.live.value)
            assertEquals(RecorderState.RECORDING, moving.state)
            assertEquals(false, moving.autoPaused)
            // Stopped by hand it stays stopped, and the position source goes off.
            walk(10, 0.0, reached + 30)
            recorder.pause()
            assertEquals(TrackingMode.IDLE, device.modes.last().first)
            walk(5, 3.0, reached + 30)
            assertEquals(RecorderState.PAUSED, recorder.live.value?.state)
        }

    @Test
    fun aPauseTheRecordingMadeItselfEndsItselfAfterTheAppWasGone() =
        runTest {
            val core = FakeCore().signIn()
            val first = recorder(core)
            first.updateSettings { it.copy(autoPause = true) }
            first.start(ActivityType.RUN).getOrThrow()
            val reached = walk(20, 3.0)
            walk(30, 0.0, reached)
            assertTrue(assertNotNull(first.live.value).autoPaused)

            // The app is ended and comes back: still paused by itself, the position source on.
            val second = recorder(core)
            second.restore()
            val restored = assertNotNull(second.live.value)
            assertEquals(RecorderState.PAUSED, restored.state)
            assertTrue(restored.autoPaused)
            assertTrue(device.modes.last().first != TrackingMode.IDLE)
            walk(10, 3.0, reached)
            assertEquals(RecorderState.RECORDING, second.live.value?.state)
        }

    @Test
    fun aPauseByHandStaysOneAfterTheAppWasGone() =
        runTest {
            val core = FakeCore().signIn()
            val first = recorder(core)
            first.updateSettings { it.copy(autoPause = true) }
            first.start(ActivityType.RUN).getOrThrow()
            val reached = walk(20, 3.0)
            walk(30, 0.0, reached)
            // Paused by itself, then the user wants it to stay paused.
            first.pause()
            val second = recorder(core)
            second.restore()
            val restored = assertNotNull(second.live.value)
            assertEquals(RecorderState.PAUSED, restored.state)
            assertEquals(false, restored.autoPaused)
            assertEquals(TrackingMode.IDLE, device.modes.last().first)
        }

    @Test
    fun switchingAutoPauseOffEndsThePauseItMade() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.updateSettings { it.copy(autoPause = true) }
            recorder.start(ActivityType.RUN).getOrThrow()
            val reached = walk(20, 3.0)
            walk(30, 0.0, reached)
            assertTrue(assertNotNull(recorder.live.value).autoPaused)
            recorder.updateSettings { it.copy(autoPause = false) }
            val live = assertNotNull(recorder.live.value)
            assertEquals(RecorderState.RECORDING, live.state)
            assertEquals(false, live.autoPaused)
        }

    @Test
    fun aTransitionIsNotPausedForStandingStill() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.updateSettings { it.copy(autoPause = true) }
            recorder.start(ActivityType.SWIM, listOf(ActivityType.TRANSITION, ActivityType.RIDE)).getOrThrow()
            val reached = walk(20, 3.0)
            recorder.nextLeg(ActivityType.TRANSITION)
            walk(30, 0.0, reached)
            assertEquals(RecorderState.RECORDING, recorder.live.value?.state)
        }

    @Test
    fun aRestoredRecordingSaysNoOldCue() =
        runTest {
            val core = FakeCore().signIn()
            val first = recorder(core)
            first.updateSettings { it.copy(cueIntervalM = CUE_KILOMETRE_M, cueVoice = true) }
            first.start(ActivityType.RIDE).getOrThrow()
            val reached = walk(260, 10.0)
            val said = device.cues.size
            assertTrue(said >= 2)
            val second = recorder(core)
            second.restore()
            // A few more metres, well short of the next kilometre.
            walk(5, 10.0, reached)
            assertEquals(said, device.cues.size)
        }

    @Test
    fun announcesEveryFullKilometreOnce() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.updateSettings { it.copy(cueIntervalM = CUE_KILOMETRE_M, cueVoice = true) }
            recorder.start(ActivityType.RIDE).getOrThrow()
            // With cues the fixes may not wait in a batch.
            assertEquals(TrackingMode.UNBATCHED, device.modes.last().first)
            walk(250, 10.0)
            assertEquals(listOf(1, 2), device.cues.map { it.first.count })
            val second = device.cues.last().first
            assertEquals(100_000, second.splitMs)
            assertEquals(
                device.cues
                    .first()
                    .first.timerMs + 100_000,
                second.timerMs,
            )
            assertTrue(device.cues.all { it.second })
        }

    @Test
    fun aFinishedRecordingIsLookedOverBeforeItIsSent() =
        runTest {
            val core = FakeCore().signIn()
            core.acceptsUploads()
            val titles = ArrayList<UpdateActivityRequest>()
            core.on("ActivityService/UpdateActivity") { body ->
                titles += UpdateActivityRequest.ADAPTER.decode(body)
                Reply.Ok(UpdateActivityResponse())
            }
            val recorder = recorder(core)
            recorder.start(ActivityType.RUN).getOrThrow()
            move(100)
            recorder.finish().getOrThrow()
            recorder.uploadPending()
            // Nothing is sent, and nothing waits to be sent, until the user says so.
            assertNull(imported)
            assertTrue(recorder.pending.first().isEmpty())
            val review = assertNotNull(recorder.review.value)
            assertEquals(100_000, review.activity.timerMs)
            // The app ended meanwhile: the recording is still there to look over.
            assertEquals(review, recorder(core).also { it.restore() }.review.value)
            val edit =
                RecordingEdit(
                    title = " Evening walk ",
                    trimStartMs = review.activity.startMs + 20_000,
                    sport = ActivityType.WALK,
                )
            recorder.saveReview(edit).getOrThrow()
            recorder.uploadPending()
            assertNull(recorder.review.value)
            assertNotNull(imported)
            assertEquals(listOf("Evening walk"), titles.map { it.title })
            assertEquals(listOf(listOf("title")), titles.map { it.field_mask })
            assertTrue(recorder.pending.first().isEmpty())
        }

    @Test
    fun aRecordingUnderReviewCanBeThrownAway() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.start(ActivityType.RUN).getOrThrow()
            move(10)
            recorder.finish().getOrThrow()
            recorder.discardReview()
            assertNull(recorder.review.value)
            assertNull(
                core.db.recordingQueries
                    .recordingInReview()
                    .executeAsOneOrNull(),
            )
        }

    @Test
    fun theChosenSensorsAreKeptAndGivenToTheDevice() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.addSensor(SensorDevice("AA:BB", "Strap", connected = true))
            recorder.addSensor(SensorDevice("CC:DD", "Power\tmeter"))
            // Adding one twice keeps it once; what the device says about the connection is not kept.
            recorder.addSensor(SensorDevice("AA:BB", "Chest strap"))
            assertEquals(
                listOf(SensorDevice("CC:DD", "Power meter"), SensorDevice("AA:BB", "Chest strap")),
                device.chosenSensors,
            )
            recorder.removeSensor("CC:DD")
            assertEquals(listOf(SensorDevice("AA:BB", "Chest strap")), device.chosenSensors)

            // The app starts again: the device hears of the sensors without the user doing anything.
            device.chosenSensors = emptyList()
            recorder(core)
            assertEquals(listOf(SensorDevice("AA:BB", "Chest strap")), device.chosenSensors)
        }

    @Test
    fun whatTheSensorsSaidIsKeptWithThePoint() =
        runTest {
            val core = FakeCore().signIn()
            val recorder = recorder(core)
            recorder.start(ActivityType.RIDE).getOrThrow()
            val sink = checkNotNull(device.onFixes)
            sink(
                listOf(
                    LocationFix(
                        clock.now().toEpochMilliseconds(),
                        47.0,
                        8.0,
                        accuracyM = 3.0,
                        heartRate = 141,
                        powerW = 230,
                    ),
                ),
            )
            recorder.finish().getOrThrow()
            val fix =
                checkNotNull(recorder.review.value)
                    .activity.points
                    .single()
                    .fix
            assertEquals(141, fix.heartRate)
            assertEquals(230, fix.powerW)
            assertNull(fix.cadence)
        }
}

private const val METRES_PER_DEGREE = 111_195.0
