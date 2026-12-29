package org.opencairn.cairn.feature.record

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.repository.RecorderHint
import org.opencairn.cairn.core.domain.repository.RecorderReadiness
import org.opencairn.cairn.ui.design.components.SportIcon
import org.opencairn.cairn.ui.design.components.label
import org.opencairn.cairn.ui.design.format.DateFormatters
import org.opencairn.cairn.ui.design.format.Formatters
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.nav_record
import org.opencairn.cairn.ui.design.resources.record_add_leg
import org.opencairn.cairn.ui.design.resources.record_gps_accuracy
import org.opencairn.cairn.ui.design.resources.record_gps_waiting
import org.opencairn.cairn.ui.design.resources.record_hint_allow
import org.opencairn.cairn.ui.design.resources.record_hint_battery
import org.opencairn.cairn.ui.design.resources.record_hint_notifications
import org.opencairn.cairn.ui.design.resources.record_location_off
import org.opencairn.cairn.ui.design.resources.record_multisport
import org.opencairn.cairn.ui.design.resources.record_multisport_hint
import org.opencairn.cairn.ui.design.resources.record_multisport_unavailable
import org.opencairn.cairn.ui.design.resources.record_notice_export_failed
import org.opencairn.cairn.ui.design.resources.record_notice_finish_failed
import org.opencairn.cairn.ui.design.resources.record_notice_save_failed
import org.opencairn.cairn.ui.design.resources.record_notice_sign_in_failed
import org.opencairn.cairn.ui.design.resources.record_notice_start_failed
import org.opencairn.cairn.ui.design.resources.record_ok
import org.opencairn.cairn.ui.design.resources.record_open_settings
import org.opencairn.cairn.ui.design.resources.record_permission_denied
import org.opencairn.cairn.ui.design.resources.record_remove_leg
import org.opencairn.cairn.ui.design.resources.record_sign_in_again
import org.opencairn.cairn.ui.design.resources.record_sign_in_again_text
import org.opencairn.cairn.ui.design.resources.record_sport
import org.opencairn.cairn.ui.design.resources.record_start
import org.opencairn.cairn.ui.design.resources.record_token_text
import org.opencairn.cairn.ui.design.resources.record_triathlon
import org.opencairn.cairn.ui.design.resources.record_uploaded
import org.opencairn.cairn.ui.design.resources.record_view_activity
import org.opencairn.cairn.ui.map.OfflineMaps
import kotlin.math.roundToInt

/**
 * The record tab: choose a sport and start, or follow the recording in progress; below either,
 * the recordings that still wait for the server.
 */
@Composable
fun RecordScreen(
    vm: RecordViewModel,
    formatters: Formatters,
    dates: DateFormatters,
    onOpenActivity: (String) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // On screen means: this tab is shown and the display is on. Only then do fixes arrive one
    // by one and is the track kept up to date.
    LifecycleStartEffect(vm) {
        vm.setVisible(true)
        vm.refresh()
        onStopOrDispose { vm.setVisible(false) }
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val live = state.live
        if (live == null) {
            Text(stringResource(Res.string.nav_record), style = MaterialTheme.typography.headlineSmall)
        }
        state.notice?.let { NoticeCard(it, state.abilities.readiness, vm) }
        if (state.uploaded.isNotEmpty()) {
            UploadedCard(onView = { onOpenActivity(state.uploaded.first()) }, onDismiss = vm::dismissUploaded)
        }
        val review = state.review
        if (live != null) {
            LiveRecordingView(live, state, vm, formatters)
        } else if (review != null) {
            ReviewView(review, state.edit, state.busy, vm, formatters)
        } else {
            if (!state.abilities.uploadAllowed) SignInAgainCard(state.abilities.canSignInAgain, state.busy, vm)
            Setup(state, vm)
        }
        if (state.pending.isNotEmpty()) PendingUploads(state, vm, formatters, dates)
    }
}

@Composable
private fun Setup(
    state: RecordUiState,
    vm: RecordViewModel,
) {
    val setup = state.setup
    if (!setup.multisport) {
        Text(stringResource(Res.string.record_sport), style = MaterialTheme.typography.titleMedium)
        SportChips(RECORDABLE_SPORTS, selected = setup.sport, onPick = vm::selectSport)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(Res.string.record_multisport), style = MaterialTheme.typography.titleMedium)
            val hint =
                if (state.abilities.multisport) {
                    Res.string.record_multisport_hint
                } else {
                    Res.string.record_multisport_unavailable
                }
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = setup.multisport, onCheckedChange = vm::setMultisport, enabled = state.abilities.multisport)
    }
    if (setup.multisport) LegPlan(setup.legs, vm)
    when (state.abilities.readiness) {
        RecorderReadiness.LOCATION_OFF -> {
            SettingsHint(Res.string.record_location_off, vm)
        }

        // Asked for when starting; the hint follows only after a refusal.
        RecorderReadiness.NO_PERMISSION -> {}

        RecorderReadiness.READY -> {
            val standby by vm.standby.collectAsStateWithLifecycle()
            Text(
                gpsStatus(standby),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    state.abilities.hints.forEach { hint -> HintCard(hint, vm) }
    Button(onClick = vm::start, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.record_start), style = MaterialTheme.typography.titleMedium)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldsButton(state.settings.fields, live = null, vm)
        SensorsButton(vm)
    }
    if (state.abilities.readiness == RecorderReadiness.READY) {
        val standby by vm.standby.collectAsStateWithLifecycle()
        OfflineMaps(here = standby?.let { GeoPoint(it.latitude, it.longitude) })
    }
}

