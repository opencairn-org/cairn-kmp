package org.opencairn.cairn.feature.record

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.SensorDevice
import org.opencairn.cairn.core.domain.model.SensorStatus
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.record_ok
import org.opencairn.cairn.ui.design.resources.sensors_add
import org.opencairn.cairn.ui.design.resources.sensors_connected
import org.opencairn.cairn.ui.design.resources.sensors_hint
import org.opencairn.cairn.ui.design.resources.sensors_none_found
import org.opencairn.cairn.ui.design.resources.sensors_remove
import org.opencairn.cairn.ui.design.resources.sensors_search
import org.opencairn.cairn.ui.design.resources.sensors_searching
import org.opencairn.cairn.ui.design.resources.sensors_title
import org.opencairn.cairn.ui.design.resources.sensors_title_count
import org.opencairn.cairn.ui.design.resources.sensors_waiting

/** Opens the sensors; shown only where the device has Bluetooth the recorder can use. */
@Composable
internal fun SensorsButton(vm: RecordViewModel) {
    val sensors by vm.sensors.collectAsStateWithLifecycle()
    if (!sensors.available) return
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Text(
            if (sensors.chosen.isEmpty()) {
                stringResource(Res.string.sensors_title)
            } else {
                stringResource(
                    Res.string.sensors_title_count,
                    sensors.chosen.count { it.connected },
                    sensors.chosen.size,
                )
            },
        )
    }
    if (open) {
        SensorsDialog(
            sensors,
            onSearch = vm::searchSensors,
            onAdd = vm::addSensor,
            onRemove = vm::removeSensor,
            onDismiss = { open = false },
        )
    }
}

/** The sensors in use, and a search for more. */
@Composable
private fun SensorsDialog(
    sensors: SensorStatus,
    onSearch: () -> Unit,
    onAdd: (SensorDevice) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.sensors_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(stringResource(Res.string.sensors_hint), style = MaterialTheme.typography.bodySmall)
                sensors.chosen.forEach { device ->
                    val state = if (device.connected) Res.string.sensors_connected else Res.string.sensors_waiting
                    SensorRow(device.name, stringResource(state), stringResource(Res.string.sensors_remove)) {
                        onRemove(device.address)
                    }
                }
                OutlinedButton(onClick = onSearch, enabled = !sensors.searching) {
                    val label = if (sensors.searching) Res.string.sensors_searching else Res.string.sensors_search
                    Text(stringResource(label))
                }
                sensors.found.forEach { device ->
                    SensorRow(device.name, detail = null, stringResource(Res.string.sensors_add)) { onAdd(device) }
                }
                if (sensors.searching && sensors.found.isEmpty()) {
                    Text(stringResource(Res.string.sensors_none_found), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.record_ok)) } },
    )
}

@Composable
private fun SensorRow(
    name: String,
    detail: String?,
    action: String,
    onAction: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(onClick = onAction) { Text(action) }
    }
}
