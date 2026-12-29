package org.opencairn.cairn.feature.record

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.Meters
import org.opencairn.cairn.core.domain.model.RecordedActivity
import org.opencairn.cairn.core.domain.model.RecordedLeg
import org.opencairn.cairn.core.domain.model.RecordingEdit
import org.opencairn.cairn.core.domain.model.RecordingReview
import org.opencairn.cairn.core.domain.recording.applyTo
import org.opencairn.cairn.ui.design.components.SportIcon
import org.opencairn.cairn.ui.design.components.StatTile
import org.opencairn.cairn.ui.design.components.label
import org.opencairn.cairn.ui.design.format.Formatters
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.record_distance
import org.opencairn.cairn.ui.design.resources.record_review_change_sport
import org.opencairn.cairn.ui.design.resources.record_review_empty
import org.opencairn.cairn.ui.design.resources.record_review_legs
import org.opencairn.cairn.ui.design.resources.record_review_name
import org.opencairn.cairn.ui.design.resources.record_review_save
import org.opencairn.cairn.ui.design.resources.record_review_title
import org.opencairn.cairn.ui.design.resources.record_review_trim
import org.opencairn.cairn.ui.design.resources.record_review_trim_end
import org.opencairn.cairn.ui.design.resources.record_review_trim_start
import org.opencairn.cairn.ui.design.resources.record_sport
import org.opencairn.cairn.ui.design.resources.record_time
import kotlin.time.Duration.Companion.milliseconds

private const val MS_PER_SECOND = 1000L

/**
 * A finished recording before it is sent: give it a title, cut off the start and the end (the
 * way to the start line, the walk back to the car), leave a sport out or correct it. Nothing is
 * sent until the user saves.
 */
@Composable
internal fun ReviewView(
    review: RecordingReview,
    edit: RecordingEdit,
    busy: Boolean,
    vm: RecordViewModel,
    formatters: Formatters,
) {
    val recorded = review.activity
    val result = remember(review, edit) { edit.applyTo(recorded) }
    Text(stringResource(Res.string.record_review_title), style = MaterialTheme.typography.headlineSmall)
    OutlinedTextField(
        value = edit.title,
        onValueChange = { title -> vm.editReview { it.copy(title = title) } },
        label = { Text(stringResource(Res.string.record_review_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (result == null) {
        Text(stringResource(Res.string.record_review_empty), color = MaterialTheme.colorScheme.error)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            val distance = formatters.distance(Meters(result.distanceM))
            StatTile(stringResource(Res.string.record_distance), distance, modifier = Modifier.weight(1f))
            val time = formatters.clock(result.timerMs.milliseconds)
            StatTile(stringResource(Res.string.record_time), time, modifier = Modifier.weight(1f))
        }
    }
    if (recorded.legs.size > 1) {
        Text(stringResource(Res.string.record_review_legs), style = MaterialTheme.typography.titleMedium)
        recorded.legs.forEachIndexed { index, leg -> LegRow(index, leg, edit, vm, formatters) }
    }
    if (result?.legs?.size == 1) SportRow(result.legs.single(), vm)
    Trim(recorded, edit, vm, formatters)
    Button(onClick = vm::saveReview, enabled = result != null && !busy, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.record_review_save), style = MaterialTheme.typography.titleMedium)
    }
    DiscardButton(onConfirm = vm::discardReview)
}

@Composable
private fun LegRow(
    index: Int,
    leg: RecordedLeg,
    edit: RecordingEdit,
    vm: RecordViewModel,
    formatters: Formatters,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Checkbox(
            checked = index !in edit.droppedLegs,
            onCheckedChange = { keep ->
                vm.editReview { it.copy(droppedLegs = if (keep) it.droppedLegs - index else it.droppedLegs + index) }
            },
        )
        SportIcon(leg.sport, modifier = Modifier.size(20.dp))
        Text(leg.sport.label(), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(formatters.clock(leg.timerMs.milliseconds), style = MaterialTheme.typography.bodyMedium)
        Text(formatters.distance(Meters(leg.distanceM)), style = MaterialTheme.typography.bodyMedium)
    }
}

/** One sport is left: it can be corrected, for a recording started with the wrong one. */
@Composable
private fun SportRow(
    leg: RecordedLeg,
    vm: RecordViewModel,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SportIcon(leg.sport, modifier = Modifier.size(20.dp))
        Text(leg.sport.label(), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = { picking = true }) { Text(stringResource(Res.string.record_review_change_sport)) }
    }
    if (picking) {
        SportPickerDialog(
            title = stringResource(Res.string.record_sport),
            onPick = { sport ->
                vm.editReview { it.copy(sport = sport) }
                picking = false
            },
            onDismiss = { picking = false },
            sports = RECORDABLE_SPORTS,
        )
    }
}

/** Both ends of the recording on one slider, in whole seconds. */
@Composable
private fun Trim(
    recorded: RecordedActivity,
    edit: RecordingEdit,
    vm: RecordViewModel,
    formatters: Formatters,
) {
    val seconds = ((recorded.endMs - recorded.startMs) / MS_PER_SECOND).toFloat()
    if (seconds < 2f) return
    val start = ((edit.trimStartMs ?: recorded.startMs) - recorded.startMs) / MS_PER_SECOND
    val end = ((edit.trimEndMs ?: recorded.endMs) - recorded.startMs) / MS_PER_SECOND
    Text(stringResource(Res.string.record_review_trim), style = MaterialTheme.typography.titleMedium)
    RangeSlider(
        value = start.toFloat()..end.toFloat(),
        onValueChange = { range ->
            val from = recorded.startMs + range.start.toLong() * MS_PER_SECOND
            val to = recorded.startMs + range.endInclusive.toLong() * MS_PER_SECOND
            vm.editReview {
                it.copy(
                    // The ends themselves mean "as recorded", to the millisecond.
                    trimStartMs = from.takeIf { range.start > 0f },
                    trimEndMs = to.takeIf { range.endInclusive < seconds },
                )
            }
        },
        valueRange = 0f..seconds,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        val cutStart = formatters.clock((start * MS_PER_SECOND).milliseconds)
        val cutEnd = formatters.clock((recorded.endMs - recorded.startMs - end * MS_PER_SECOND).milliseconds)
        val style = MaterialTheme.typography.bodySmall
        Text(stringResource(Res.string.record_review_trim_start, cutStart), style = style)
        Text(stringResource(Res.string.record_review_trim_end, cutEnd), style = style)
    }
}
