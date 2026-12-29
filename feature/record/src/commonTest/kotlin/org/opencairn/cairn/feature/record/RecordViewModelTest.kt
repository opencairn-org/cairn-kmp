package org.opencairn.cairn.feature.record

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.RecordedActivity
import org.opencairn.cairn.core.domain.model.RecorderState
import org.opencairn.cairn.core.domain.model.RecordingEdit
import org.opencairn.cairn.core.domain.model.RecordingReview
import org.opencairn.cairn.core.domain.repository.RecorderHint
import org.opencairn.cairn.core.domain.repository.RecorderReadiness
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val recorder = FakeRecorder()
    private val session = FakeSession()

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest fun tearDown() = Dispatchers.resetMain()

    /** The model with its state collected, as a screen would have it. */
    private suspend fun TestScope.model(block: suspend TestScope.(RecordViewModel) -> Unit) {
        val vm = RecordViewModel(recorder, session)
        vm.state.test {
            advanceUntilIdle()
            block(vm)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun startsTheChosenSport() =
        runTest(dispatcher) {
            model { vm ->
                vm.selectSport(ActivityType.RIDE)
                vm.start()
                advanceUntilIdle()
                assertEquals(listOf("start ride then "), recorder.calls)
                assertEquals(
                    ActivityType.RIDE,
                    vm.state.value.live
                        ?.sport,
                )
                assertFalse(vm.state.value.busy)
            }
        }

    @Test
    fun aMultisportStartCarriesThePlan() =
        runTest(dispatcher) {
            model { vm ->
                vm.setMultisport(true)
                assertEquals(TRIATHLON, vm.state.value.setup.legs)
                vm.removeLastLeg()
                vm.removeLastLeg()
                vm.addLeg(ActivityType.KAYAK)
                vm.start()
                advanceUntilIdle()
                assertEquals(listOf("start swim then transition,ride,kayak"), recorder.calls)
                vm.nextLeg(ActivityType.TRANSITION)
                advanceUntilIdle()
                assertEquals("leg transition", recorder.calls.last())
            }
        }

    @Test
    fun thePlanNeverLosesItsFirstSport() =
        runTest(dispatcher) {
            model { vm ->
                vm.setMultisport(true)
                repeat(10) { vm.removeLastLeg() }
                advanceUntilIdle()
                assertEquals(listOf(ActivityType.SWIM), vm.state.value.setup.legs)
                vm.useTriathlon()
                advanceUntilIdle()
                assertEquals(TRIATHLON, vm.state.value.setup.legs)
            }
        }

    @Test
    fun multisportStaysOffOnAnOlderServer() =
        runTest(dispatcher) {
            recorder.multisport = false
            model { vm ->
                assertFalse(vm.state.value.abilities.multisport)
                vm.setMultisport(true)
                advanceUntilIdle()
                assertFalse(vm.state.value.setup.multisport)
                vm.start()
                advanceUntilIdle()
                assertEquals(listOf("start run then "), recorder.calls)
            }
        }

    @Test
    fun asksForThePositionBeforeStarting() =
        runTest(dispatcher) {
            recorder.readiness = RecorderReadiness.NO_PERMISSION
            model { vm ->
                vm.start()
                advanceUntilIdle()
                assertEquals(listOf("permission", "start run then "), recorder.calls)
                assertNull(vm.state.value.notice)
            }
        }

    @Test
    fun aRefusedPermissionIsExplainedAndNothingStarts() =
        runTest(dispatcher) {
            recorder.readiness = RecorderReadiness.NO_PERMISSION
            recorder.grantsPermission = false
            model { vm ->
                vm.start()
                advanceUntilIdle()
                assertEquals(listOf("permission"), recorder.calls)
                assertEquals(RecordNotice.PERMISSION_DENIED, vm.state.value.notice)
                assertEquals(RecorderReadiness.NO_PERMISSION, vm.state.value.abilities.readiness)
                assertNull(vm.state.value.live)
                vm.dismissNotice()
                advanceUntilIdle()
                assertNull(vm.state.value.notice)
            }
        }

    @Test
    fun doesNotStartWhileThePositionIsSwitchedOff() =
        runTest(dispatcher) {
            recorder.readiness = RecorderReadiness.LOCATION_OFF
            model { vm ->
                vm.start()
                advanceUntilIdle()
                assertTrue(recorder.calls.isEmpty())
                assertEquals(RecorderReadiness.LOCATION_OFF, vm.state.value.abilities.readiness)
                // Back from the settings with the position on.
                recorder.readiness = RecorderReadiness.READY
                vm.refresh()
                advanceUntilIdle()
                assertEquals(RecorderReadiness.READY, vm.state.value.abilities.readiness)
            }
        }

    @Test
    fun aFailedStartIsReported() =
        runTest(dispatcher) {
            recorder.startFails = true
            model { vm ->
                vm.start()
                advanceUntilIdle()
                assertEquals(RecordNotice.START_FAILED, vm.state.value.notice)
            }
        }

    @Test
    fun followsTheRecordingThroughPauseAndFinish() =
        runTest(dispatcher) {
            model { vm ->
                vm.start()
                advanceUntilIdle()
                vm.lap()
                vm.pause()
                advanceUntilIdle()
                assertEquals(
                    RecorderState.PAUSED,
                    vm.state.value.live
                        ?.state,
                )
                vm.resume()
                advanceUntilIdle()
                assertEquals(
                    RecorderState.RECORDING,
                    vm.state.value.live
                        ?.state,
                )
                vm.export(null)
                advanceUntilIdle()
                assertNotNull(vm.state.value.live)
                vm.finish()
                advanceUntilIdle()
                assertNull(vm.state.value.live)
                assertEquals(
                    listOf("start run then ", "lap", "pause", "resume", "export null", "finish"),
                    recorder.calls,
                )
            }
        }

    @Test
    fun signingInAgainSendsWhatWaits() =
        runTest(dispatcher) {
            recorder.uploadAllowed = false
            model { vm ->
                assertFalse(vm.state.value.abilities.uploadAllowed)
                assertTrue(vm.state.value.abilities.canSignInAgain)
                recorder.uploadAllowed = true
                vm.signInAgain()
                advanceUntilIdle()
                assertEquals(1, session.signIns)
                assertTrue(vm.state.value.abilities.uploadAllowed)
                assertEquals(listOf("upload"), recorder.calls)
            }
        }

    @Test
    fun aFailedSignInChangesNothing() =
        runTest(dispatcher) {
            recorder.uploadAllowed = false
            session.signInFails = true
            model { vm ->
                vm.signInAgain()
                advanceUntilIdle()
                assertEquals(RecordNotice.SIGN_IN_FAILED, vm.state.value.notice)
                assertFalse(vm.state.value.abilities.uploadAllowed)
                assertTrue(recorder.calls.isEmpty())
            }
        }

    @Test
    fun handsWaitingRecordingsToTheRecorder() =
        runTest(dispatcher) {
            model { vm ->
                vm.retryUploads()
                vm.discardPending("r1")
                advanceUntilIdle()
                vm.export("r1")
                advanceUntilIdle()
                vm.setVisible(true)
                vm.openDeviceSettings()
                assertEquals(listOf("upload", "discard r1", "export r1", "visible true", "settings"), recorder.calls)
                recorder.uploaded.value = listOf("a1")
                advanceUntilIdle()
                assertEquals(listOf("a1"), vm.state.value.uploaded)
                vm.dismissUploaded()
                advanceUntilIdle()
                assertTrue(
                    vm.state.value.uploaded
                        .isEmpty(),
                )
            }
        }

    @Test
    fun pointsOutWhatMaySpoilARecordingUntilItIsResolved() =
        runTest(dispatcher) {
            recorder.hints = setOf(RecorderHint.NOTIFICATIONS_OFF)
            model { vm ->
                assertEquals(setOf(RecorderHint.NOTIFICATIONS_OFF), vm.state.value.abilities.hints)
                vm.resolveHint(RecorderHint.NOTIFICATIONS_OFF)
                advanceUntilIdle()
                assertTrue(
                    vm.state.value.abilities.hints
                        .isEmpty(),
                )
            }
        }

    @Test
    fun aFinishedRecordingIsSavedWithItsChanges() =
        runTest(dispatcher) {
            recorder.review.value = RecordingReview("r1", RecordedActivity(emptyList(), emptyList(), emptyList()))
            model { vm ->
                assertEquals(
                    "r1",
                    vm.state.value.review
                        ?.id,
                )
                vm.editReview { it.copy(title = "Evening run") }
                recorder.saveFails = true
                vm.saveReview()
                advanceUntilIdle()
                // The changes are still there for another try.
                assertEquals(RecordNotice.SAVE_FAILED, vm.state.value.notice)
                assertEquals("Evening run", vm.state.value.edit.title)
                recorder.saveFails = false
                vm.saveReview()
                advanceUntilIdle()
                assertEquals(null, vm.state.value.review)
                assertEquals(RecordingEdit(), vm.state.value.edit)
                assertEquals(listOf("save Evening run", "save Evening run"), recorder.calls)
            }
        }
}
