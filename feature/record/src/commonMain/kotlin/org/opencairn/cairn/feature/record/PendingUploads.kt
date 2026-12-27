package org.opencairn.cairn.feature.record

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.Meters
import org.opencairn.cairn.core.domain.model.PendingRecording
import org.opencairn.cairn.core.domain.model.UploadFailure
import org.opencairn.cairn.ui.design.components.SportIcon
import org.opencairn.cairn.ui.design.format.DateFormatters
import org.opencairn.cairn.ui.design.format.Formatters
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.record_export
import org.opencairn.cairn.ui.design.resources.record_failure_not_allowed
import org.opencairn.cairn.ui.design.resources.record_failure_offline
import org.opencairn.cairn.ui.design.resources.record_failure_quota
import org.opencairn.cairn.ui.design.resources.record_failure_rejected
import org.opencairn.cairn.ui.design.resources.record_pending_retry
import org.opencairn.cairn.ui.design.resources.record_pending_sending
import org.opencairn.cairn.ui.design.resources.record_pending_title
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Finished recordings the server has not confirmed: why not, and what can be done about each. */
@Composable
internal fun PendingUploads(
    state: RecordUiState,
    vm: RecordViewModel,
    formatters: Formatters,
    dates: DateFormatters,
) {
    Text(stringResource(Res.string.record_pending_title), style = MaterialTheme.typography.titleMedium)
    // While recording, the card about signing in again is not shown above; it belongs here.
    val refused = state.pending.any { it.failure == UploadFailure.NOT_ALLOWED }
    if (refused && (state.live != null || state.abilities.uploadAllowed)) {
        SignInAgainCard(state.abilities.canSignInAgain, state.busy, vm)
    }
    state.pending.forEach { recording -> PendingCard(recording, state.busy, vm, formatters, dates) }
}

@Composable
private fun PendingCard(
    recording: PendingRecording,
    busy: Boolean,
    vm: RecordViewModel,
    formatters: Formatters,
    dates: DateFormatters,
) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            recording.sports.forEach { SportIcon(it, modifier = Modifier.size(18.dp)) }
            Text(
                dates.dateTime(Instant.fromEpochMilliseconds(recording.startedAtMs)),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Text(
            formatters.distance(Meters(recording.distanceM)) + " · " +
                formatters.duration(recording.timerMs.milliseconds),
            style = MaterialTheme.typography.bodyMedium,
        )
        val reason =
            when (recording.failure) {
                UploadFailure.OFFLINE -> Res.string.record_failure_offline
                UploadFailure.NOT_ALLOWED -> Res.string.record_failure_not_allowed
                UploadFailure.QUOTA -> Res.string.record_failure_quota
                UploadFailure.REJECTED -> Res.string.record_failure_rejected
                null -> Res.string.record_pending_sending
            }
        Text(
            stringResource(reason),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = vm::retryUploads, enabled = !busy) {
                Text(stringResource(Res.string.record_pending_retry))
            }
            TextButton(onClick = { vm.export(recording.id) }, enabled = !busy) {
                Text(stringResource(Res.string.record_export))
            }
            DiscardButton(onConfirm = { vm.discardPending(recording.id) })
        }
    }
}
