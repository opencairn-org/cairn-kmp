package org.opencairn.cairn.feature.record

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.DataField
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.PendingRecording
import org.opencairn.cairn.core.domain.model.RecordingEdit
import org.opencairn.cairn.core.domain.model.RecordingReview
import org.opencairn.cairn.core.domain.model.RecordingSettings
import org.opencairn.cairn.core.domain.model.SensorDevice
import org.opencairn.cairn.core.domain.model.SensorStatus
import org.opencairn.cairn.core.domain.repository.ActivityRecorder
import org.opencairn.cairn.core.domain.repository.RecorderHint
import org.opencairn.cairn.core.domain.repository.RecorderReadiness
import org.opencairn.cairn.core.domain.repository.SessionRepository

/** The sports a recording can be started with, the most common first. */
val RECORDABLE_SPORTS: List<ActivityType> =
    listOf(
        ActivityType.RUN,
        ActivityType.RIDE,
        ActivityType.WALK,
        ActivityType.HIKE,
        ActivityType.SWIM,
        ActivityType.ROW,
        ActivityType.KAYAK,
        ActivityType.SUP,
        ActivityType.SKI,
        ActivityType.SNOWBOARD,
        ActivityType.SKATE,
        ActivityType.SURF,
        ActivityType.CLIMB,
        ActivityType.GOLF,
        ActivityType.TENNIS,
        ActivityType.ELLIPTICAL,
        ActivityType.WHEELCHAIR,
        ActivityType.WORKOUT,
    )

/** What a leg of a multisport recording can be: any sport, or the change between two. */
val LEG_SPORTS: List<ActivityType> = listOf(ActivityType.TRANSITION) + RECORDABLE_SPORTS

val TRIATHLON: List<ActivityType> =
    listOf(
        ActivityType.SWIM,
        ActivityType.TRANSITION,
        ActivityType.RIDE,
        ActivityType.TRANSITION,
        ActivityType.RUN,
    )

/** What the next recording starts with. [legs] only counts while [multisport] is on. */
data class RecordSetup(
    val sport: ActivityType = ActivityType.RUN,
    val multisport: Boolean = false,
    val legs: List<ActivityType> = TRIATHLON,
)

/** What the device and the sign-in allow; asked when the screen opens and after each change. */
data class RecordAbilities(
    val readiness: RecorderReadiness = RecorderReadiness.READY,
    val multisport: Boolean = false,
    val uploadAllowed: Boolean = true,
    /** The server offers the browser sign-in, so the app can ask for the permission itself. */
    val canSignInAgain: Boolean = false,
    /** What may spoil a recording on this device; shown before the start. */
    val hints: Set<RecorderHint> = emptySet(),
)

data class RecordUiState(
    val live: LiveRecording? = null,
    val pending: List<PendingRecording> = emptyList(),
    /** The activities of the last confirmed upload, first leg first. */
    val uploaded: List<String> = emptyList(),
    val setup: RecordSetup = RecordSetup(),
    val abilities: RecordAbilities = RecordAbilities(),
    val busy: Boolean = false,
    val notice: RecordNotice? = null,
    val settings: RecordingSettings = RecordingSettings(),
    /** The finished recording the user looks over, and what they changed about it so far. */
    val review: RecordingReview? = null,
    val edit: RecordingEdit = RecordingEdit(),
)

/** One-off messages the screen words itself. */
enum class RecordNotice { PERMISSION_DENIED, START_FAILED, FINISH_FAILED, SAVE_FAILED, EXPORT_FAILED, SIGN_IN_FAILED }

private data class Local(
    val setup: RecordSetup = RecordSetup(),
    val abilities: RecordAbilities = RecordAbilities(),
    val busy: Boolean = false,
    val notice: RecordNotice? = null,
    val edit: RecordingEdit = RecordingEdit(),
)

/** What the recorder itself reports, gathered so that it combines with the rest in one step. */
private data class Recorded(
    val live: LiveRecording?,
    val pending: List<PendingRecording>,
    val uploaded: List<String>,
    val review: RecordingReview?,
)

