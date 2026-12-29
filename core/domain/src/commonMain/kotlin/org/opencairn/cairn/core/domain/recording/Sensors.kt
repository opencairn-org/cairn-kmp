package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.LocationFix

/** What a Bluetooth sensor can tell the recorder. */
enum class SensorKind { HEART_RATE, CADENCE, POWER }

private const val BYTE = 0xFF
private const val U16 = 0xFFFF
private const val BITS = 8

private fun ByteArray.u8(at: Int): Int? = getOrNull(at)?.let { it.toInt() and BYTE }

private fun ByteArray.u16(at: Int): Int? {
    val low = u8(at) ?: return null
    val high = u8(at + 1) ?: return null
    return low or (high shl BITS)
}

/** Heart Rate Measurement (0x2A37): beats per minute, in one byte or two. */
fun parseHeartRate(data: ByteArray): Int? {
    val flags = data.u8(0) ?: return null
    val wide = flags and 1 != 0
    val bpm = if (wide) data.u16(1) else data.u8(1)
    return bpm?.takeIf { it in 1..MAX_HEART_RATE }
}

/** RSC Measurement (0x2A53): the cadence of a foot pod, per minute. */
fun parseRunningCadence(data: ByteArray): Int? = data.u8(RSC_CADENCE_AT)?.takeIf { data.size > RSC_CADENCE_AT }

/** Cycling Power Measurement (0x2A63): the power in watts; a negative one counts as none. */
fun parsePower(data: ByteArray): Int? {
    val raw = data.u16(POWER_AT) ?: return null
    val watts = if (raw > Short.MAX_VALUE) raw - (U16 + 1) else raw
    return watts.coerceAtLeast(0)
}

/** The crank's turns so far and when the last one ended (1/1024 s), as a sensor counts them. */
data class CrankCount(
    val turns: Int,
    val time1024: Int,
)

/** CSC Measurement (0x2A5B): the crank part, null for a sensor that only counts the wheel. */
fun parseCscCrank(data: ByteArray): CrankCount? {
    val flags = data.u8(0) ?: return null
    if (flags and CSC_CRANK == 0) return null
    val at = 1 + if (flags and CSC_WHEEL != 0) CSC_WHEEL_BYTES else 0
    return crankAt(data, at)
}

/** Cycling Power Measurement (0x2A63): the crank part, which many power meters send along. */
fun parsePowerCrank(data: ByteArray): CrankCount? {
    val flags = data.u16(0) ?: return null
    if (flags and POWER_CRANK == 0) return null
    var at = POWER_AT + 2
    if (flags and POWER_BALANCE != 0) at += 1
    if (flags and POWER_TORQUE != 0) at += 2
    if (flags and POWER_WHEEL != 0) at += POWER_WHEEL_BYTES
    return crankAt(data, at)
}

private fun crankAt(
    data: ByteArray,
    at: Int,
): CrankCount? {
    val turns = data.u16(at) ?: return null
    val time = data.u16(at + 2) ?: return null
    return CrankCount(turns, time)
}

/** Turns the crank's counts into turns per minute. Both counters wrap around at 65 536. */
class CrankCadence {
    private var last: CrankCount? = null
    private var unchanged = 0

    /** The cadence after [count]; null while it cannot be told (first count, or no news yet). */
    fun feed(count: CrankCount): Int? {
        val before = last
        last = count
        if (before == null) return null
        val time = (count.time1024 - before.time1024) and U16
        if (time == 0) {
            // The same count again: the crank stands still once that went on for a while.
            unchanged++
            return if (unchanged >= STILL_AFTER) 0 else null
        }
        unchanged = 0
        val turns = (count.turns - before.turns) and U16
        return (turns * PER_MINUTE_1024 / time).takeIf { it <= MAX_CADENCE }
    }
}

/**
 * The values the sensors sent, kept for a while: position fixes may arrive long after they were
 * taken (the device hands them over in batches), and each gets the values of its own moment.
 * Not safe for several threads; the caller sees to that.
 */
class SensorLog {
    private class Entry(
        val timeMs: Long,
        val value: Int,
    )

    private val values = SensorKind.entries.associateWith { ArrayDeque<Entry>() }

    fun add(
        kind: SensorKind,
        timeMs: Long,
        value: Int,
    ) {
        val entries = values.getValue(kind)
        entries.addLast(Entry(timeMs, value))
        while (entries.first().timeMs < timeMs - KEEP_MS) entries.removeFirst()
    }

    /** The value of [kind] at [timeMs]: the last one sent before it, unless that is too old. */
    fun at(
        kind: SensorKind,
        timeMs: Long,
    ): Int? {
        val entry = values.getValue(kind).lastOrNull { it.timeMs <= timeMs + SLACK_MS } ?: return null
        return entry.value.takeIf { timeMs - entry.timeMs <= MAX_AGE_MS }
    }

    fun stamp(fix: LocationFix): LocationFix =
        fix.copy(
            heartRate = at(SensorKind.HEART_RATE, fix.timeMs),
            cadence = at(SensorKind.CADENCE, fix.timeMs),
            powerW = at(SensorKind.POWER, fix.timeMs),
        )

    fun clear() = values.values.forEach { it.clear() }
}

private const val MAX_HEART_RATE = 250
private const val MAX_CADENCE = 250
private const val RSC_CADENCE_AT = 3
private const val POWER_AT = 2
private const val CSC_WHEEL = 0x01
private const val CSC_CRANK = 0x02
private const val CSC_WHEEL_BYTES = 6
private const val POWER_BALANCE = 0x01
private const val POWER_TORQUE = 0x04
private const val POWER_WHEEL = 0x10
private const val POWER_CRANK = 0x20
private const val POWER_WHEEL_BYTES = 6
private const val PER_MINUTE_1024 = 60 * 1024
private const val STILL_AFTER = 3
private const val KEEP_MS = 10 * 60 * 1000L
private const val MAX_AGE_MS = 5_000L
private const val SLACK_MS = 500L
