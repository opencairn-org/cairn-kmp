package org.opencairn.cairn.feature.record

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.core.domain.model.LiveRecording
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.Meters
import org.opencairn.cairn.core.domain.model.MetersPerSecond
import org.opencairn.cairn.core.domain.model.RecorderState
import org.opencairn.cairn.ui.design.components.SportIcon
import org.opencairn.cairn.ui.design.components.StatTile
import org.opencairn.cairn.ui.design.components.label
import org.opencairn.cairn.ui.design.format.Formatters
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.record_ascent
import org.opencairn.cairn.ui.design.resources.record_cancel
import org.opencairn.cairn.ui.design.resources.record_discard
import org.opencairn.cairn.ui.design.resources.record_discard_text
import org.opencairn.cairn.ui.design.resources.record_discard_title
import org.opencairn.cairn.ui.design.resources.record_distance
import org.opencairn.cairn.ui.design.resources.record_export
import org.opencairn.cairn.ui.design.resources.record_finish
import org.opencairn.cairn.ui.design.resources.record_gps_lost
import org.opencairn.cairn.ui.design.resources.record_lap
import org.opencairn.cairn.ui.design.resources.record_lap_distance
import org.opencairn.cairn.ui.design.resources.record_lap_time
import org.opencairn.cairn.ui.design.resources.record_leg
import org.opencairn.cairn.ui.design.resources.record_leg_time
import org.opencairn.cairn.ui.design.resources.record_map_hide
import org.opencairn.cairn.ui.design.resources.record_map_show
import org.opencairn.cairn.ui.design.resources.record_next_planned
import org.opencairn.cairn.ui.design.resources.record_next_sport
import org.opencairn.cairn.ui.design.resources.record_other_sport
import org.opencairn.cairn.ui.design.resources.record_pace
import org.opencairn.cairn.ui.design.resources.record_pause
import org.opencairn.cairn.ui.design.resources.record_resume
import org.opencairn.cairn.ui.design.resources.record_speed
import org.opencairn.cairn.ui.design.resources.record_state_paused
import org.opencairn.cairn.ui.design.resources.record_state_recording
import org.opencairn.cairn.ui.design.resources.record_time
import org.opencairn.cairn.ui.map.LiveTrackMap
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

/** Sports people follow by pace rather than speed. */
private val PACE_SPORTS = setOf(ActivityType.RUN, ActivityType.WALK, ActivityType.HIKE)

@Composable
internal fun LiveRecordingView(
    live: LiveRecording,
    state: RecordUiState,
    vm: RecordViewModel,
    formatters: Formatters,
) {
    val recording = live.state == RecorderState.RECORDING
    val now = currentTimeMs(ticking = recording)
    Header(live, now)
    Text(
        formatters.clock(live.timer.at(now).milliseconds),
        style = MaterialTheme.typography.displayLarge,
        modifier = Modifier.fillMaxWidth(),
    )
    Stats(live, now, formatters)
    LiveMap(vm, live.lastFix)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        if (recording) {
            OutlinedButton(onClick = vm::lap, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.record_lap))
            }
            Button(onClick = vm::pause, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.record_pause))
            }
        } else {
            Button(onClick = vm::resume, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.record_resume))
            }
            Button(onClick = vm::finish, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.record_finish))
            }
        }
    }
    if (state.abilities.multisport) NextSport(live.plan.firstOrNull(), vm)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { vm.export(null) }, enabled = !state.busy) {
            Text(stringResource(Res.string.record_export))
        }
        if (!recording) DiscardButton(onConfirm = vm::discard)
    }
}