/** The legs of a multisport recording, in order, with the triathlon as a ready-made plan. */
@Composable
private fun LegPlan(
    legs: List<ActivityType>,
    vm: RecordViewModel,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        legs.forEachIndexed { index, sport ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${index + 1}.", style = MaterialTheme.typography.labelMedium)
                SportIcon(sport, modifier = Modifier.size(18.dp))
                Text(sport.label(), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { adding = true }) { Text(stringResource(Res.string.record_add_leg)) }
        TextButton(onClick = vm::removeLastLeg, enabled = legs.size > 1) {
            Text(stringResource(Res.string.record_remove_leg))
        }
        TextButton(onClick = vm::useTriathlon) { Text(stringResource(Res.string.record_triathlon)) }
    }
    if (adding) {
        SportPickerDialog(
            title = stringResource(Res.string.record_add_leg),
            onPick = {
                vm.addLeg(it)
                adding = false
            },
            onDismiss = { adding = false },
        )
    }
}

@Composable
internal fun SportChips(
    sports: List<ActivityType>,
    selected: ActivityType?,
    onPick: (ActivityType) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sports.forEach { sport ->
            FilterChip(
                selected = sport == selected,
                onClick = { onPick(sport) },
                label = { Text(sport.label()) },
                leadingIcon = { SportIcon(sport, modifier = Modifier.size(18.dp)) },
            )
        }
    }
}

/** How well the position is known: the satellites' accuracy, or that they are still searched. */
@Composable
internal fun gpsStatus(fix: LocationFix?): String {
    // An approximate position is on the map, but the track waits for the satellites.
    val accuracy = fix?.takeUnless { it.approximate }?.accuracyM
    return if (accuracy == null) {
        stringResource(Res.string.record_gps_waiting)
    } else {
        stringResource(Res.string.record_gps_accuracy, accuracy.roundToInt())
    }
}

@Composable
private fun HintCard(
    hint: RecorderHint,
    vm: RecordViewModel,
) {
    val (text, button) =
        when (hint) {
            RecorderHint.NOTIFICATIONS_OFF -> Res.string.record_hint_notifications to Res.string.record_hint_allow
            RecorderHint.BATTERY_RESTRICTED -> Res.string.record_hint_battery to Res.string.record_open_settings
        }
    InfoCard {
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { vm.resolveHint(hint) }) { Text(stringResource(button)) }
    }
}

@Composable
private fun SettingsHint(
    text: StringResource,
    vm: RecordViewModel,
) {
    InfoCard {
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = vm::openDeviceSettings) { Text(stringResource(Res.string.record_open_settings)) }
    }
}

@Composable
private fun NoticeCard(
    notice: RecordNotice,
    readiness: RecorderReadiness,
    vm: RecordViewModel,
) {
    val text =
        when (notice) {
            RecordNotice.PERMISSION_DENIED -> Res.string.record_permission_denied
            RecordNotice.START_FAILED -> Res.string.record_notice_start_failed
            RecordNotice.FINISH_FAILED -> Res.string.record_notice_finish_failed
            RecordNotice.SAVE_FAILED -> Res.string.record_notice_save_failed
            RecordNotice.EXPORT_FAILED -> Res.string.record_notice_export_failed
            RecordNotice.SIGN_IN_FAILED -> Res.string.record_notice_sign_in_failed
        }
    InfoCard {
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (notice == RecordNotice.PERMISSION_DENIED && readiness == RecorderReadiness.NO_PERMISSION) {
                TextButton(onClick = vm::openDeviceSettings) { Text(stringResource(Res.string.record_open_settings)) }
            }
            TextButton(onClick = vm::dismissNotice) { Text(stringResource(Res.string.record_ok)) }
        }
    }
}

/** An older sign-in lacks the permission to upload; recording still works, the upload waits. */
@Composable
internal fun SignInAgainCard(
    canSignInAgain: Boolean,
    busy: Boolean,
    vm: RecordViewModel,
) {
    InfoCard {
        val text = if (canSignInAgain) Res.string.record_sign_in_again_text else Res.string.record_token_text
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
        if (canSignInAgain) {
            TextButton(onClick = vm::signInAgain, enabled = !busy) {
                Text(stringResource(Res.string.record_sign_in_again))
            }
        }
    }
}

@Composable
private fun UploadedCard(
    onView: () -> Unit,
    onDismiss: () -> Unit,
) {
    InfoCard {
        Text(stringResource(Res.string.record_uploaded), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onView) { Text(stringResource(Res.string.record_view_activity)) }
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.record_ok)) }
        }
    }
}

@Composable
internal fun InfoCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
    }
}
