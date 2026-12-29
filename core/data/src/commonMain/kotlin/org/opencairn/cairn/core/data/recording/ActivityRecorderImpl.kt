package org.opencairn.cairn.core.data.recording

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import cairn.v1.GetInstanceInfoRequest
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencairn.cairn.core.auth.UPLOAD_SCOPE
import org.opencairn.cairn.core.common.DispatcherProvider
import org.opencairn.cairn.core.common.logger
import org.opencairn.cairn.core.data.CacheScope
import org.opencairn.cairn.core.database.CairnDb
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.PendingRecording
import org.opencairn.cairn.core.domain.model.RecordedPoint
import org.opencairn.cairn.core.domain.model.RecorderState
import org.opencairn.cairn.core.domain.model.RecordingEvent
import org.opencairn.cairn.core.domain.model.RecordingEventKind
import org.opencairn.cairn.core.domain.model.RecordingSettings
import org.opencairn.cairn.core.domain.model.UploadFailure
import org.opencairn.cairn.core.domain.recording.RecordingEngine
import org.opencairn.cairn.core.domain.recording.TrackBuffer
import org.opencairn.cairn.core.domain.recording.newerFix
import org.opencairn.cairn.core.domain.recording.summarizeRecording
import org.opencairn.cairn.core.domain.repository.ActivityRecorder
import org.opencairn.cairn.core.domain.repository.RecorderHint
import org.opencairn.cairn.core.domain.repository.RecorderPlatform
import org.opencairn.cairn.core.domain.repository.RecorderReadiness
import org.opencairn.cairn.core.domain.repository.TrackingMode
import org.opencairn.cairn.core.network.connect.apiResult
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Clock

/**
 * The recorder: one recording at a time, written to the database as it happens (events at once,
 * points every few seconds), turned into a FIT file at the finish and uploaded when the server
 * can be reached. Everything up to the upload works without a connection.
 */
