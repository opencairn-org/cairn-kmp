package org.opencairn.cairn.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.launch
import org.opencairn.cairn.R
import org.opencairn.cairn.core.common.logger
import org.opencairn.cairn.core.domain.repository.TrackingMode

/**
 * Keeps the app alive, and allowed to use the position, while an activity is recorded with the
 * display off. It does no work itself: the recorder lives in the app's graph. Its notification
 * is fixed text, so showing it costs nothing while recording.
 */
class RecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val app = application as CairnApplication
        if (!enterForeground(paused = app.recorderPlatform.mode == TrackingMode.IDLE)) {
            // The recording is picked up again when the app is opened.
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent == null) {
            // Android restarted the service after ending the app: go on only with a recording.
            app.scope.launch {
                app.graph.recorder.restore()
                if (app.graph.recorder.live.value == null) stopSelf()
            }
        }
        return START_STICKY
    }

    /** False when Android does not let the service run in the foreground right now. */
    private fun enterForeground(paused: Boolean): Boolean {
        val q = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val type = if (q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(paused), type)
            true
        } catch (e: SecurityException) {
            // The permission to use the position was taken away.
            logger("recorder").w(e) { "the recording service may not use the position" }
            false
        } catch (e: IllegalStateException) {
            // Restarted while the app is not on screen.
            logger("recorder").w(e) { "the recording service may not run in the foreground" }
            false
        }
    }

    private fun notification(paused: Boolean): Notification {
        val channel =
            NotificationChannel(CHANNEL, getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat
            .Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(getString(if (paused) R.string.recording_paused else R.string.recording_running))
            .setContentText(getString(R.string.recording_open))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private companion object {
        const val CHANNEL = "recording"
        const val NOTIFICATION_ID = 1
    }
}
