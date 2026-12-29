package org.opencairn.cairn.feature.record

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.DataField
import org.opencairn.cairn.core.domain.model.LiveLap
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.Meters
import org.opencairn.cairn.core.domain.model.MetersPerSecond
import org.opencairn.cairn.core.domain.model.SensorStatus
import org.opencairn.cairn.ui.design.components.StatTile
import org.opencairn.cairn.ui.design.format.Formatters
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.record_altitude
import org.opencairn.cairn.ui.design.resources.record_ascent
import org.opencairn.cairn.ui.design.resources.record_average_pace
import org.opencairn.cairn.ui.design.resources.record_average_speed
import org.opencairn.cairn.ui.design.resources.record_cadence
import org.opencairn.cairn.ui.design.resources.record_distance
import org.opencairn.cairn.ui.design.resources.record_fields
import org.opencairn.cairn.ui.design.resources.record_fields_hint
import org.opencairn.cairn.ui.design.resources.record_heart_rate
import org.opencairn.cairn.ui.design.resources.record_lap_distance
import org.opencairn.cairn.ui.design.resources.record_lap_n
import org.opencairn.cairn.ui.design.resources.record_lap_pace
import org.opencairn.cairn.ui.design.resources.record_lap_speed
import org.opencairn.cairn.ui.design.resources.record_lap_time
import org.opencairn.cairn.ui.design.resources.record_laps
import org.opencairn.cairn.ui.design.resources.record_leg_time
import org.opencairn.cairn.ui.design.resources.record_ok
import org.opencairn.cairn.ui.design.resources.record_pace
import org.opencairn.cairn.ui.design.resources.record_power
import org.opencairn.cairn.ui.design.resources.record_speed
import org.opencairn.cairn.ui.design.resources.record_time
import kotlin.time.Duration.Companion.milliseconds

/** Sports on foot read better as a pace than as a speed. */
private val PACE_SPORTS = setOf(ActivityType.RUN, ActivityType.WALK, ActivityType.HIKE)

private const val NO_VALUE = "--"
private const val MS_PER_SECOND = 1000.0
private const val SHOWN_LAPS = 5

/** Pace or speed for [sport], from a distance and the time it took; null when nothing was covered. */
private fun Formatters.rate(
    sport: ActivityType,
    metres: Double,
    ms: Long,
): String? {
    if (metres <= 0.0 || ms <= 0) return null
    val speed = MetersPerSecond(metres / (ms / MS_PER_SECOND))
    return if (sport in PACE_SPORTS) pace(speed) else speed(speed)
}

/** The values the user chose, two to a row. */
@Composable
internal fun FieldTiles(
    live: LiveRecording,
    now: Long,
    fields: List<DataField>,
    formatters: Formatters,
    sensors: SensorStatus,
) {
    fields.chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            pair.forEach { field ->
                StatTile(
                    fieldLabel(field, live),
                    sensorValue(field, sensors) ?: fieldValue(field, live, now, formatters),
                    modifier = Modifier.weight(1f),
                )
            }
            // A lone tile keeps the width of its neighbours above.
            if (pair.size == 1) Column(modifier = Modifier.weight(1f)) {}
        }
    }
}

@Composable
private fun fieldLabel(
    field: DataField,
    live: LiveRecording?,
): String {
    val onFoot = live?.sport in PACE_SPORTS
    return when (field) {
        DataField.DISTANCE -> {
            stringResource(Res.string.record_distance)
        }

        DataField.SPEED -> {
            stringResource(if (onFoot) Res.string.record_pace else Res.string.record_speed)
        }

        DataField.AVERAGE_SPEED -> {
            stringResource(if (onFoot) Res.string.record_average_pace else Res.string.record_average_speed)
        }

        DataField.LAP_TIME -> {
            stringResource(Res.string.record_lap_time, live?.lapIndex ?: 1)
        }

        DataField.LAP_DISTANCE -> {
            stringResource(Res.string.record_lap_distance)
        }

        DataField.LAP_SPEED -> {
            stringResource(if (onFoot) Res.string.record_lap_pace else Res.string.record_lap_speed)
        }

        DataField.ELAPSED -> {
            stringResource(if ((live?.legIndex ?: 1) > 1) Res.string.record_leg_time else Res.string.record_time)
        }

        DataField.ASCENT -> {
            stringResource(Res.string.record_ascent)
        }

        DataField.ALTITUDE -> {
            stringResource(Res.string.record_altitude)
        }

        DataField.HEART_RATE -> {
            stringResource(Res.string.record_heart_rate)
        }

        DataField.CADENCE -> {
            stringResource(Res.string.record_cadence)
        }

        DataField.POWER -> {
            stringResource(Res.string.record_power)
        }
    }
}