@Suppress("TooManyFunctions")
class ActivityRecorderImpl(
    private val db: CairnDb,
    private val scope: CacheScope,
    http: HttpClient,
    private val platform: RecorderPlatform,
    private val dispatchers: DispatcherProvider,
    private val background: CoroutineScope,
    private val clock: Clock = Clock.System,
) : ActivityRecorder {
    private val log = logger("recorder")
    private val queries get() = db.recordingQueries
    private val uploader = RecordingUploader(scope, http)

    /** Guards [current] and everything in it. */
    private val mutex = Mutex()
    private val uploadMutex = Mutex()
    private var current: Current? = null
    private var visible = false
    private var trackPublishedAtMs = 0L

    private val settingsState = MutableStateFlow(RecordingSettings())
    private val standbyState = MutableStateFlow<LocationFix?>(null)
    private val screenState = MutableStateFlow(false)
    private val track = TrackBuffer()
    private val liveState = MutableStateFlow<LiveRecording?>(null)
    private val trackState = MutableStateFlow<List<GeoPoint>>(emptyList())
    private val uploadedState = MutableStateFlow<List<String>>(emptyList())

    /** The recording in progress. */
    private class Current(
        val id: String,
        val engine: RecordingEngine,
        var plan: List<ActivityType>,
    ) {
        val unsaved = ArrayList<RecordedPoint>()
        var savedAtMs = 0L
    }

    override val supported: Boolean get() = platform.supported
    override val live: StateFlow<LiveRecording?> = liveState.asStateFlow()
    override val trackPoints: StateFlow<List<GeoPoint>> get() = trackState.asStateFlow()
    override val uploaded: StateFlow<List<String>> = uploadedState.asStateFlow()

    override val pending: Flow<List<PendingRecording>> =
        scope.perAccount { account ->
            if (account == null) {
                flowOf(emptyList())
            } else {
                queries.pendingRecordings(account).asFlow().mapToList(dispatchers.io).map { rows ->
                    rows.map { row ->
                        PendingRecording(
                            id = row.id,
                            startedAtMs = row.started_at,
                            sports = row.sports.toSports(),
                            distanceM = row.distance_m,
                            timerMs = row.timer_ms,
                            failure =
                                row.failure?.let { name ->
                                    UploadFailure.entries.firstOrNull { it.name == name }
                                },
                        )
                    }
                }
            }
        }

    override val settings: StateFlow<RecordingSettings> = settingsState.asStateFlow()
    override val standby: StateFlow<LocationFix?> = standbyState.asStateFlow()
    override val screenWanted: StateFlow<Boolean> = screenState.asStateFlow()

    init {
        platform.onFixes = ::onFixes
        background.launch { platform.online.collect { uploadPending() } }
        background.launch {
            val stored = io { SETTING_KEYS.associateWith { db.settingsQueries.byKey(it).executeAsOneOrNull() } }
            mutex.withLock {
                settingsState.value = settingsFrom(stored)
                if (current != null) applyMode()
            }
        }
    }

    override suspend fun updateSettings(change: (RecordingSettings) -> RecordingSettings) {
        mutex.withLock {
            val wanted = change(settingsState.value)
            io { db.transaction { settingsTo(wanted).forEach { (key, value) -> db.settingsQueries.put(key, value) } } }
            settingsState.value = wanted
            applyMode()
        }
    }

    override fun hints(): Set<RecorderHint> = platform.hints()

    override suspend fun resolveHint(hint: RecorderHint) = platform.resolve(hint)

    override fun readiness(): RecorderReadiness = platform.readiness()

    override suspend fun requestPermission(): Boolean = platform.requestPermission()

    override fun openDeviceSettings() = platform.openSettings()

    override suspend fun restore() {
        mutex.withLock {
            if (current != null) return
            val row = io { queries.activeRecording().executeAsOneOrNull() } ?: return
            val events = io { queries.eventsOf(row.id).executeAsList() }.map { it.toEvent() }
            val points = io { queries.pointsOf(row.id).executeAsList() }.map { it.toPoint() }
            val engine = RecordingEngine().apply { restore(events, points) }
            if (!engine.active) {
                // Nothing usable was written before the app went away.
                deleteLocal(row.id)
                return
            }
            val restored = Current(row.id, engine, row.plan.toSports())
            restored.savedAtMs = points.lastOrNull()?.fix?.timeMs ?: 0L
            track.clear()
            points.forEach { track.add(GeoPoint(it.fix.latitude, it.fix.longitude)) }
            current = restored
            publish(restored, withTrack = true)
            applyMode()
            log.i { "picked up recording ${row.id} with ${points.size} points" }
        }
    }

    override suspend fun multisportAvailable(): Boolean {
        // Ask the server when it can be reached (it may have been updated since sign-in), else
        // go by what the app last knew.
        val known = runCatching { scope.serverVersion() }.getOrNull()
        val asked =
            apiResult {
                scope
                    .api()
                    .auth
                    .GetInstanceInfo()
                    .execute(GetInstanceInfoRequest())
                    .version
            }.getOrNull()?.ifBlank { null }
        return versionAtLeast(asked ?: known, MULTISPORT_SINCE)
    }

    override suspend fun uploadAllowed(): Boolean {
        val granted = runCatching { scope.grantedScopes() }.getOrNull() ?: return true
        return UPLOAD_SCOPE in granted
    }

    override suspend fun start(
        sport: ActivityType,
        plan: List<ActivityType>,
    ): Result<Unit> =
        apiResult {
            mutex.withLock {
                check(current == null) { "a recording is already in progress" }
                val account = scope.account()
                val now = clock.now().toEpochMilliseconds()
                val engine = RecordingEngine()
                val start = checkNotNull(engine.apply(RecordingEvent(RecordingEventKind.START, now, sport)))
                val id = now.toString(ID_RADIX) + "-" + Random.nextLong().toULong().toString(ID_RADIX)
                io {
                    db.transaction {
                        queries.insertRecording(id, account, now, plan.toWire())
                        queries.insertEvent(id, 0, start.kind.name, start.timeMs, sport.wire)
                    }
                }
                track.clear()
                val started = Current(id, engine, plan)
                started.savedAtMs = now
                current = started
                publish(started, withTrack = true)
                applyMode()
            }
        }

    override suspend fun pause() = event(RecordingEventKind.PAUSE)

    override suspend fun resume() = event(RecordingEventKind.RESUME)

    override suspend fun lap() = event(RecordingEventKind.LAP)

    override suspend fun nextLeg(sport: ActivityType) = event(RecordingEventKind.LEG, sport)

    private suspend fun event(
        kind: RecordingEventKind,
        sport: ActivityType? = null,
    ) {
        mutex.withLock {
            val recording = current ?: return
            val applied = recording.apply(kind, sport) ?: return
            if (applied.kind == RecordingEventKind.LEG && recording.plan.firstOrNull() == sport) {
                recording.plan = recording.plan.drop(1)
                io { queries.setPlan(recording.plan.toWire(), recording.id) }
            }
            publish(recording, withTrack = false)
            applyMode()
        }
    }

    /** Saves the points so far, then applies and stores the event. Null when it does not apply. */
    private suspend fun Current.apply(
        kind: RecordingEventKind,
        sport: ActivityType? = null,
    ): RecordingEvent? {
        val now = clock.now().toEpochMilliseconds()
        save(this, now)
        val seq = engine.events.size
        val applied = engine.apply(RecordingEvent(kind, now, sport)) ?: return null
        io { queries.insertEvent(id, seq.toLong(), applied.kind.name, applied.timeMs, applied.sport?.wire) }
        return applied
    }

    override suspend fun finish(): Result<Unit> =
        apiResult<Unit> {
            mutex.withLock {
                val recording = current ?: return@withLock
                recording.apply(RecordingEventKind.FINISH)
                val points = io { queries.pointsOf(recording.id).executeAsList() }.map { it.toPoint() }
                val activity = checkNotNull(summarizeRecording(recording.engine.events, points)) { "empty recording" }
                val fit = encodeFit(activity, platform.utcOffsetSeconds(activity.startMs))
                io {
                    queries.finishRecording(
                        fit,
                        activity.legs.map { it.sport }.toWire(),
                        activity.distanceM,
                        activity.timerMs,
                        recording.id,
                    )
                }
                clearCurrent()
            }
            background.launch { uploadPending() }
        }

    override suspend fun discard() {
        mutex.withLock {
            val recording = current ?: return
            deleteLocal(recording.id)
            clearCurrent()
        }
    }

    private fun clearCurrent() {
        current = null
        track.clear()
        liveState.value = null
        trackState.value = emptyList()
        applyMode()
    }

    override fun setVisible(visible: Boolean) {
        background.launch {
            mutex.withLock {
                this@ActivityRecorderImpl.visible = visible
                current?.let { publish(it, withTrack = visible) }
                applyMode()
            }
        }
    }

    /** Called by the platform with new fixes, oldest first; returns once they are stored. */
    private suspend fun onFixes(fixes: List<LocationFix>) {
        mutex.withLock {
            val recording = current
            if (recording == null) {
                // Warming up: only where the device is, for the screen.
                fixes.lastOrNull()?.let { standbyState.value = newerFix(standbyState.value, it) }
                return
            }
            for (fix in fixes) {
                val kept = recording.engine.accept(fix) ?: continue
                recording.unsaved += kept
                track.add(GeoPoint(fix.latitude, fix.longitude))
            }
            val now = fixes.lastOrNull()?.timeMs ?: return
            // A batch is stored at once: the device may sleep again right after it.
            if (fixes.size > 1 || now - recording.savedAtMs >= SAVE_INTERVAL_MS) save(recording, now)
            // Nobody looks at the numbers while the screen is off.
            if (visible) publish(recording, withTrack = now - trackPublishedAtMs >= TRACK_INTERVAL_MS)
        }
    }

    private suspend fun save(
        recording: Current,
        now: Long,
    ) {
        recording.savedAtMs = now
        if (recording.unsaved.isEmpty()) return
        val batch = recording.unsaved.toList()
        recording.unsaved.clear()
        io {
            db.transaction {
                for (point in batch) {
                    val fix = point.fix
                    queries.insertPoint(
                        recording.id,
                        fix.timeMs,
                        fix.latitude,
                        fix.longitude,
                        fix.altitudeM,
                        fix.speedMps,
                        fix.accuracyM,
                        point.distanceM,
                    )
                }
            }
        }
    }

    private fun publish(
        recording: Current,
        withTrack: Boolean,
    ) {
        liveState.value = recording.engine.snapshot(recording.plan)
        if (withTrack) {
            trackState.value = track.points()
            trackPublishedAtMs = recording.engine
                .snapshot()
                ?.lastFix
                ?.timeMs ?: 0L
        }
    }

    private fun applyMode() {
        val state = current?.engine?.snapshot()?.state
        val mode =
            when {
                state == null -> {
                    if (visible &&
                        platform.readiness() == RecorderReadiness.READY
                    ) {
                        TrackingMode.WARMUP
                    } else {
                        TrackingMode.OFF
                    }
                }

                state == RecorderState.PAUSED -> {
                    TrackingMode.IDLE
                }

                visible -> {
                    TrackingMode.REALTIME
                }

                else -> {
                    TrackingMode.BATCHED
                }
            }
        if (mode != TrackingMode.WARMUP) standbyState.value = null
        val settings = settingsState.value
        screenState.value = settings.keepScreenOn && visible && state == RecorderState.RECORDING
        val recording = mode == TrackingMode.BATCHED || mode == TrackingMode.REALTIME
        platform.setTracking(mode, keepCpuAwake = recording && settings.keepCpuAwake)
    }

    override suspend fun uploadPending() {
        val account = runCatching { scope.account() }.getOrNull() ?: return
        uploadMutex.withLock {
            val ids = io { queries.pendingRecordings(account).executeAsList() }.map { it.id }
            for (id in ids) {
                // Without a connection the next one would fail the same way.
                if (uploadOne(id) == UploadFailure.OFFLINE) break
            }
        }
    }

    /** Sends one finished recording; null when it is on the server (or no longer here). */
    private suspend fun uploadOne(id: String): UploadFailure? {
        val row = io { queries.fitOf(id).executeAsOneOrNull() }
        val fit = row?.fit ?: return null
        return when (val outcome = uploader.upload(fileName(row.started_at), fit)) {
            is UploadOutcome.Done -> {
                deleteLocal(id)
                uploadedState.value = outcome.activityIds
                log.i { "recording $id uploaded as ${outcome.activityIds.size} activities" }
                null
            }

            is UploadOutcome.Failed -> {
                io { queries.setFailure(outcome.failure.name, id) }
                log.w { "recording $id not uploaded: ${outcome.failure}" }
                outcome.failure
            }
        }
    }

    override suspend fun discardPending(id: String) = deleteLocal(id)

    override fun dismissUploaded() {
        uploadedState.value = emptyList()
    }

    override suspend fun exportFit(id: String?): Result<Unit> =
        apiResult {
            val (startedAt, fit) =
                if (id == null) {
                    mutex.withLock {
                        val recording = checkNotNull(current) { "no recording in progress" }
                        val now = clock.now().toEpochMilliseconds()
                        save(recording, now)
                        val points = io { queries.pointsOf(recording.id).executeAsList() }.map { it.toPoint() }
                        val activity = checkNotNull(summarizeRecording(recording.engine.events, points, endMs = now))
                        activity.startMs to encodeFit(activity, platform.utcOffsetSeconds(activity.startMs))
                    }
                } else {
                    val row = checkNotNull(io { queries.fitOf(id).executeAsOneOrNull() }) { "no such recording" }
                    row.started_at to checkNotNull(row.fit) { "the recording is not finished" }
                }
            platform.share(fileName(startedAt), fit)
        }

    private suspend fun deleteLocal(id: String) =
        io {
            db.transaction {
                queries.deletePoints(id)
                queries.deleteEvents(id)
                queries.deleteRecording(id)
            }
        }

    private suspend fun <T> io(block: () -> T): T = withContext(dispatchers.io) { block() }

    private fun fileName(startedAtMs: Long) = "cairn-recording-${startedAtMs / MS_PER_SECOND}.fit"

    private companion object {
        const val KEEP_AWAKE = "recording.keep_cpu_awake"
        const val KEEP_SCREEN_ON = "recording.keep_screen_on"
        const val MULTISPORT_SINCE = "0.8.0"
        const val SAVE_INTERVAL_MS = 5_000L
        const val TRACK_INTERVAL_MS = 3_000L
        const val MS_PER_SECOND = 1000L
        const val ID_RADIX = 36
        val SETTING_KEYS = listOf(KEEP_AWAKE, KEEP_SCREEN_ON)

        fun settingsFrom(stored: Map<String, String?>) =
            RecordingSettings(
                keepCpuAwake = stored[KEEP_AWAKE] == "true",
                keepScreenOn = stored[KEEP_SCREEN_ON] == "true",
            )

        fun settingsTo(settings: RecordingSettings): Map<String, String> =
            mapOf(
                KEEP_AWAKE to settings.keepCpuAwake.toString(),
                KEEP_SCREEN_ON to settings.keepScreenOn.toString(),
            )
    }
}

