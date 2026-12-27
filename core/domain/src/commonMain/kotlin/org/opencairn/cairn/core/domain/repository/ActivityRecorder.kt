package org.opencairn.cairn.core.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.PendingRecording

/**
 * Records an activity on this device and hands it to the server. Recording needs no connection:
 * a finished recording waits on the device until the server confirmed it.
 */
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

    /** Whether the CPU is kept awake while recording (uses more battery, for phones that lose fixes). */
    val keepCpuAwake: Flow<Boolean>

    suspend fun setKeepCpuAwake(on: Boolean)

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

    /** Ends the recording, queues it and tries to upload it. */
    suspend fun finish(): Result<Unit>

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

    /** A recording is paused: the app stays alive, the position source is off. */
    IDLE,

    /** Recording with the display off or the app in the background: fixes may arrive in batches. */
    BATCHED,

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

    fun setTracking(
        mode: TrackingMode,
        keepCpuAwake: Boolean,
    )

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