@Composable
private fun Header(
    live: LiveRecording,
    now: Long,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SportIcon(live.sport, modifier = Modifier.size(28.dp))
        Column(modifier = Modifier.weight(1f)) {
            val leg = if (live.legIndex > 1) " · " + stringResource(Res.string.record_leg, live.legIndex) else ""
            Text(live.sport.label() + leg, style = MaterialTheme.typography.titleMedium)
            val status =
                if (live.state == RecorderState.RECORDING) {
                    Res.string.record_state_recording
                } else {
                    Res.string.record_state_paused
                }
            Text(
                stringResource(status),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // While recording a position arrives every second: a long silence means the signal is gone.
        val fix = live.lastFix
        val lost =
            live.state == RecorderState.RECORDING && fix != null && !fix.approximate && now - fix.timeMs > GPS_LOST_MS
        Text(
            if (lost) stringResource(Res.string.record_gps_lost) else gpsStatus(fix),
            color = if (lost) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun Stats(
    live: LiveRecording,
    now: Long,
    formatters: Formatters,
) {
    val speed = live.speedMps?.let { MetersPerSecond(it) }
    val tiles =
        buildList {
            add(stringResource(Res.string.record_distance) to formatters.distance(Meters(live.distanceM)))
            if (live.sport in PACE_SPORTS) {
                add(stringResource(Res.string.record_pace) to (speed?.let { formatters.pace(it) } ?: "--"))
            } else {
                add(stringResource(Res.string.record_speed) to (speed?.let { formatters.speed(it) } ?: "--"))
            }
            val lapTime = formatters.clock(live.lapTimer.at(now).milliseconds)
            add(stringResource(Res.string.record_lap_time, live.lapIndex) to lapTime)
            add(stringResource(Res.string.record_lap_distance) to formatters.distance(Meters(live.lapDistanceM)))
            if (live.legIndex > 1) {
                val legTime = formatters.clock(live.legTimer.at(now).milliseconds)
                add(stringResource(Res.string.record_leg_time) to legTime)
            } else {
                add(stringResource(Res.string.record_time) to formatters.clock((now - live.startedAtMs).milliseconds))
            }
            add(stringResource(Res.string.record_ascent) to formatters.elevation(Meters(live.ascentM)))
        }
    tiles.chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            pair.forEach { (label, value) -> StatTile(label, value, modifier = Modifier.weight(1f)) }
        }
    }
}

/**
 * The map can be put away: hidden, it is not part of the screen at all, so it loads no tiles
 * and draws nothing. The track is only read while it shows.
 */
@Composable
private fun LiveMap(
    vm: RecordViewModel,
    lastFix: LocationFix?,
) {
    var shown by rememberSaveable { mutableStateOf(true) }
    TextButton(onClick = { shown = !shown }) {
        Text(stringResource(if (shown) Res.string.record_map_hide else Res.string.record_map_show))
    }
    if (shown) {
        val track by vm.track.collectAsStateWithLifecycle()
        // Until the track has its first point, the map shows where the device is.
        val here =
            remember(lastFix?.latitude, lastFix?.longitude) { lastFix?.let { GeoPoint(it.latitude, it.longitude) } }
        LiveTrackMap(
            track,
            modifier = Modifier.fillMaxWidth().height(280.dp).clip(MaterialTheme.shapes.medium),
            position = here,
        )
    }
}

/** One tap moves on to the planned sport; anything else is picked from the list. */
@Composable
private fun NextSport(
    planned: ActivityType?,
    vm: RecordViewModel,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        if (planned != null) {
            OutlinedButton(onClick = { vm.nextLeg(planned) }, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.record_next_planned, planned.label()))
            }
            TextButton(onClick = { picking = true }) { Text(stringResource(Res.string.record_other_sport)) }
        } else {
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.record_next_sport))
            }
        }
    }
    if (picking) {
        SportPickerDialog(
            title = stringResource(Res.string.record_next_sport),
            onPick = {
                vm.nextLeg(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
internal fun SportPickerDialog(
    title: String,
    onPick: (ActivityType) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { SportChips(LEG_SPORTS, selected = null, onPick = onPick) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.record_cancel)) } },
    )
}

@Composable
internal fun DiscardButton(onConfirm: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) {
        Text(stringResource(Res.string.record_discard), color = MaterialTheme.colorScheme.error)
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(Res.string.record_discard_title)) },
            text = { Text(stringResource(Res.string.record_discard_text)) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    onConfirm()
                }) { Text(stringResource(Res.string.record_discard), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }) { Text(stringResource(Res.string.record_cancel)) }
            },
        )
    }
}

/**
 * The time, moved on once a second while [ticking] and only while the screen is on: the
 * recorder itself needs no clock ticks, the timers are worked out from this value.
 */
@Composable
private fun currentTimeMs(ticking: Boolean): Long {
    var now by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(ticking, owner) {
        now = Clock.System.now().toEpochMilliseconds()
        if (ticking) {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    now = Clock.System.now().toEpochMilliseconds()
                    delay(TICK_MS - now % TICK_MS)
                }
            }
        }
    }
    return now
}

private const val TICK_MS = 1000L
private const val GPS_LOST_MS = 10_000L
