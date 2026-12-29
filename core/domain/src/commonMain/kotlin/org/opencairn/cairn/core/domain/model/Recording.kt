package org.opencairn.cairn.core.domain.model

/**
 * One position fix from the device. [timeMs] is epoch milliseconds on the same clock as the
 * recording's events, and is the moment the fix was taken, not the moment it was delivered.
 * An [approximate] fix comes from networks around the device instead of satellites: good enough
 * to show where the user is while the satellites are still searched, never part of the track.
 */
data class LocationFix(
    val timeMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double? = null,
    val speedMps: Double? = null,
    val accuracyM: Double? = null,
    val approximate: Boolean = false,
    /** What the sensors said at that moment: beats, turns or steps per minute, watts. */
    val heartRate: Int? = null,
    val cadence: Int? = null,
    val powerW: Int? = null,
)

/** A Bluetooth sensor; [address] tells it apart from others of its kind. */
data class SensorDevice(
    val address: String,
    val name: String,
    val connected: Boolean = false,
)

/** The sensors of the recorder: the ones the user chose, the ones a search found, the last values. */
data class SensorStatus(
    /** False where the device has no Bluetooth the recorder can use. */
    val available: Boolean = false,
    val chosen: List<SensorDevice> = emptyList(),
    val found: List<SensorDevice> = emptyList(),
    val searching: Boolean = false,
    val heartRate: Int? = null,
    val cadence: Int? = null,
    val powerW: Int? = null,
)

enum class RecordingEventKind { START, PAUSE, RESUME, LAP, LEG, FINISH }

/** What the user did, and when. [sport] is set on START and LEG. */
data class RecordingEvent(
    val kind: RecordingEventKind,
    val timeMs: Long,
    val sport: ActivityType? = null,
)

/** A fix that was kept, with the distance covered since the start of the recording. */
data class RecordedPoint(
    val fix: LocationFix,
    val distanceM: Double,
)

data class RecordedLap(
    val startMs: Long,
    val endMs: Long,
    val timerMs: Long,
    val distanceM: Double,
)

/** One sport of a recording: a multisport recording has several, a transition being one of them. */
data class RecordedLeg(
    val sport: ActivityType,
    val startMs: Long,
    val endMs: Long,
    val timerMs: Long,
    val distanceM: Double,
    val laps: List<RecordedLap>,
)

/** A finished (or so-far) recording, reduced to what the activity file holds. */
data class RecordedActivity(
    val legs: List<RecordedLeg>,
    val points: List<RecordedPoint>,
    /** The moments the timer started and stopped, in order; starts and stops alternate. */
    val timer: List<TimerChange>,
) {
    val startMs: Long get() = legs.first().startMs
    val endMs: Long get() = legs.last().endMs
    val timerMs: Long get() = legs.sumOf { it.timerMs }
    val distanceM: Double get() = legs.sumOf { it.distanceM }
}

/** A finished recording the user looks over before it is sent. */
data class RecordingReview(
    val id: String,
    val activity: RecordedActivity,
)

/** What the user changes about a finished recording before it is sent. */
data class RecordingEdit(
    /** Becomes the activity's title on the server; blank leaves the server's own. */
    val title: String = "",
    /** Cut off everything before, and after; null keeps the recorded start or end. */
    val trimStartMs: Long? = null,
    val trimEndMs: Long? = null,
    /** The sports to leave out, counted from 0 as they were recorded. */
    val droppedLegs: Set<Int> = emptySet(),
    /** Another sport for a recording of one sport; null keeps the one it was started with. */
    val sport: ActivityType? = null,
)

data class TimerChange(
    val timeMs: Long,
    val running: Boolean,
)

enum class RecorderState { RECORDING, PAUSED }