private fun lapValue(
    field: DataField,
    live: LiveRecording,
    now: Long,
    formatters: Formatters,
): String? =
    when (field) {
        DataField.LAP_TIME -> formatters.clock(live.lapTimer.at(now).milliseconds)
        DataField.LAP_DISTANCE -> formatters.distance(Meters(live.lapDistanceM))
        else -> formatters.rate(live.sport, live.lapDistanceM, live.lapTimer.at(now))
    }

/** What a sensor says right now; null for a value that does not come from one. */
private fun sensorValue(
    field: DataField,
    sensors: SensorStatus,
): String? =
    when (field) {
        DataField.HEART_RATE -> sensors.heartRate?.toString() ?: NO_VALUE
        DataField.CADENCE -> sensors.cadence?.toString() ?: NO_VALUE
        DataField.POWER -> sensors.powerW?.let { "$it W" } ?: NO_VALUE
        else -> null
    }

private fun fieldValue(
    field: DataField,
    live: LiveRecording,
    now: Long,
    formatters: Formatters,
): String =
    when (field) {
        DataField.DISTANCE -> {
            formatters.distance(Meters(live.distanceM))
        }

        DataField.SPEED -> {
            live.speedMps?.let { formatters.rate(live.sport, it, MS_PER_SECOND.toLong()) }
        }

        DataField.AVERAGE_SPEED -> {
            formatters.rate(live.sport, live.distanceM, live.timer.at(now))
        }

        DataField.LAP_TIME, DataField.LAP_DISTANCE, DataField.LAP_SPEED -> {
            lapValue(field, live, now, formatters)
        }

        DataField.ELAPSED -> {
            val ms = if (live.legIndex > 1) live.legTimer.at(now) else now - live.startedAtMs
            formatters.clock(ms.milliseconds)
        }

        DataField.ASCENT -> {
            formatters.elevation(Meters(live.ascentM))
        }

        DataField.ALTITUDE -> {
            live.lastFix
                ?.takeUnless { it.approximate }
                ?.altitudeM
                ?.let { formatters.elevation(Meters(it)) }
        }

        // The rest comes from a sensor: see sensorValue.
        else -> {
            null
        }
    } ?: NO_VALUE

/** The laps of this sport that are over, the newest first. */
@Composable
internal fun LapTable(
    live: LiveRecording,
    formatters: Formatters,
) {
    if (live.laps.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.record_laps), style = MaterialTheme.typography.titleSmall)
        live.laps.withIndex().reversed().take(SHOWN_LAPS).forEach { (index, lap) ->
            LapRow(index + 1, lap, live.sport, formatters)
        }
    }
}

@Composable
private fun LapRow(
    number: Int,
    lap: LiveLap,
    sport: ActivityType,
    formatters: Formatters,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        val style = MaterialTheme.typography.bodyMedium
        Text(stringResource(Res.string.record_lap_n, number), style = style, modifier = Modifier.weight(1f))
        Text(formatters.clock(lap.timerMs.milliseconds), style = style, modifier = Modifier.weight(1f))
        Text(formatters.distance(Meters(lap.distanceM)), style = style, modifier = Modifier.weight(1f))
        Text(
            formatters.rate(sport, lap.distanceM, lap.timerMs) ?: NO_VALUE,
            style = style,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Choose what the record screen shows: a tap adds a value at the end or takes it away. */
@Composable
internal fun FieldsDialog(
    chosen: List<DataField>,
    live: LiveRecording?,
    onChange: (List<DataField>) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.record_fields)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.record_fields_hint), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // The chosen ones first, in their order on the screen.
                    (chosen + (DataField.entries - chosen.toSet())).forEach { field ->
                        FilterChip(
                            selected = field in chosen,
                            onClick = { onChange(if (field in chosen) chosen - field else chosen + field) },
                            label = { Text(fieldLabel(field, live)) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.record_ok)) } },
    )
}
