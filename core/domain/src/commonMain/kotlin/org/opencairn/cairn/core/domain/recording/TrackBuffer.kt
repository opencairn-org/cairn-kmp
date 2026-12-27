package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.GeoPoint

/**
 * The track as the map draws it: at most [capacity] points however long the recording gets.
 * When full, every second point is dropped and only every second new point is taken from then
 * on, and so forth; the newest point is always part of [points].
 */
class TrackBuffer(
    private val capacity: Int = 512,
) {
    private val kept = ArrayList<GeoPoint>()
    private var stride = 1
    private var seen = 0L
    private var newest: GeoPoint? = null

    init {
        require(capacity >= 2) { "capacity must be at least 2" }
    }

    fun add(point: GeoPoint) {
        newest = point
        if (seen++ % stride != 0L) return
        kept += point
        if (kept.size > capacity) {
            val thinned = kept.filterIndexed { i, _ -> i % 2 == 0 }
            kept.clear()
            kept += thinned
            stride *= 2
        }
    }

    fun points(): List<GeoPoint> {
        val last = newest ?: return emptyList()
        return if (kept.lastOrNull() == last) kept.toList() else kept + last
    }

    fun clear() {
        kept.clear()
        stride = 1
        seen = 0
        newest = null
    }
}