private fun List<ActivityType>.toWire(): String = joinToString(",") { it.wire }

private fun String.toSports(): List<ActivityType> =
    split(',').filter { it.isNotBlank() }.map { ActivityType.fromWire(it) }

private fun org.opencairn.cairn.core.database.EventsOf.toEvent() =
    RecordingEvent(RecordingEventKind.valueOf(kind), time_ms, sport?.let { ActivityType.fromWire(it) })

private fun org.opencairn.cairn.core.database.PointsOf.toPoint() =
    RecordedPoint(LocationFix(time_ms, latitude, longitude, altitude_m, speed_mps, accuracy_m), distance_m)

/**
 * Whether [version] (`0.8.1`, `v0.8.0-rc1`, …) is at least [minimum]; an unknown version is not.
 * A pre-release of the minimum counts: it already has the feature.
 */
internal fun versionAtLeast(
    version: String?,
    minimum: String,
): Boolean {
    fun numbers(s: String) =
        s
            .removePrefix("v")
            .substringBefore('-')
            .substringBefore('+')
            .split('.')
            .map { it.toIntOrNull() }
    val have = numbers(version.orEmpty())
    val want = numbers(minimum)
    if (have.any { it == null }) return false
    val firstDifference =
        (0 until maxOf(have.size, want.size))
            .map { (have.getOrNull(it) ?: 0).compareTo(want.getOrNull(it) ?: 0) }
            .firstOrNull { it != 0 }
    return firstDifference == null || firstDifference > 0
}
