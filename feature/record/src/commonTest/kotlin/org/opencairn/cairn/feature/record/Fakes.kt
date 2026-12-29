package org.opencairn.cairn.feature.record

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.opencairn.cairn.core.domain.model.AccountKey
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.DeviceSignIn
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.PendingRecording
import org.opencairn.cairn.core.domain.model.Preferences
import org.opencairn.cairn.core.domain.model.RecorderState
import org.opencairn.cairn.core.domain.model.RecordingEdit
import org.opencairn.cairn.core.domain.model.RecordingReview
import org.opencairn.cairn.core.domain.model.RecordingSettings
import org.opencairn.cairn.core.domain.model.Server
import org.opencairn.cairn.core.domain.model.TimerReading
import org.opencairn.cairn.core.domain.model.User
import org.opencairn.cairn.core.domain.model.UserRole
import org.opencairn.cairn.core.domain.repository.ActivityRecorder
import org.opencairn.cairn.core.domain.repository.RecorderHint
import org.opencairn.cairn.core.domain.repository.RecorderReadiness
import org.opencairn.cairn.core.domain.repository.SessionRepository

/** A recorder that keeps no track and no clock: it only remembers what it was asked to do. */
class FakeRecorder : ActivityRecorder {
    override val supported = true
    override val live = MutableStateFlow<LiveRecording?>(null)
    override val trackPoints = MutableStateFlow<List<GeoPoint>>(emptyList())
    override val pending = MutableStateFlow<List<PendingRecording>>(emptyList())
    override val uploaded = MutableStateFlow<List<String>>(emptyList())
    override val settings = MutableStateFlow(RecordingSettings())
    override val standby = MutableStateFlow<LocationFix?>(null)
    var hints = emptySet<RecorderHint>()

    var readiness = RecorderReadiness.READY
    var grantsPermission = true
    var multisport = true
    var uploadAllowed = true
    var startFails = false
    val calls = ArrayList<String>()

    override suspend fun updateSettings(change: (RecordingSettings) -> RecordingSettings) {
        settings.value = change(settings.value)
    }

    override fun hints() = hints

    override suspend fun resolveHint(hint: RecorderHint) {
        calls += "resolve $hint"
        hints = hints - hint
    }

    override fun readiness() = readiness

    override suspend fun requestPermission(): Boolean {
        calls += "permission"
        if (grantsPermission) readiness = RecorderReadiness.READY
        return grantsPermission
    }

    override fun openDeviceSettings() {
        calls += "settings"
    }

    override suspend fun restore() = Unit

    override suspend fun multisportAvailable() = multisport

    override suspend fun uploadAllowed() = uploadAllowed

    override suspend fun start(
        sport: ActivityType,
        plan: List<ActivityType>,
    ): Result<Unit> {
        calls += "start ${sport.wire} then ${plan.joinToString(",") { it.wire }}"
        if (startFails) return Result.failure(IllegalStateException("no"))
        live.value = liveRecording(sport, plan)
        return Result.success(Unit)
    }

    override suspend fun pause() {
        calls += "pause"
        live.value = live.value?.copy(state = RecorderState.PAUSED)
    }

    override suspend fun resume() {
        calls += "resume"
        live.value = live.value?.copy(state = RecorderState.RECORDING)
    }

    override suspend fun lap() {
        calls += "lap"
    }

    override suspend fun nextLeg(sport: ActivityType) {
        calls += "leg ${sport.wire}"
    }

    override suspend fun finish(): Result<Unit> {
        calls += "finish"
        live.value = null
        return Result.success(Unit)
    }

    override val review = MutableStateFlow<RecordingReview?>(null)
    var saveFails = false

    override suspend fun saveReview(edit: RecordingEdit): Result<Unit> {
        calls += "save ${edit.title}"
        if (saveFails) return Result.failure(IllegalStateException("no"))
        review.value = null
        return Result.success(Unit)
    }

    override suspend fun discardReview() {
        calls += "discard review"
        review.value = null
    }

    override suspend fun discard() {
        calls += "discard"
        live.value = null
    }

    override fun setVisible(visible: Boolean) {
        calls += "visible $visible"
    }

    override suspend fun uploadPending() {
        calls += "upload"
    }

    override suspend fun discardPending(id: String) {
        calls += "discard $id"
    }

    override fun dismissUploaded() {
        uploaded.value = emptyList()
    }

    override suspend fun exportFit(id: String?): Result<Unit> {
        calls += "export $id"
        return Result.success(Unit)
    }
}

fun liveRecording(
    sport: ActivityType,
    plan: List<ActivityType> = emptyList(),
) = LiveRecording(
    state = RecorderState.RECORDING,
    sport = sport,
    legIndex = 1,
    lapIndex = 1,
    startedAtMs = 0,
    timer = TimerReading(0, 0),
    legTimer = TimerReading(0, 0),
    lapTimer = TimerReading(0, 0),
    distanceM = 0.0,
    legDistanceM = 0.0,
    lapDistanceM = 0.0,
    ascentM = 0.0,
    speedMps = null,
    lastFix = null,
    plan = plan,
)

class FakeSession(
    private val oauth: Boolean = true,
) : SessionRepository {
    var signIns = 0
    var signInFails = false
    override val activeAccount: Flow<AccountKey?> = flowOf(null)
    override val currentUser: Flow<User?> = flowOf(null)

    override suspend fun discoverServer(baseUrl: String): Result<Server> = error("unused")

    override suspend fun signIn(server: Server): Result<User> {
        signIns++
        return if (signInFails) Result.failure(IllegalStateException("refused")) else Result.success(user)
    }

    override suspend fun signInWithToken(
        server: Server,
        token: String,
    ): Result<User> = error("unused")

    override suspend fun startDeviceSignIn(server: Server): Result<DeviceSignIn> = error("unused")

    override suspend fun completeDeviceSignIn(
        server: Server,
        signIn: DeviceSignIn,
    ): Result<User> = error("unused")

    override suspend fun refreshCurrentUser(): Result<User> = error("unused")

    override suspend fun updatePreferences(preferences: Preferences): Result<User> = error("unused")

    override suspend fun activeServer() =
        Server("https://cairn.test", "0.8.0", federationEnabled = false, oauthEnabled = oauth)

    override suspend fun signOut() = Unit

    private val user
        get() = User("u1", "sam", "sam@example.test", "Sam", null, UserRole.USER, Preferences(), emptyList(), null)
}
