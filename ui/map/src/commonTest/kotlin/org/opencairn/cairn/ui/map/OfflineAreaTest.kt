package org.opencairn.cairn.ui.map

import org.opencairn.cairn.core.domain.model.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfflineAreaTest {
    @Test
    fun theSavedAreaIsASquareOfThirtyKilometresAroundTheUser() {
        val (west, south, east, north) = areaAround(GeoPoint(48.0, 11.0))
        assertEquals(48.0, (south + north) / 2, 1e-9)
        assertEquals(11.0, (west + east) / 2, 1e-9)
        // 30 km north to south; as many kilometres east to west, which is more degrees up here.
        assertEquals(30.0, (north - south) * 111.195, 0.01)
        assertEquals(30.0, (east - west) * 111.195 * kotlin.math.cos(48.0 * kotlin.math.PI / 180.0), 0.01)
        assertTrue(east - west > north - south)
    }

    @Test
    fun nearThePoleTheAreaStaysFinite() {
        val (west, _, east, _) = areaAround(GeoPoint(89.99, 0.0))
        assertTrue(east - west < 10.0)
    }
}
