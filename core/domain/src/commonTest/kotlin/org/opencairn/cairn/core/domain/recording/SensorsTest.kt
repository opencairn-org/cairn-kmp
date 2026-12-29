package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.LocationFix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SensorsTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun heartRateInOneByteOrTwo() {
        assertEquals(142, parseHeartRate(bytes(0x00, 142)))
        assertEquals(142, parseHeartRate(bytes(0x16, 142, 0x01, 0x02)))
        assertEquals(200, parseHeartRate(bytes(0x01, 200, 0x00)))
        assertNull(parseHeartRate(bytes(0x00, 0)))
        assertNull(parseHeartRate(bytes(0x01, 200)))
        assertNull(parseHeartRate(ByteArray(0)))
    }

    @Test
    fun powerIsSignedAndNeverBelowZero() {
        assertEquals(250, parsePower(bytes(0x00, 0x00, 250, 0x00)))
        assertEquals(1000, parsePower(bytes(0x00, 0x00, 0xE8, 0x03)))
        assertEquals(0, parsePower(bytes(0x00, 0x00, 0xFF, 0xFF)))
        assertNull(parsePower(bytes(0x00, 0x00, 250)))
    }

    @Test
    fun runningCadenceIsTheFourthByte() {
        assertEquals(88, parseRunningCadence(bytes(0x00, 0x10, 0x03, 88)))
        assertNull(parseRunningCadence(bytes(0x00, 0x10, 0x03)))
    }

    @Test
    fun theCrankIsFoundBehindWhatComesBeforeIt() {
        // Wheel and crank: the crank follows six bytes of wheel.
        assertEquals(CrankCount(10, 2048), parseCscCrank(bytes(0x03, 1, 0, 0, 0, 5, 0, 10, 0, 0x00, 0x08)))
        assertEquals(CrankCount(10, 2048), parseCscCrank(bytes(0x02, 10, 0, 0x00, 0x08)))
        assertNull(parseCscCrank(bytes(0x01, 1, 0, 0, 0, 5, 0)))
        // Power with pedal balance and crank.
        assertEquals(CrankCount(7, 1024), parsePowerCrank(bytes(0x21, 0x00, 200, 0, 50, 7, 0, 0x00, 0x04)))
        assertNull(parsePowerCrank(bytes(0x00, 0x00, 200, 0)))
    }

    @Test
    fun cadenceFromTheCranksCounts() {
        val cadence = CrankCadence()
        assertNull(cadence.feed(CrankCount(100, 1000)))
        // Three turns in two seconds.
        assertEquals(90, cadence.feed(CrankCount(103, 1000 + 2048)))
        // Both counters wrap around.
        val wrapped = CrankCadence()
        wrapped.feed(CrankCount(65_535, 65_000))
        assertEquals(60, wrapped.feed(CrankCount(0, (65_000 + 1024) and 0xFFFF)))
    }

    @Test
    fun aCrankThatStandsStillReadsZeroAfterAWhile() {
        val cadence = CrankCadence()
        val count = CrankCount(5, 500)
        cadence.feed(count)
        assertNull(cadence.feed(count))
        assertNull(cadence.feed(count))
        assertEquals(0, cadence.feed(count))
    }

    @Test
    fun aFixGetsTheValuesOfItsOwnMoment() {
        val log = SensorLog()
        log.add(SensorKind.HEART_RATE, 10_000, 120)
        log.add(SensorKind.HEART_RATE, 20_000, 150)
        log.add(SensorKind.POWER, 20_000, 210)
        val early = log.stamp(LocationFix(11_000, 0.0, 0.0))
        assertEquals(120, early.heartRate)
        assertNull(early.powerW)
        val late = log.stamp(LocationFix(20_200, 0.0, 0.0))
        assertEquals(150, late.heartRate)
        assertEquals(210, late.powerW)
        assertNull(late.cadence)
    }

    @Test
    fun aValueThatIsTooOldIsNotUsed() {
        val log = SensorLog()
        log.add(SensorKind.HEART_RATE, 10_000, 120)
        assertNull(log.stamp(LocationFix(16_000, 0.0, 0.0)).heartRate)
        assertNull(log.stamp(LocationFix(5_000, 0.0, 0.0)).heartRate)
    }
}
