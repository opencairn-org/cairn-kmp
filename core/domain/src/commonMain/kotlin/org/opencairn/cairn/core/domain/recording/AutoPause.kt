package org.opencairn.cairn.core.domain.recording

import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.LocationFix

enum class AutoPauseSignal { PAUSE, RESUME }

/**
 * Decides from the fixes when the user stands still and when they move again. It pauses only
 * after a few seconds without movement, and resumes only on clear movement, so a traffic light
 * stops the timer and the noise of a position at rest does not start it.
 *
 * Holds no clock: the times are those of the fixes, so it works the same on a batch that
 * arrives late.
 */
class AutoPauseDetector {
    private var stillSinceMs: Long? = null
    private var moving = 0
    private var last: LocationFix? = null

    /** Forgets what it saw; call when the timer was stopped or started by hand. */
    fun reset() {
        stillSinceMs = null
        moving = 0
    }

    /** Takes a fix while the timer runs ([paused] false) or is stopped by this detector. */
    fun feed(
        fix: LocationFix,
        sport: ActivityType,
        paused: Boolean,
    ): AutoPauseSignal? {
        val speed = speedOf(fix) ?: return null
        val limit = if (sport == ActivityType.RIDE) RIDE_LIMIT_MPS else LIMIT_MPS
        return if (paused) resumeAt(speed, limit) else pauseAt(fix, speed, limit)
    }

    private fun pauseAt(
        fix: LocationFix,
        speed: Double,
        limit: Double,
    ): AutoPauseSignal? {
        if (speed >= limit) {
            stillSinceMs = null
            return null
        }
        val since = stillSinceMs ?: fix.timeMs.also { stillSinceMs = it }
        if (fix.timeMs - since < STILL_MS) return null
        reset()
        return AutoPauseSignal.PAUSE
    }

    private fun resumeAt(
        speed: Double,
        limit: Double,
    ): AutoPauseSignal? {
        if (speed < limit * RESUME_FACTOR) {
            moving = 0
            return null
        }
        if (++moving < MOVING_FIXES) return null
        reset()
        return AutoPauseSignal.RESUME
    }

    /** The device's own speed where it has one, else worked out from the fix before. Null when unknown. */
    private fun speedOf(fix: LocationFix): Double? {
        if (fix.approximate || (fix.accuracyM ?: 0.0) > MAX_ACCURACY_M) return null
        val before = last
        last = fix
        return fix.speedMps ?: before?.let { between(it, fix) }
    }

    private fun between(
        before: LocationFix,
        fix: LocationFix,
    ): Double? {
        val seconds = (fix.timeMs - before.timeMs) / MS_PER_SECOND
        if (seconds <= 0) return null
        return haversineMeters(before.latitude, before.longitude, fix.latitude, fix.longitude) / seconds
    }

    private companion object {
        /** Slower than a slow walk: standing, with the noise of the position. */
        const val LIMIT_MPS = 0.4

        /** A bike rolls on for a while; below walking pace it is being stopped or pushed. */
        const val RIDE_LIMIT_MPS = 1.0
        const val RESUME_FACTOR = 1.5
        const val STILL_MS = 5_000L
        const val MOVING_FIXES = 2
        const val MAX_ACCURACY_M = 50.0
        const val MS_PER_SECOND = 1000.0
    }
}