/** The user's choices for recording; they belong to the device, not to an account. */
data class RecordingSettings(
    /** Uses more battery; for phones that lose fixes with the display off. */
    val keepCpuAwake: Boolean = false,
    /** The display stays on while the record screen shows a running recording. */
    val keepScreenOn: Boolean = false,
    /** The timer stops by itself while the user stands still, and goes on when they move. */
    val autoPause: Boolean = false,
    /** A cue every so many metres ([CUE_KILOMETRE_M], [CUE_MILE_M]); 0 for none. */
    val cueIntervalM: Int = 0,
    /** The cue is spoken; otherwise the phone only vibrates. */
    val cueVoice: Boolean = false,
    /** What the record screen shows below the timer, in this order. */
    val fields: List<DataField> = DataField.DEFAULT,
)

const val CUE_KILOMETRE_M = 1000
const val CUE_MILE_M = 1609

/** A value the record screen can show while recording. */
enum class DataField {
    DISTANCE,

    /** Pace for sports on foot, else speed. */
    SPEED,
    AVERAGE_SPEED,
    LAP_TIME,
    LAP_DISTANCE,
    LAP_SPEED,

    /** The time since the start; from the second sport of a multisport recording on, of this sport. */
    ELAPSED,
    ASCENT,
    ALTITUDE,

    /** From a Bluetooth sensor. */
    HEART_RATE,
    CADENCE,
    POWER,
    ;

    companion object {
        val DEFAULT = listOf(DISTANCE, SPEED, LAP_TIME, LAP_DISTANCE, ELAPSED, ASCENT)
    }
}

/** A lap that is over, as the record screen lists it. */
data class LiveLap(
    val timerMs: Long,
    val distanceM: Double,
)

/** Said or signalled when a full [RecordingSettings.cueIntervalM] is covered. */
data class RecordingCue(
    /** How many intervals are covered, and how long one is. */
    val count: Int,
    val intervalM: Int,
    /** The timer when the interval was completed, and how long the interval took (null when unknown). */
    val timerMs: Long,
    val splitMs: Long?,
)

/** A timer that the screen can advance by itself: [at] needs no new value from the recorder. */
data class TimerReading(
    val accumulatedMs: Long,
    val runningSinceMs: Long?,
) {
    fun at(nowMs: Long): Long = accumulatedMs + (runningSinceMs?.let { (nowMs - it).coerceAtLeast(0) } ?: 0)
}

/** The recording in progress, as the screen shows it. */
data class LiveRecording(
    val state: RecorderState,
    val sport: ActivityType,
    /** 1-based. */
    val legIndex: Int,
    /** 1-based within the leg. */
    val lapIndex: Int,
    val startedAtMs: Long,
    val timer: TimerReading,
    val legTimer: TimerReading,
    val lapTimer: TimerReading,
    val distanceM: Double,
    val legDistanceM: Double,
    val lapDistanceM: Double,
    val ascentM: Double,
    /** From the newest fix; null without one or while paused. */
    val speedMps: Double?,
    /** The newest fix, also while paused; null until the first one. */
    val lastFix: LocationFix?,
    /** The sports planned after the current leg (a preset such as triathlon), next first. */
    val plan: List<ActivityType> = emptyList(),
    /** The laps of the current sport that are over, first lap first. */
    val laps: List<LiveLap> = emptyList(),
    /** Paused because the user stands still: it goes on by itself when they move. */
    val autoPaused: Boolean = false,
)

/** A finished recording that core has not confirmed yet. */
data class PendingRecording(
    val id: String,
    val startedAtMs: Long,
    val sports: List<ActivityType>,
    val distanceM: Double,
    val timerMs: Long,
    val failure: UploadFailure?,
)

/** Why the last upload attempt did not go through. */
enum class UploadFailure {
    /** No connection to the server; the upload is retried by itself. */
    OFFLINE,

    /** The sign-in does not include permission to upload; the user has to sign in again. */
    NOT_ALLOWED,

    /** The account's activity limit is reached. */
    QUOTA,

    /** The server refused the file or failed; retrying by hand may help. */
    REJECTED,
}