/** The record tab. The recording itself lives in [ActivityRecorder] and outlives this model. */
@Suppress("TooManyFunctions")
class RecordViewModel(
    private val recorder: ActivityRecorder,
    private val session: SessionRepository,
) : ViewModel() {
    private val local = MutableStateFlow(Local())

    val state: StateFlow<RecordUiState> =
        combine(
            combine(recorder.live, recorder.pending, recorder.uploaded, recorder.review, ::Recorded),
            recorder.settings,
            local,
        ) { recorded, settings, own ->
            RecordUiState(
                recorded.live,
                recorded.pending,
                recorded.uploaded,
                own.setup,
                own.abilities,
                own.busy,
                own.notice,
                settings,
                recorded.review,
                own.edit,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), RecordUiState())

    /** Changes every few seconds while recording, so it is kept out of [state]. */
    val track: StateFlow<List<GeoPoint>> get() = recorder.trackPoints

    /** Where the device is before a recording starts; see [ActivityRecorder.standby]. */
    val standby: StateFlow<LocationFix?> get() = recorder.standby

    /** The Bluetooth sensors and their last values; they change too often for the screen's state. */
    val sensors: StateFlow<SensorStatus> get() = recorder.sensors

    fun searchSensors() = act { recorder.searchSensors() }

    fun addSensor(device: SensorDevice) = act { recorder.addSensor(device) }

    fun removeSensor(address: String) = act { recorder.removeSensor(address) }

    init {
        refresh()
    }

    /** Asks again what the device and the sign-in allow (the user may come back from the settings). */
    fun refresh() {
        local.update {
            it.copy(abilities = it.abilities.copy(readiness = recorder.readiness(), hints = recorder.hints()))
        }
        viewModelScope.launch {
            val multisport = recorder.multisportAvailable()
            val allowed = recorder.uploadAllowed()
            val oauth = session.activeServer()?.oauthEnabled == true
            local.update {
                it.copy(
                    abilities = RecordAbilities(recorder.readiness(), multisport, allowed, oauth, recorder.hints()),
                    setup = if (multisport) it.setup else it.setup.copy(multisport = false),
                )
            }
        }
    }

    /** Fixes arrive one by one only while the screen is shown; see [ActivityRecorder.setVisible]. */
    fun setVisible(visible: Boolean) = recorder.setVisible(visible)

    fun selectSport(sport: ActivityType) = local.update { it.copy(setup = it.setup.copy(sport = sport)) }

    fun setMultisport(on: Boolean) =
        local.update { it.copy(setup = it.setup.copy(multisport = on && it.abilities.multisport)) }

    fun useTriathlon() = local.update { it.copy(setup = it.setup.copy(legs = TRIATHLON)) }

    fun addLeg(sport: ActivityType) = local.update { it.copy(setup = it.setup.copy(legs = it.setup.legs + sport)) }

    fun removeLastLeg() =
        local.update { own ->
            // A recording needs a sport to start with.
            if (own.setup.legs.size <= 1) own else own.copy(setup = own.setup.copy(legs = own.setup.legs.dropLast(1)))
        }

    fun start() =
        busy {
            if (recorder.readiness() == RecorderReadiness.NO_PERMISSION && !recorder.requestPermission()) {
                local.update { it.copy(abilities = it.abilities.copy(readiness = recorder.readiness())) }
                return@busy RecordNotice.PERMISSION_DENIED
            }
            val readiness = recorder.readiness()
            local.update { it.copy(abilities = it.abilities.copy(readiness = readiness, hints = recorder.hints())) }
            if (readiness != RecorderReadiness.READY) return@busy null
            val setup = local.value.setup
            val legs = if (setup.multisport) setup.legs else listOf(setup.sport)
            recorder.start(legs.first(), legs.drop(1)).fold({ null }, { RecordNotice.START_FAILED })
        }

    fun setFields(fields: List<DataField>) = act { recorder.updateSettings { it.copy(fields = fields) } }

    fun pause() = act { recorder.pause() }

    fun resume() = act { recorder.resume() }

    fun lap() = act { recorder.lap() }

    fun nextLeg(sport: ActivityType) = act { recorder.nextLeg(sport) }

    fun finish() = busy { recorder.finish().fold({ null }, { RecordNotice.FINISH_FAILED }) }

    fun discard() = act { recorder.discard() }

    fun editReview(change: (RecordingEdit) -> RecordingEdit) = local.update { it.copy(edit = change(it.edit)) }

    /** Sends the recording under review with the changes made to it. */
    fun saveReview() =
        busy {
            val failed = recorder.saveReview(local.value.edit).isFailure
            if (!failed) local.update { it.copy(edit = RecordingEdit()) }
            RecordNotice.SAVE_FAILED.takeIf { failed }
        }

    fun discardReview() =
        act {
            recorder.discardReview()
            local.update { it.copy(edit = RecordingEdit()) }
        }

    fun retryUploads() =
        busy {
            recorder.uploadPending()
            null
        }

    fun discardPending(id: String) = act { recorder.discardPending(id) }

    /** Null [id] is the recording in progress. */
    fun export(id: String?) = busy { recorder.exportFit(id).fold({ null }, { RecordNotice.EXPORT_FAILED }) }

    fun dismissUploaded() = recorder.dismissUploaded()

    fun dismissNotice() = local.update { it.copy(notice = null) }

    fun openDeviceSettings() = recorder.openDeviceSettings()

    fun resolveHint(hint: RecorderHint) =
        act {
            recorder.resolveHint(hint)
            local.update { it.copy(abilities = it.abilities.copy(hints = recorder.hints())) }
        }

    /** Signs in once more so the server grants the permission to upload, then sends what waits. */
    fun signInAgain() =
        busy {
            val server = session.activeServer() ?: return@busy RecordNotice.SIGN_IN_FAILED
            if (session.signIn(server).isFailure) return@busy RecordNotice.SIGN_IN_FAILED
            local.update { it.copy(abilities = it.abilities.copy(uploadAllowed = recorder.uploadAllowed())) }
            recorder.uploadPending()
            null
        }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    /** One slow action at a time; its result, if any, is shown as a notice. */
    private fun busy(block: suspend () -> RecordNotice?) {
        if (local.value.busy) return
        local.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val notice = block()
            local.update { it.copy(busy = false, notice = notice) }
        }
    }

    private companion object {
        const val STOP_AFTER_MS = 5_000L
    }
}
