package org.opencairn.cairn.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.AccountKey
import org.opencairn.cairn.core.domain.model.CUE_KILOMETRE_M
import org.opencairn.cairn.core.domain.model.CUE_MILE_M
import org.opencairn.cairn.core.domain.model.DateFormat
import org.opencairn.cairn.core.domain.model.Preferences
import org.opencairn.cairn.core.domain.model.RecordingSettings
import org.opencairn.cairn.core.domain.model.TimeFormat
import org.opencairn.cairn.core.domain.model.Units
import org.opencairn.cairn.core.domain.model.User
import org.opencairn.cairn.ui.design.components.StatRow
import org.opencairn.cairn.ui.design.components.SubPage
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.approve_device_title
import org.opencairn.cairn.ui.design.resources.settings_account
import org.opencairn.cairn.ui.design.resources.settings_auto_pause
import org.opencairn.cairn.ui.design.resources.settings_auto_pause_hint
import org.opencairn.cairn.ui.design.resources.settings_cue
import org.opencairn.cairn.ui.design.resources.settings_cue_hint
import org.opencairn.cairn.ui.design.resources.settings_cue_kilometre
import org.opencairn.cairn.ui.design.resources.settings_cue_mile
import org.opencairn.cairn.ui.design.resources.settings_cue_off
import org.opencairn.cairn.ui.design.resources.settings_cue_voice
import org.opencairn.cairn.ui.design.resources.settings_cue_voice_hint
import org.opencairn.cairn.ui.design.resources.settings_date_format
import org.opencairn.cairn.ui.design.resources.settings_devices
import org.opencairn.cairn.ui.design.resources.settings_format
import org.opencairn.cairn.ui.design.resources.settings_keep_awake
import org.opencairn.cairn.ui.design.resources.settings_keep_awake_hint
import org.opencairn.cairn.ui.design.resources.settings_keep_screen_on
import org.opencairn.cairn.ui.design.resources.settings_keep_screen_on_hint
import org.opencairn.cairn.ui.design.resources.settings_locale_default
import org.opencairn.cairn.ui.design.resources.settings_recording
import org.opencairn.cairn.ui.design.resources.settings_server
import org.opencairn.cairn.ui.design.resources.settings_time_format
import org.opencairn.cairn.ui.design.resources.settings_title
import org.opencairn.cairn.ui.design.resources.settings_units
import org.opencairn.cairn.ui.design.resources.settings_units_imperial
import org.opencairn.cairn.ui.design.resources.settings_units_metric
import org.opencairn.cairn.ui.design.resources.settings_update_check
import org.opencairn.cairn.ui.design.resources.settings_update_check_hint
import org.opencairn.cairn.ui.design.resources.settings_updates

/** Account facts, editable format and units, the server, and device approval. */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    user: User?,
    account: AccountKey?,
    updates: UpdateSetting?,
    onBack: () -> Unit,
    recording: RecordingSetting? = null,
    onApproveDevice: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SubPage(title = stringResource(Res.string.settings_title), onBack = onBack) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section(Res.string.settings_account)
            user?.let {
                StatRow("Name", it.displayName)
                StatRow("Username", it.username)
                StatRow("E-mail", it.email)
            }
            Section(Res.string.settings_format)
            user?.let { FormatEditor(it.preferences, state.saving, viewModel::save) }
            state.error?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Section(Res.string.settings_server)
            account?.let { StatRow("URL", it.serverBaseUrl) }
            state.server?.version?.let { StatRow("cairn-core", it) }
            Section(Res.string.settings_devices)
            OutlinedButton(onClick = onApproveDevice) { Text(stringResource(Res.string.approve_device_title)) }
            recording?.let {
                Section(Res.string.settings_recording)
                RecordingSwitches(it)
            }
            updates?.let {
                Section(Res.string.settings_updates)
                SwitchRow(
                    Res.string.settings_update_check,
                    Res.string.settings_update_check_hint,
                    it.enabled,
                    it.onChange,
                )
            }
        }
    }
}

@Composable
private fun RecordingSwitches(recording: RecordingSetting) {
    val settings = recording.settings
    SwitchRow(
        Res.string.settings_keep_screen_on,
        Res.string.settings_keep_screen_on_hint,
        settings.keepScreenOn,
    ) { on -> recording.onChange { it.copy(keepScreenOn = on) } }
    SwitchRow(
        Res.string.settings_keep_awake,
        Res.string.settings_keep_awake_hint,
        settings.keepCpuAwake,
    ) { on -> recording.onChange { it.copy(keepCpuAwake = on) } }
    SwitchRow(
        Res.string.settings_auto_pause,
        Res.string.settings_auto_pause_hint,
        settings.autoPause,
    ) { on -> recording.onChange { it.copy(autoPause = on) } }
    Text(stringResource(Res.string.settings_cue), style = MaterialTheme.typography.bodyLarge)
    Text(
        stringResource(Res.string.settings_cue_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            0 to Res.string.settings_cue_off,
            CUE_KILOMETRE_M to Res.string.settings_cue_kilometre,
            CUE_MILE_M to Res.string.settings_cue_mile,
        ).forEach { (interval, label) ->
            FilterChip(
                selected = settings.cueIntervalM == interval,
                onClick = { recording.onChange { it.copy(cueIntervalM = interval) } },
                label = { Text(stringResource(label)) },
            )
        }
    }
    if (settings.cueIntervalM > 0) {
        SwitchRow(
            Res.string.settings_cue_voice,
            Res.string.settings_cue_voice_hint,
            settings.cueVoice,
        ) { on -> recording.onChange { it.copy(cueVoice = on) } }
    }
}

@Composable
private fun SwitchRow(
    title: org.jetbrains.compose.resources.StringResource,
    hint: org.jetbrains.compose.resources.StringResource,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Section(title: org.jetbrains.compose.resources.StringResource) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun FormatEditor(
    prefs: Preferences,
    saving: Boolean,
    onSave: (Preferences) -> Unit,
) {
    val localeDefault = stringResource(Res.string.settings_locale_default)
    Choice(
        label = stringResource(Res.string.settings_units),
        options = Units.entries,
        selected = prefs.units,
        name = {
            if (it ==
                Units.METRIC
            ) {
                stringResource(Res.string.settings_units_metric)
            } else {
                stringResource(Res.string.settings_units_imperial)
            }
        },
        enabled = !saving,
    ) { onSave(prefs.copy(units = it)) }
    Choice(
        label = stringResource(Res.string.settings_date_format),
        options = DateFormat.entries,
        selected = prefs.dateFormat,
        name = { if (it == DateFormat.LOCALE) localeDefault else it.name },
        enabled = !saving,
    ) { onSave(prefs.copy(dateFormat = it)) }
    Choice(
        label = stringResource(Res.string.settings_time_format),
        options = TimeFormat.entries,
        selected = prefs.timeFormat,
        name = {
            when (it) {
                TimeFormat.LOCALE -> localeDefault
                TimeFormat.H24 -> "24 h"
                TimeFormat.H12 -> "12 h"
            }
        },
        enabled = !saving,
    ) { onSave(prefs.copy(timeFormat = it)) }
}

@Composable
private fun <T> Choice(
    label: String,
    options: List<T>,
    selected: T,
    name: @Composable (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { if (option != selected) onSelect(option) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                    enabled = enabled,
                ) { Text(name(option)) }
            }
        }
    }
}
