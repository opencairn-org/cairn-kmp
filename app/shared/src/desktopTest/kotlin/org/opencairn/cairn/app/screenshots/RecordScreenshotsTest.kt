package org.opencairn.cairn.app.screenshots

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.PendingRecording
import org.opencairn.cairn.core.domain.model.RecordingSettings
import org.opencairn.cairn.core.domain.model.UploadFailure
import org.opencairn.cairn.core.domain.repository.ActivityRecorder
import org.opencairn.cairn.core.domain.repository.RecorderReadiness
import org.opencairn.cairn.feature.record.RecordScreen
import org.opencairn.cairn.feature.record.RecordViewModel
import kotlin.test.Test

/** A recorder at rest with one recording that could not be sent yet. */
private class SampleRecorder : ActivityRecorder {
    override val supported = true
    override val live = MutableStateFlow<LiveRecording?>(null)
    override val trackPoints = MutableStateFlow<List<GeoPoint>>(emptyList())
    override val pending: Flow<List<PendingRecording>> =
        flowOf(
            listOf(
                PendingRecording(
                    id = "r1",
                    // 2026-06-01 08:00 UTC
                    startedAtMs = 1_780_300_800_000L,
                    sports = listOf(ActivityType.SWIM, ActivityType.TRANSITION, ActivityType.RIDE),
                    distanceM = 41_500.0,
                    timerMs = 5_520_000L,
                    failure = UploadFailure.OFFLINE,
                ),
            ),
        )
    override val uploaded = MutableStateFlow<List<String>>(emptyList())
    override val settings = MutableStateFlow(RecordingSettings())

    override suspend fun updateSettings(change: (RecordingSettings) -> RecordingSettings) = Unit

    override fun readiness() = RecorderReadiness.READY

    override suspend fun requestPermission() = true

    override fun openDeviceSettings() = Unit

    override suspend fun restore() = Unit

    override suspend fun multisportAvailable() = true

    override suspend fun uploadAllowed() = true

    override suspend fun start(
        sport: ActivityType,
        plan: List<ActivityType>,
    ) = Result.success(Unit)

    override suspend fun pause() = Unit

    override suspend fun resume() = Unit

    override suspend fun lap() = Unit

    override suspend fun nextLeg(sport: ActivityType) = Unit

    override suspend fun finish() = Result.success(Unit)

    override suspend fun discard() = Unit

    override fun setVisible(visible: Boolean) = Unit

    override suspend fun uploadPending() = Unit

    override suspend fun discardPending(id: String) = Unit

    override fun dismissUploaded() = Unit

    override suspend fun exportFit(id: String?) = Result.success(Unit)
}

class RecordScreenshotsTest : ScreenshotTest() {
    @Test
    fun readyToRecord() =
        onEveryDevice("record") {
            val vm = RecordViewModel(SampleRecorder(), SampleSession())
            RecordScreen(vm, formatters, dates, onOpenActivity = {})
        }

    @Test
    fun multisportPlan() =
        onEveryDevice("record_multisport") {
            val vm = RecordViewModel(SampleRecorder(), SampleSession()).apply { setMultisport(true) }
            RecordScreen(vm, formatters, dates, onOpenActivity = {})
        }
}
