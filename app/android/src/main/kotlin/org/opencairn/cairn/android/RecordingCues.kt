package org.opencairn.cairn.android

import android.content.Context
import android.media.AudioAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import org.opencairn.cairn.R
import org.opencairn.cairn.core.common.logger
import org.opencairn.cairn.core.domain.model.CUE_KILOMETRE_M
import org.opencairn.cairn.core.domain.model.CUE_MILE_M
import org.opencairn.cairn.core.domain.model.RecordingCue
import org.opencairn.cairn.core.domain.model.RecordingSettings

/**
 * Tells the user about a covered kilometre or mile: spoken by the system's speech engine, or by
 * a vibration. The speech engine is started with the first spoken cue and let go with the
 * recording. Main thread only.
 */
internal class RecordingCues(
    private val context: Context,
) {
    private val log = logger("recorder")
    private var speech: TextToSpeech? = null
    private var ready = false

    fun announce(
        cue: RecordingCue,
        voice: Boolean,
    ) {
        if (voice) speak(text(cue)) else vibrate()
    }

    fun release() {
        speech?.shutdown()
        speech = null
        ready = false
    }

    private fun speak(text: String) {
        val engine = speech
        when {
            engine != null && ready -> {
                engine.speak(text, TextToSpeech.QUEUE_ADD, null, UTTERANCE)
            }

            // Still starting: this cue is said by the vibration.
            engine != null -> {
                vibrate()
            }

            else -> {
                speech =
                    TextToSpeech(context) { status ->
                        ready = status == TextToSpeech.SUCCESS
                        if (ready) start(text) else failed()
                    }
            }
        }
    }

    private fun start(text: String) {
        val engine = speech ?: return
        // Like the voice of a navigation app: over the music, which is turned down for it.
        engine.setAudioAttributes(
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        engine.speak(text, TextToSpeech.QUEUE_ADD, null, UTTERANCE)
    }

    private fun failed() {
        log.w { "this device has no speech engine; cues vibrate instead" }
        release()
        vibrate()
    }

    private fun vibrate() {
        context
            .getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createWaveform(PATTERN, NO_REPEAT))
    }

    /** "3 kilometres. Time 15 minutes 20 seconds. Last one 5 minutes 2 seconds." */
    private fun text(cue: RecordingCue): String {
        val unit = if (cue.intervalM == CUE_MILE_M) R.plurals.cue_miles else R.plurals.cue_kilometres
        val covered = context.resources.getQuantityString(unit, cue.count, cue.count)
        val split = cue.splitMs
        return if (split == null) {
            context.getString(R.string.cue_text, covered, spoken(cue.timerMs))
        } else {
            context.getString(R.string.cue_text_split, covered, spoken(cue.timerMs), spoken(split))
        }
    }

    private fun spoken(ms: Long): String {
        val total = ms / MS_PER_SECOND
        val parts =
            listOf(
                R.plurals.cue_hours to (total / SECONDS_PER_HOUR).toInt(),
                R.plurals.cue_minutes to (total % SECONDS_PER_HOUR / SECONDS_PER_MINUTE).toInt(),
                R.plurals.cue_seconds to (total % SECONDS_PER_MINUTE).toInt(),
            )
        return parts
            .filter { (_, n) -> n > 0 }
            .joinToString(" ") { (unit, n) -> context.resources.getQuantityString(unit, n, n) }
            .ifEmpty { context.resources.getQuantityString(R.plurals.cue_seconds, 0, 0) }
    }

    private companion object {
        const val UTTERANCE = "cue"
        const val NO_REPEAT = -1
        const val MS_PER_SECOND = 1000L
        const val SECONDS_PER_HOUR = 3600L
        const val SECONDS_PER_MINUTE = 60L
        val PATTERN = longArrayOf(0, 300, 150, 300)
    }
}
