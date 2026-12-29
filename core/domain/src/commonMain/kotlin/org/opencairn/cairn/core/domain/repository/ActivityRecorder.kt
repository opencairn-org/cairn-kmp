package org.opencairn.cairn.core.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.PendingRecording
import org.opencairn.cairn.core.domain.model.RecordingCue
import org.opencairn.cairn.core.domain.model.RecordingEdit
import org.opencairn.cairn.core.domain.model.RecordingReview
import org.opencairn.cairn.core.domain.model.RecordingSettings
import org.opencairn.cairn.core.domain.model.SensorDevice
import org.opencairn.cairn.core.domain.model.SensorStatus

/**
 * Records an activity on this device and hands it to the server. Recording needs no connection:
 * a finished recording waits on the device until the server confirmed it.
 */
@Suppress("TooManyFunctions")
interface ActivityRecorder {
    /** False where the device cannot record (no position source wired up). */
    val supported: Boolean

    /** The recording in progress, null when there is none. */
    val live: StateFlow<LiveRecording?>

    /** The track so far, thinned for a map. Only kept up to date while [setVisible] is on. */
    val trackPoints: StateFlow<List<GeoPoint>>

    /** Finished recordings the server has not confirmed yet, newest first. */
    val pending: Flow<List<PendingRecording>>

    /** The activities of the last confirmed upload, first leg first; empty after [dismissUploaded]. */
    val uploaded: StateFlow<List<String>>

    /** How the user wants recordings to behave; kept on the device. */
    val settings: StateFlow<RecordingSettings>

    suspend fun updateSettings(change: (RecordingSettings) -> RecordingSettings)

    /**
     * Where the device is while the record screen shows and nothing is recorded yet: the position
     * source is already on then, so a recording starts with a position. Null when unknown.
     */
    val standby: StateFlow<LocationFix?> get() = NO_FIX

    /** True while the display should stay on: recording, on screen, and the user asked for it. */
    val screenWanted: StateFlow<Boolean> get() = NO_SCREEN

    /** What on this device may get in the way of a recording, for the screen to point out. */
    fun hints(): Set<RecorderHint> = emptySet()

    /** The Bluetooth sensors (heart rate, cadence, power) and what they say right now. */
    val sensors: StateFlow<SensorStatus> get() = NO_SENSORS

    /** Looks for sensors nearby for a while; what it finds shows in [sensors]. */
    suspend fun searchSensors() = Unit

    /** Uses [device] for every recording from now on. */
    suspend fun addSensor(device: SensorDevice) = Unit

    suspend fun removeSensor(address: String) = Unit

    /** Asks the user, or opens the system's settings, to get [hint] out of the way. */
    suspend fun resolveHint(hint: RecorderHint) = Unit

    /** Whether the device is ready to record right now. */
    fun readiness(): RecorderReadiness

    /** Asks the user for the permission to use the position; true when it was given. */
    suspend fun requestPermission(): Boolean

    /** Opens the system's settings for what [readiness] says is missing. */
    fun openDeviceSettings()

    /** Picks up a recording the app was killed in. Call once when the app starts. */
    suspend fun restore()

    /** Whether the server keeps the legs of a multisport recording apart (cairn-core 0.8.0 on). */
    suspend fun multisportAvailable(): Boolean

    /** False when the sign-in is known to lack the permission to upload. */
    suspend fun uploadAllowed(): Boolean

    /** [plan] is the sports to follow [sport], in order (a preset such as triathlon). */
    suspend fun start(
        sport: ActivityType,
        plan: List<ActivityType> = emptyList(),
    ): Result<Unit>

    suspend fun pause()

    suspend fun resume()

    suspend fun lap()

    /** Ends the current leg and starts the next with [sport]; resumes a paused timer. */
    suspend fun nextLeg(sport: ActivityType)

    /** Ends the recording and puts it up for [review]; nothing is sent yet. */
    suspend fun finish(): Result<Unit>

    /** The finished recording the user is looking over; null when there is none. */
    val review: StateFlow<RecordingReview?> get() = NO_REVIEW

    /** Applies [edit] to the recording under review, queues it and tries to upload it. */
    suspend fun saveReview(edit: RecordingEdit): Result<Unit> = Result.success(Unit)

