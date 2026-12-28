package org.opencairn.cairn.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.UiComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.RenderOptions
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import org.opencairn.cairn.core.domain.model.GeoPoint
import org.opencairn.cairn.ui.design.theme.CairnColors

private val NO_PROPERTIES = JsonObject(emptyMap())

/** Enough for a dot that moves every few seconds; the map is the costliest thing on the screen. */
private const val LIVE_MAP_FPS = 15
private const val LIVE_MAP_ZOOM = 15.0

/**
 * The track of a recording in progress, with a dot at the last point that the map stays centred
 * on. Built to cost little: the camera jumps instead of gliding (no frames in between), the
 * frame rate is capped, and it only redraws when [track] changes. Leave it out of the
 * composition to stop it altogether. Before the track has a point, the dot is at [position].
 */
@Composable
@UiComposable
fun LiveTrackMap(
    track: List<GeoPoint>,
    modifier: Modifier = Modifier,
    position: GeoPoint? = null,
) {
    val positions = remember(track) { track.map { Position(it.longitude, it.latitude) } }
    val here = positions.lastOrNull() ?: position?.let { Position(it.longitude, it.latitude) }
    val state =
        rememberMapState(baseStyle = BaseStyle.Uri(MAP_STYLE_URL)) {
            if (positions.size >= 2) {
                val line = rememberGeoJsonSource(GeoJsonData.Features(Feature(LineString(positions), NO_PROPERTIES)))
                LineLayer(
                    id = "live-track-casing",
                    source = line,
                    color = const(CairnColors.zinc950),
                    width = const(7.dp),
                    cap = const(LineCap.Round),
                    join = const(LineJoin.Round),
                )
                LineLayer(
                    id = "live-track",
                    source = line,
                    color = const(CairnColors.teal400),
                    width = const(4.dp),
                    cap = const(LineCap.Round),
                    join = const(LineJoin.Round),
                )
            }
            if (here != null) {
                val dot = rememberGeoJsonSource(GeoJsonData.Features(Feature(Point(here), NO_PROPERTIES)))
                CircleLayer(
                    id = "live-position",
                    source = dot,
                    color = const(CairnColors.teal400),
                    radius = const(7.dp),
                    strokeColor = const(Color.White),
                    strokeWidth = const(3.dp),
                )
            }
        }
    val renderOptions = remember { RenderOptions(RenderOptions.Standard) { maximumFps = LIVE_MAP_FPS } }
    LaunchedEffect(here) {
        if (here != null) {
            // The first point sets the zoom; after that the user's own zoom is kept.
            val zoom = state.cameraPosition.zoom.takeIf { it >= 2.0 } ?: LIVE_MAP_ZOOM
            state.setCameraPosition(CameraPosition(center = here, zoom = zoom))
        }
    }
    MaplibreMap(modifier = modifier, state = state, renderOptions = renderOptions)
}
