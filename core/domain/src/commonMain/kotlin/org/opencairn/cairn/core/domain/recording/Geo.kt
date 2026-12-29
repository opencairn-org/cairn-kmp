package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.LocationFix
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_M = 6_371_000.0
private const val DEG_TO_RAD = kotlin.math.PI / 180.0

/** Great-circle distance in metres. */
fun haversineMeters(
    lat1: Double,
    lon1: Double,
    lat2: Double,
    lon2: Double,
): Double {
    val dLat = (lat2 - lat1) * DEG_TO_RAD
    val dLon = (lon2 - lon1) * DEG_TO_RAD
    val a = sin(dLat / 2).pow(2) + cos(lat1 * DEG_TO_RAD) * cos(lat2 * DEG_TO_RAD) * sin(dLon / 2).pow(2)
    return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

/** A satellite fix older than this no longer says where the device is. */
private const val STALE_FIX_MS = 30_000L

/**
 * The fix to show after [fix] arrived: an approximate one replaces what the satellites said only
 * once that has gone stale.
 */
fun newerFix(
    known: LocationFix?,
    fix: LocationFix,
): LocationFix {
    val satellites = known?.takeUnless { it.approximate } ?: return fix
    val stale = fix.timeMs - satellites.timeMs > STALE_FIX_MS
    return if (fix.approximate && !stale) satellites else fix
}