    /** Throws the recording under review away. */
    suspend fun discardReview() = Unit

    /** Throws the recording in progress away. */
    suspend fun discard()

    /** Says whether a screen shows the recording: fixes then arrive one by one, else in batches. */
    fun setVisible(visible: Boolean)

    /** Tries to upload every pending recording; safe to call at any time. */
    suspend fun uploadPending()

    suspend fun discardPending(id: String)

    fun dismissUploaded()

    /** Offers the recording as a FIT file to other apps; null [id] is the recording in progress. */
    suspend fun exportFit(id: String?): Result<Unit>
}

private val NO_FIX = MutableStateFlow<LocationFix?>(null)
private val NO_SCREEN = MutableStateFlow(false)
private val NO_REVIEW = MutableStateFlow<RecordingReview?>(null)
private val NO_SENSORS = MutableStateFlow(SensorStatus())

/** Things that do not stop a recording from starting but may spoil it. */
enum class RecorderHint {
    /** The notification of a running recording is not shown. */
    NOTIFICATIONS_OFF,

    /** The device is of a make known to end apps with the display off, and has not exempted this one. */
    BATTERY_RESTRICTED,
}

enum class RecorderReadiness {
    READY,

    /** The app may not use the position yet. */
    NO_PERMISSION,

    /** The position is switched off for the whole device. */
    LOCATION_OFF,
}

/** How much the device does for the recorder at the moment. */
enum class TrackingMode {
    /** Nothing is recorded. */
    OFF,

    /** Nothing is recorded yet, but the record screen shows: the position source warms up. */
    WARMUP,

    /** A recording is paused: the app stays alive, the position source is off. */
    IDLE,

    /** Recording with the display off or the app in the background: fixes may arrive in batches. */
    BATCHED,

    /** As [BATCHED], but every fix at once: something speaks about them or reacts to them. */
    UNBATCHED,

    /** Recording with the screen showing it: every fix at once. */
    REALTIME,
}

/** What recording needs from the device. Implemented per platform. */
interface RecorderPlatform {
    val supported: Boolean

    /** Emits whenever the device gets a network connection. */
    val online: Flow<Unit>

    /**
     * Receives the fixes, oldest first. The platform calls it on its own thread and waits for it
     * to return, so the fixes are stored before the device may sleep again.
     */
    var onFixes: (suspend (List<LocationFix>) -> Unit)?

    fun readiness(): RecorderReadiness

    suspend fun requestPermission(): Boolean

    fun openSettings()

    fun hints(): Set<RecorderHint> = emptySet()

    suspend fun resolve(hint: RecorderHint) = Unit

    fun setTracking(
        mode: TrackingMode,
        keepCpuAwake: Boolean,
    )

    /** The sensors and their last values; a fix the platform hands over carries the values of its moment. */
    val sensors: StateFlow<SensorStatus> get() = NO_SENSORS

    /** The sensors to hold a connection to while the position source is on. */
    fun setSensors(chosen: List<SensorDevice>) = Unit

    /** Asks for what a search needs and looks for sensors for a while; false when it could not. */
    suspend fun searchSensors(): Boolean = false

    /** Tells the user about [cue]: spoken when [voice], else by a vibration. */
    fun announce(
        cue: RecordingCue,
        voice: Boolean,
    ) = Unit

    /** The device's offset from UTC at [atMs], in seconds. */
    fun utcOffsetSeconds(atMs: Long): Int

    /** Hands [bytes] to the system's share sheet as a file called [name]. */
    suspend fun share(
        name: String,
        bytes: ByteArray,
    )
}

/** For platforms without recording. */
object NoRecorderPlatform : RecorderPlatform {
    override val supported = false
    override val online: Flow<Unit> = emptyFlow()
    override var onFixes: (suspend (List<LocationFix>) -> Unit)? = null

    override fun readiness() = RecorderReadiness.NO_PERMISSION

    override suspend fun requestPermission() = false

    override fun openSettings() = Unit

    override fun setTracking(
        mode: TrackingMode,
        keepCpuAwake: Boolean,
    ) = Unit

    override fun utcOffsetSeconds(atMs: Long): Int = 0

    override suspend fun share(
        name: String,
        bytes: ByteArray,
    ) = Unit
}
