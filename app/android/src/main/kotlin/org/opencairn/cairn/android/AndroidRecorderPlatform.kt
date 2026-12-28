package org.opencairn.cairn.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.opencairn.cairn.R
import org.opencairn.cairn.core.common.logger
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.repository.RecorderPlatform
import org.opencairn.cairn.core.domain.repository.RecorderReadiness
import org.opencairn.cairn.core.domain.repository.TrackingMode
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * Recording on Android: the satellite position straight from the system (no Google Play
 * services), and [RecordingService] to keep the app alive while the display is off.
 *
 * The satellites can take a minute to find, and indoors they are not found at all. While the
 * recording is on screen and they are silent, the system's position from networks around the
 * device is shown instead. It is marked approximate, so it never becomes part of the track.
 *
 * Battery: the position source runs only while the timer runs. While no screen shows the
 * recording, the system is asked to collect fixes and hand them over in batches, so the
 * processor can sleep in between; no wake lock is held unless the user asks for one.
 */
class AndroidRecorderPlatform(
    private val app: Application,
) : RecorderPlatform {
    private val log = logger("recorder")
    private val main = Handler(Looper.getMainLooper())
    private val fixThread = Executors.newSingleThreadExecutor { Thread(it, "cairn-fixes") }
    private val locations = app.getSystemService(LocationManager::class.java)
    private val wakeLock by lazy {
        app
            .getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cairn:recording")
            .apply { setReferenceCounted(false) }
    }

    /** Main thread only: what the device was last told to do. */
    private var applied = TrackingMode.OFF to false
    private var serviceShowsPaused: Boolean? = null

    /** What the recorder wants at the moment; the service reads it for its notification. */
    @Volatile
    var mode = TrackingMode.OFF
        private set

    /** Set by the activity on screen: asks the user and reports whether the position may be used. */
    @Volatile
    var permissionRequest: ((onResult: (Boolean) -> Unit) -> Unit)? = null

    @Volatile
    override var onFixes: (suspend (List<LocationFix>) -> Unit)? = null

    override val supported: Boolean =
        locations != null && app.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)

    override val online: Flow<Unit> =
        callbackFlow {
            val connectivity = app.getSystemService(ConnectivityManager::class.java)
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        trySend(Unit)
                    }
                }
            connectivity.registerDefaultNetworkCallback(callback)
            awaitClose { connectivity.unregisterNetworkCallback(callback) }
        }

    private val listener =
        object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) = satellites(listOf(location))

            override fun onLocationChanged(locations: List<Location>) = satellites(locations)
        }

    private val approximateListener =
        object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) = deliver(listOf(location), approximate = true)

            override fun onLocationChanged(locations: List<Location>) = deliver(locations, approximate = true)
        }

    /** Main thread only. */
    private var approximateOn = false
    private var assistanceAsked = false

    /** When the satellites last gave a position, on the clock of [SystemClock.elapsedRealtime]. */
    @Volatile
    private var satellitesAtMs = NEVER

    private fun satellites(batch: List<Location>) {
        satellitesAtMs = SystemClock.elapsedRealtime()
        deliver(batch, approximate = false)
        main.post { if (approximateOn) setApproximate(false) }
    }

    /**
     * Runs on [fixThread]. The system keeps the device awake until this returns, so it only
     * returns once the recorder has the fixes (and, for a batch, has stored them).
     */
    private fun deliver(
        batch: List<Location>,
        approximate: Boolean,
    ) {
        val sink = onFixes ?: return
        val fixes = batch.map { it.toFix(approximate) }.sortedBy { it.timeMs }
        runBlocking { sink(fixes) }
    }

    /** The fix's own age decides its time: a batch arrives long after its fixes were taken. */
    private fun Location.toFix(approximate: Boolean): LocationFix {
        val ageMs = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / NANOS_PER_MS
        return LocationFix(
            timeMs = System.currentTimeMillis() - ageMs,
            latitude = latitude,
            longitude = longitude,
            altitudeM =
                when {
                    LocationCompat.hasMslAltitude(this) -> LocationCompat.getMslAltitudeMeters(this)
                    hasAltitude() -> altitude
                    else -> null
                },
            speedMps = if (hasSpeed()) speed.toDouble() else null,
            accuracyM = if (hasAccuracy()) accuracy.toDouble() else null,
            approximate = approximate,
        )
    }

    override fun readiness(): RecorderReadiness =
        when {
            !hasPermission() -> RecorderReadiness.NO_PERMISSION
            locations == null || !LocationManagerCompat.isLocationEnabled(locations) -> RecorderReadiness.LOCATION_OFF
            else -> RecorderReadiness.READY
        }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    override suspend fun requestPermission(): Boolean {
        if (hasPermission()) return true
        val ask = permissionRequest ?: return false
        val answer = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) { ask { answer.complete(it) } }
        return answer.await() && hasPermission()
    }

    override fun openSettings() {
        val intent =
            if (hasPermission()) {
                Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))
            }
        startFromApp(intent)
    }

    override fun setTracking(
        mode: TrackingMode,
        keepCpuAwake: Boolean,
    ) {
        this.mode = mode
        main.post { apply(mode, keepCpuAwake) }
    }

    private fun apply(
        mode: TrackingMode,
        keepCpuAwake: Boolean,
    ) {
        if (applied == mode to keepCpuAwake) return
        applied = mode to keepCpuAwake
        val service = Intent(app, RecordingService::class.java)
        if (mode == TrackingMode.OFF) {
            locations?.removeUpdates(listener)
            app.stopService(service)
            serviceShowsPaused = null
        } else {
            // Started (or told to redraw its notification) only when that changes: both happen
            // while the user is in the app, which is the only time Android allows it.
            val paused = mode == TrackingMode.IDLE
            if (serviceShowsPaused != paused) {
                serviceShowsPaused = paused
                startService(service)
            }
            if (paused) {
                locations?.removeUpdates(listener)
            } else {
                // With the processor kept awake there is nothing to gain from batches.
                requestFixes(batched = mode == TrackingMode.BATCHED && !keepCpuAwake)
            }
        }
        // Only for the eyes: on screen, and while the satellites have nothing to say.
        val silent = SystemClock.elapsedRealtime() - satellitesAtMs > SATELLITES_SILENT_MS
        setApproximate(mode == TrackingMode.REALTIME && silent)
        if (keepCpuAwake && (mode == TrackingMode.BATCHED || mode == TrackingMode.REALTIME)) {
            wakeLock.acquire(MAX_AWAKE_MS)
        } else if (wakeLock.isHeld) {
            wakeLock.release()
        }
    }

    private fun startService(service: Intent) {
        try {
            ContextCompat.startForegroundService(app, service)
        } catch (e: IllegalStateException) {
            // Android refuses when the app is not on screen (a restart in the background).
            log.w(e) { "the recording service could not be started" }
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestFixes(batched: Boolean) {
        val manager = locations ?: return
        if (!hasPermission()) return
        if (!batched) flush(manager)
        refreshAssistance(manager)
        val request =
            LocationRequestCompat
                .Builder(FIX_INTERVAL_MS)
                .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
                .setMinUpdateIntervalMillis(FIX_INTERVAL_MS)
                .setMaxUpdateDelayMillis(if (batched) BATCH_DELAY_MS else 0L)
                .build()
        try {
            // Asking again with the same listener replaces the request before.
            LocationManagerCompat.requestLocationUpdates(
                manager,
                LocationManager.GPS_PROVIDER,
                request,
                fixThread,
                listener,
            )
        } catch (e: IllegalArgumentException) {
            log.w(e) { "this device has no satellite position" }
        }
    }

    private fun setApproximate(on: Boolean) {
        val manager = locations
        if (manager == null || on == approximateOn) return
        if (on) {
            approximateOn = requestApproximate(manager)
        } else {
            approximateOn = false
            manager.removeUpdates(approximateListener)
        }
    }

    /** False when this device has no such position, or the app may not use it. */
    @SuppressLint("MissingPermission")
    private fun requestApproximate(manager: LocationManager): Boolean {
        val provider = approximateProvider(manager)
        if (provider == null || !hasPermission()) return false
        val request =
            LocationRequestCompat
                .Builder(APPROXIMATE_INTERVAL_MS)
                .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
                .build()
        return try {
            LocationManagerCompat.requestLocationUpdates(manager, provider, request, fixThread, approximateListener)
            true
        } catch (e: IllegalArgumentException) {
            log.w(e) { "no position from $provider" }
            false
        }
    }

    /** The system's own mix of sources where it has one, else the position from networks. */
    private fun approximateProvider(manager: LocationManager): String? {
        val known = manager.allProviders
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && LocationManager.FUSED_PROVIDER in known -> {
                LocationManager.FUSED_PROVIDER
            }

            LocationManager.NETWORK_PROVIDER in known -> {
                LocationManager.NETWORK_PROVIDER
            }

            else -> {
                null
            }
        }
    }

    /**
     * Asks the system to fetch the time and the satellites' orbits anew, at most once per run of
     * the app: with them the satellites are found in seconds instead of minutes. The system
     * decides whether to; a device that does not know the commands ignores them.
     */
    private fun refreshAssistance(manager: LocationManager) {
        if (assistanceAsked) return
        assistanceAsked = true
        val orbits =
            if (Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.Q
            ) {
                "force_psds_injection"
            } else {
                "force_xtra_injection"
            }
        try {
            manager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null)
            manager.sendExtraCommand(LocationManager.GPS_PROVIDER, orbits, null)
        } catch (e: SecurityException) {
            log.w(e) { "the satellite assistance could not be refreshed" }
        } catch (e: IllegalArgumentException) {
            log.w(e) { "this device has no satellite position" }
        }
    }

    /**
     * Back on screen: asks for the fixes the system still holds, so a pause or a lap tapped right
     * away does not cut off the last stretch.
     */
    private fun flush(manager: LocationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            manager.requestFlush(LocationManager.GPS_PROVIDER, listener, 0)
        } catch (e: IllegalArgumentException) {
            // Nothing was requested yet, so there is nothing to hand over.
            log.d(e) { "no fixes to flush" }
        }
    }

    override fun utcOffsetSeconds(atMs: Long): Int = TimeZone.getDefault().getOffset(atMs) / MS_PER_SECOND

    override suspend fun share(
        name: String,
        bytes: ByteArray,
    ) {
        val file =
            withContext(Dispatchers.IO) {
                val dir = File(app.cacheDir, SHARE_DIR).apply { mkdirs() }
                // Only the file being shared is kept.
                dir.listFiles()?.forEach { it.delete() }
                File(dir, name).apply { writeBytes(bytes) }
            }
        val uri = FileProvider.getUriForFile(app, app.packageName + ".files", file)
        val send =
            Intent(Intent.ACTION_SEND)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startFromApp(Intent.createChooser(send, app.getString(R.string.recording_share)))
    }

    private fun startFromApp(intent: Intent) {
        try {
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: android.content.ActivityNotFoundException) {
            log.w(e) { "nothing on this device can open ${intent.action}" }
        }
    }

    private companion object {
        const val FIX_INTERVAL_MS = 1_000L
        const val APPROXIMATE_INTERVAL_MS = 5_000L

        /** Without a satellite position for this long, the approximate one is shown again. */
        const val SATELLITES_SILENT_MS = 15_000L
        const val NEVER = Long.MIN_VALUE / 2
        const val BATCH_DELAY_MS = 30_000L
        const val MAX_AWAKE_MS = 24 * 60 * 60 * 1000L
        const val NANOS_PER_MS = 1_000_000L
        const val MS_PER_SECOND = 1000
        const val SHARE_DIR = "shared"
    }
}
