package org.opencairn.cairn.feature.activities

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.Activity
import org.opencairn.cairn.core.domain.model.BestEffort
import org.opencairn.cairn.core.domain.model.BestEffortMetric
import org.opencairn.cairn.core.domain.model.BestEffortWindowKind
import org.opencairn.cairn.core.domain.model.ExportFormat
import org.opencairn.cairn.core.domain.model.Meters
import org.opencairn.cairn.core.domain.model.MetersPerSecond
import org.opencairn.cairn.core.domain.model.Units
import org.opencairn.cairn.ui.charts.CombinedStreamChart
import org.opencairn.cairn.ui.design.components.LoadingBox
import org.opencairn.cairn.ui.design.components.SportIcon
import org.opencairn.cairn.ui.design.components.StaleBanner
import org.opencairn.cairn.ui.design.components.StatRow
import org.opencairn.cairn.ui.design.components.StatTile
import org.opencairn.cairn.ui.design.components.label
import org.opencairn.cairn.ui.design.format.DateFormatters
import org.opencairn.cairn.ui.design.format.Formatters
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.detail_avg_cadence
import org.opencairn.cairn.ui.design.resources.detail_avg_hr
import org.opencairn.cairn.ui.design.resources.detail_avg_pace
import org.opencairn.cairn.ui.design.resources.detail_avg_power
import org.opencairn.cairn.ui.design.resources.detail_avg_speed
import org.opencairn.cairn.ui.design.resources.detail_badge_commute
import org.opencairn.cairn.ui.design.resources.detail_badge_ebike
import org.opencairn.cairn.ui.design.resources.detail_badge_race
import org.opencairn.cairn.ui.design.resources.detail_badge_virtual
import org.opencairn.cairn.ui.design.resources.detail_best_efforts
import org.opencairn.cairn.ui.design.resources.detail_calories
import org.opencairn.cairn.ui.design.resources.detail_description
import org.opencairn.cairn.ui.design.resources.detail_distance
import org.opencairn.cairn.ui.design.resources.detail_elapsed_time
import org.opencairn.cairn.ui.design.resources.detail_elevation_gain
import org.opencairn.cairn.ui.design.resources.detail_elevation_loss
import org.opencairn.cairn.ui.design.resources.detail_export
import org.opencairn.cairn.ui.design.resources.detail_export_as
import org.opencairn.cairn.ui.design.resources.detail_full_screen
import org.opencairn.cairn.ui.design.resources.detail_gear
import org.opencairn.cairn.ui.design.resources.detail_gear_unset
import org.opencairn.cairn.ui.design.resources.detail_intensity
import org.opencairn.cairn.ui.design.resources.detail_map
import org.opencairn.cairn.ui.design.resources.detail_max_cadence
import org.opencairn.cairn.ui.design.resources.detail_max_elevation
import org.opencairn.cairn.ui.design.resources.detail_max_hr
import org.opencairn.cairn.ui.design.resources.detail_max_power
import org.opencairn.cairn.ui.design.resources.detail_max_speed
import org.opencairn.cairn.ui.design.resources.detail_moving_time
import org.opencairn.cairn.ui.design.resources.detail_normalized_power
import org.opencairn.cairn.ui.design.resources.detail_photos
import org.opencairn.cairn.ui.design.resources.detail_see_all
import org.opencairn.cairn.ui.design.resources.detail_sources
import org.opencairn.cairn.ui.design.resources.detail_streams
import org.opencairn.cairn.ui.design.resources.detail_temperature
import org.opencairn.cairn.ui.design.resources.detail_tss
import org.opencairn.cairn.ui.map.RouteMap

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityDetailScreen(
    viewModel: ActivityDetailViewModel,
    formatters: Formatters,
    dates: DateFormatters,
    units: Units,
    actions: ActivityDetailActions,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activity = state.activity.value
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    // The download link is short-lived: hand it to the system as soon as it arrives, once.
    val uriHandler = LocalUriHandler.current
    LaunchedEffect(state.export) {
        state.export?.let {
            uriHandler.openUri(it.url)
            viewModel.exportOpened()
        }
    }
    ActivityPage(
        activity,
        actions.onBack,
        scrollBehavior = scrollBehavior,
        // The server exports recorded data; an activity entered by hand has none.
        actions = { if (activity?.hasStream == true) ExportMenu(state.exporting, viewModel::export) },
    ) { padding ->
        if (activity == null) {
            if (state.error != null) StaleBanner(state.error, onRetry = viewModel::refresh) else LoadingBox()
        } else {
            DetailContent(viewModel, state, activity, formatters, dates, units, actions, padding)
        }
    }
}

