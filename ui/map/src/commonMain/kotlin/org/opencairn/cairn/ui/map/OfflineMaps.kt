package org.opencairn.cairn.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.map.DefaultMapRuntime
import org.maplibre.compose.offline.DownloadProgress
import org.maplibre.compose.offline.DownloadStatus
import org.maplibre.compose.offline.OfflinePack
import org.maplibre.compose.offline.OfflinePackDefinition
import org.maplibre.compose.offline.OfflineStorage
import org.maplibre.compose.offline.OfflineStorageState
import org.maplibre.compose.offline.offlineStorage
import org.maplibre.spatialk.geojson.BoundingBox
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.offline_map_area
import org.opencairn.cairn.ui.design.resources.offline_map_complete
import org.opencairn.cairn.ui.design.resources.offline_map_delete
import org.opencairn.cairn.ui.design.resources.offline_map_download
import org.opencairn.cairn.ui.design.resources.offline_map_failed
import org.opencairn.cairn.ui.design.resources.offline_map_hint
import org.opencairn.cairn.ui.design.resources.offline_map_progress
import org.opencairn.cairn.ui.design.resources.offline_map_title
import kotlin.math.PI
import kotlin.math.cos

/** Half the side of the square that is saved around the user, and the zooms the style has tiles for. */
private const val HALF_SIDE_KM = 15.0
private const val KM_PER_DEGREE = 111.195
private const val MAX_TILE_ZOOM = 14.0
private const val PERCENT = 100
private const val DEGREES_TO_RADIANS = PI / 180.0

/** The square of 30 km around [center], as west, south, east, north. */
internal fun areaAround(center: GeoPoint): List<Double> {
    val dLat = HALF_SIDE_KM / KM_PER_DEGREE
    // A degree of longitude shrinks towards the poles.
    val dLon = dLat / cos(center.latitude * DEGREES_TO_RADIANS).coerceAtLeast(MIN_COS)
    return listOf(center.longitude - dLon, center.latitude - dLat, center.longitude + dLon, center.latitude + dLat)
}

private const val MIN_COS = 0.1

/**
 * Saves the map around [here] on the device, so that the record screen has a map without a
 * connection, and lists what is saved. The map library keeps the tiles; nothing of it is in
 * the app's own database.
 */
@Composable
fun OfflineMaps(
    here: GeoPoint?,
    modifier: Modifier = Modifier,
) {
    val storage = remember { runCatching { DefaultMapRuntime.instance.offlineStorage }.getOrNull() }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.offline_map_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(Res.string.offline_map_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (storage == null) {
            Text(stringResource(Res.string.offline_map_failed), style = MaterialTheme.typography.bodySmall)
        } else {
            Areas(storage, here)
        }
    }
}

@Composable
private fun Areas(
    storage: OfflineStorage,
    here: GeoPoint?,
) {
    val state by storage.state.collectAsState()
    val scope = rememberCoroutineScope()
    val pixelRatio = LocalDensity.current.density
    val packs = (state as? OfflineStorageState.Ready)?.packs.orEmpty().toList()
    if (state is OfflineStorageState.Failed) {
        Text(stringResource(Res.string.offline_map_failed), style = MaterialTheme.typography.bodySmall)
    }
    packs.forEachIndexed { index, pack ->
        Area(index + 1, pack, onDelete = { scope.launch { runCatching { storage.delete(pack) } } })
    }
    OutlinedButton(
        enabled = here != null && state is OfflineStorageState.Ready,
        onClick = {
            val center = here ?: return@OutlinedButton
            scope.launch {
                runCatching {
                    val (west, south, east, north) = areaAround(center)
                    val area =
                        OfflinePackDefinition.TilePyramid(
                            styleUrl = MAP_STYLE_URL,
                            bounds = BoundingBox(west, south, east, north),
                            pixelRatio = pixelRatio,
                            minZoom = 0.0,
                            maxZoom = MAX_TILE_ZOOM,
                        )
                    storage.resume(storage.create(area))
                }
            }
        },
    ) { Text(stringResource(Res.string.offline_map_download)) }
}

@Composable
private fun Area(
    number: Int,
    pack: OfflinePack,
    onDelete: () -> Unit,
) {
    val progress by pack.downloadProgress.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(Res.string.offline_map_area, number) + " · " + progressText(progress),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDelete) { Text(stringResource(Res.string.offline_map_delete)) }
    }
}

@Composable
private fun progressText(progress: DownloadProgress): String {
    val healthy = progress as? DownloadProgress.Healthy
    return when {
        healthy == null -> {
            stringResource(Res.string.offline_map_progress, 0)
        }

        healthy.status is DownloadStatus.Complete -> {
            stringResource(Res.string.offline_map_complete)
        }

        healthy.requiredResourceCount <= 0 -> {
            stringResource(Res.string.offline_map_progress, 0)
        }

        else -> {
            val percent = healthy.completedResourceCount * PERCENT / healthy.requiredResourceCount
            stringResource(Res.string.offline_map_progress, percent.toInt().coerceIn(0, PERCENT))
        }
    }
}