@Composable
private fun ExportMenu(
    exporting: Boolean,
    onExport: (ExportFormat) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = !exporting) {
            if (exporting) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Default.FileDownload, contentDescription = stringResource(Res.string.detail_export))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ExportFormat.entries.forEach { format ->
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.detail_export_as, format.name)) },
                    onClick = {
                        open = false
                        onExport(format)
                    },
                )
            }
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun DetailContent(
    viewModel: ActivityDetailViewModel,
    state: ActivityDetailUiState,
    activity: Activity,
    formatters: Formatters,
    dates: DateFormatters,
    units: Units,
    actions: ActivityDetailActions,
    padding: androidx.compose.foundation.layout.PaddingValues,
) {
    Column(modifier = Modifier.padding(padding)) {
        if (state.error != null) StaleBanner(state.error, onRetry = viewModel::refresh)
        LazyColumn(
            contentPadding =
                androidx.compose.foundation.layout
                    .PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { Header(activity, dates) }
            if (activity.multisport != null) {
                item {
                    val legs by viewModel.legs.collectAsStateWithLifecycle()
                    MultisportLegs(activity, legs, formatters, actions.onOpenActivity)
                }
            }
            item { PrimaryStats(activity, formatters) }
            val stream = state.stream.value
            if (stream != null && stream.hasGps) {
                item {
                    SectionWithAction(Res.string.detail_map, Res.string.detail_full_screen, actions.onOpenMap)
                    Box(modifier = Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp))) {
                        RouteMap(stream, state.selectedIndex)
                    }
                }
            } else {
                activity.mapImageUrl?.let { url ->
                    item {
                        AsyncImage(
                            model = url,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(12.dp)),
                        )
                    }
                }
            }
            if (stream != null && stream.channels.isNotEmpty()) {
                item {
                    SectionWithAction(Res.string.detail_streams, Res.string.detail_see_all, actions.onOpenStreams)
                    CombinedStreamChart(
                        stream,
                        units,
                        state.selectedIndex,
                        viewModel::select,
                        hidden = state.hiddenChannels,
                        onToggle = viewModel::toggleChannel,
                    )
                }
            }
            item { SecondaryStats(activity, formatters) }
            insightSections(state.insights, activity.type.usesPace, formatters, dates, actions.onOpenActivity)
            val photos = state.attachments.value.orEmpty()
            if (photos.isNotEmpty()) {
                item {
                    SectionTitle(Res.string.detail_photos)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(photos, key = { it.id }) { p ->
                            AsyncImage(
                                model = p.thumbUrl ?: p.mediumUrl ?: p.originalUrl,
                                contentDescription = p.caption,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(120.dp).clip(RoundedCornerShape(8.dp)),
                            )
                        }
                    }
                }
            }
            val efforts = state.bestEfforts.value.orEmpty()
            if (efforts.isNotEmpty()) {
                item { SectionTitle(Res.string.detail_best_efforts) }
                items(efforts, key = { it.id }) { e -> BestEffortRow(e, formatters) }
            }
            if (activity.description.isNotBlank()) {
                item {
                    SectionTitle(Res.string.detail_description)
                    Text(activity.description, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (activity.sources.isNotEmpty()) {
                item {
                    SectionTitle(Res.string.detail_sources)
                    activity.sources.forEach { s ->
                        val primary = if (s.id == activity.primaryStreamSourceId) " · primary" else ""
                        val imported = s.importedAt?.let { " · ${dates.date(it)}" }.orEmpty()
                        Text(
                            "${s.provider} · ${s.status}$primary · ${s.externalId}$imported",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionWithAction(
    title: StringResource,
    action: StringResource,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onAction) { Text(stringResource(action)) }
    }
}

@Composable
private fun Header(
    a: Activity,
    dates: DateFormatters,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val subtype = listOf(a.discipline, a.customSubtype).filter { it.isNotBlank() }.joinToString(" · ")
        val line =
            listOf(
                subtype.ifBlank { a.type.label() },
                dates.dateTime(a.startTime),
                a.startPlace.ifBlank { a.timezone },
            ).filter { it.isNotBlank() }.joinToString(" · ")
        Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (a.isRace) AssistChip(onClick = {}, label = { Text(stringResource(Res.string.detail_badge_race)) })
            if (a.isVirtual) AssistChip(onClick = {}, label = { Text(stringResource(Res.string.detail_badge_virtual)) })
            if (a.isCommute) AssistChip(onClick = {}, label = { Text(stringResource(Res.string.detail_badge_commute)) })
            if (a.isEbike) AssistChip(onClick = {}, label = { Text(stringResource(Res.string.detail_badge_ebike)) })
        }
        val gear = a.gearName ?: if (a.gearUnset) stringResource(Res.string.detail_gear_unset) else null
        gear?.let {
            Text("${stringResource(Res.string.detail_gear)}: $it", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PrimaryStats(
    a: Activity,
    f: Formatters,
) {
    val s = a.summary
    val moving = a.moving.takeIf { it.inWholeSeconds > 0 } ?: a.elapsed
    val tiles =
        buildList {
            s.distance?.let { add(Res.string.detail_distance to f.distance(it)) }
            add(Res.string.detail_moving_time to f.duration(moving))
            s.avgSpeed?.let {
                if (a.type.usesPace) {
                    add(Res.string.detail_avg_pace to f.pace(it))
                } else {
                    add(Res.string.detail_avg_speed to f.speed(it))
                }
            }
            s.elevationGain?.let { add(Res.string.detail_elevation_gain to f.elevation(it)) }
        }
    // Two tiles per row keeps the values on one line on phones.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (label, value) -> StatTile(stringResource(label), value, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SecondaryStats(
    a: Activity,
    f: Formatters,
) {
    val s = a.summary
    val rows =
        buildList {
            add(Res.string.detail_elapsed_time to f.duration(a.elapsed))
            s.maxSpeed?.let { add(Res.string.detail_max_speed to if (a.type.usesPace) f.pace(it) else f.speed(it)) }
            s.avgHeartRate?.let { add(Res.string.detail_avg_hr to "$it bpm") }
            s.maxHeartRate?.let { add(Res.string.detail_max_hr to "$it bpm") }
            s.avgPower?.let { add(Res.string.detail_avg_power to "$it W") }
            s.maxPower?.let { add(Res.string.detail_max_power to "$it W") }
            s.normalizedPower?.let { add(Res.string.detail_normalized_power to "$it W") }
            s.avgCadence?.let { add(Res.string.detail_avg_cadence to "$it rpm") }
            s.maxCadence?.let { add(Res.string.detail_max_cadence to "$it rpm") }
            s.calories?.let { add(Res.string.detail_calories to "$it kcal") }
            s.elevationLoss?.let { add(Res.string.detail_elevation_loss to f.elevation(it)) }
            s.maxElevation?.let { add(Res.string.detail_max_elevation to f.elevation(it)) }
            s.tss?.let { add(Res.string.detail_tss to it.toInt().toString()) }
            s.intensityFactor?.let { add(Res.string.detail_intensity to "${(it * 100).toInt()} %") }
            s.avgTemperatureC?.let { add(Res.string.detail_temperature to f.temperature(it)) }
        }
    Column {
        rows.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { (label, value) -> StatRow(stringResource(label), value, Modifier.weight(1f)) }
                if (pair.size == 1) {
                    androidx.compose.foundation.layout
                        .Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BestEffortRow(
    e: BestEffort,
    f: Formatters,
) {
    val window = f.effortWindow(e.windowKind, e.windowValue)
    val value = f.effortValue(e.metric, e.achievedValue)
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "${e.metric.name.lowercase().replace('_', ' ')} · $window",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        HorizontalDivider()
    }
}
