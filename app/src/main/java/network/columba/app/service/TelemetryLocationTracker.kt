package network.columba.app.service

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.util.Log
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import network.columba.app.util.LocationCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import kotlin.coroutines.resume

/**
 * Provides location fixes for telemetry background sends.
 *
 * Uses low-power continuous tracking (BALANCED_POWER_ACCURACY = WiFi/cell)
 * at an interval derived from the send interval to keep a cached position
 * available. Falls back to a one-shot HIGH_ACCURACY fix when the cache is stale.
 *
 * This avoids the ~29 mAh/h cost of continuous HIGH_ACCURACY GPS while
 * still working reliably in Doze (one-shot cold GPS can timeout in Doze).
 */
internal class TelemetryLocationTracker(
    private val context: Context,
    private val useGms: Boolean,
    private val fusedLocationClient: FusedLocationProviderClient?,
    private val timeProvider: Clock = Clock.systemUTC(),
) {
    companion object {
        private const val TAG = "TelemetryLocationTracker"
        private const val TRACKING_LEAD_TIME_MS = 30_000L // start tracking 30s before send
        private const val TRACKING_MIN_INTERVAL_MS = 60_000L // 1 min floor
        private const val MAX_ONE_SHOT_FIX_AGE_MS = 5 * 60 * 1000L // reject OS-cached fixes older than 5 min
        private const val ONE_SHOT_LOCATION_TIMEOUT_MS = 20_000L
    }

    private val trackingLock = Any()
    @Volatile private var locationTrackingActive = false
    @Volatile private var currentTrackingIntervalMs = 0L
    @Volatile private var gmsLocationTrackingCallback: LocationCallback? = null
    @Volatile private var platformLocationTrackingListener: LocationListener? = null
    @Volatile private var latestTrackedLocation: Location? = null
    @Volatile private var latestTrackedLocationRecordedAtMs: Long? = null

    val isTracking: Boolean get() = locationTrackingActive

    /** Set the active flag without starting continuous tracking. For tests only. */
    @androidx.annotation.VisibleForTesting
    internal fun activateForTest() {
        synchronized(trackingLock) { locationTrackingActive = true }
    }

    /**
     * Start or stop tracking based on whether it [shouldTrack].
     * @param sendIntervalMs the telemetry send interval — tracking interval is derived from it
     */
    fun update(shouldTrack: Boolean, sendIntervalMs: Long = 0L) {
        synchronized(trackingLock) {
            val desiredInterval = maxOf(sendIntervalMs - TRACKING_LEAD_TIME_MS, TRACKING_MIN_INTERVAL_MS)
            if (shouldTrack && !locationTrackingActive) {
                currentTrackingIntervalMs = desiredInterval
                startLocked()
            } else if (shouldTrack && locationTrackingActive && desiredInterval != currentTrackingIntervalMs) {
                // Interval changed — restart with new interval
                stopLocked()
                currentTrackingIntervalMs = desiredInterval
                startLocked()
            } else if (!shouldTrack && locationTrackingActive) {
                stopLocked()
            }
        }
    }

    /**
     * Stop tracking and release resources.
     */
    fun stop() {
        synchronized(trackingLock) { stopLocked() }
    }

    private fun stopLocked() {
        if (!locationTrackingActive) return

        try {
            if (useGms) {
                gmsLocationTrackingCallback?.let { callback ->
                    fusedLocationClient?.removeLocationUpdates(callback)
                }
                gmsLocationTrackingCallback = null
            } else {
                platformLocationTrackingListener?.let { listener ->
                    LocationCompat.removeLocationUpdates(context, listener)
                }
                platformLocationTrackingListener = null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error while stopping telemetry location tracking", e)
        }

        locationTrackingActive = false
        latestTrackedLocation = null
        latestTrackedLocationRecordedAtMs = null
        Log.d(TAG, "Location tracking stopped for telemetry")
    }

    /**
     * Return a recent valid location suitable for telemetry.
     *
     * Returns the cached location if fresh enough, otherwise performs
     * a one-shot HIGH_ACCURACY fix as fallback.
     */
    suspend fun getTelemetryLocation(): Location? {
        if (locationTrackingActive) {
            val tracked = latestTrackedLocation
            if (tracked != null && isLocationRecent(tracked)) {
                return tracked
            }
        }

        // Cache stale, tracking inactive, or explicit one-shot — try a current fix
        val current =
            withTimeoutOrNull(ONE_SHOT_LOCATION_TIMEOUT_MS) {
                getCurrentLocation()
            }

        if (current == null) {
            Log.w(TAG, "Timed out waiting for one-shot location (${ONE_SHOT_LOCATION_TIMEOUT_MS}ms)")
        } else if (!isFixFresh(current)) {
            Log.w(TAG, "One-shot fix is stale (age=${timeProvider.millis() - current.time}ms), rejecting")
        } else if (locationTrackingActive) {
            cacheTrackedLocation(current)
        }
        return current?.takeIf { isFixFresh(it) }
    }

    // ------------------------------------------------------------------
    // Internal helpers
    // ------------------------------------------------------------------

    @Suppress("MissingPermission")
    private fun startLocked() {
        if (locationTrackingActive) return

        try {
            if (useGms) {
                val callback =
                    object : LocationCallback() {
                        override fun onLocationResult(result: LocationResult) {
                            result.lastLocation?.let { cacheTrackedLocation(it) }
                        }
                    }

                val request =
                    LocationRequest
                        .Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, currentTrackingIntervalMs)
                        .setMinUpdateIntervalMillis(TRACKING_MIN_INTERVAL_MS)
                        .build()

                fusedLocationClient!!.requestLocationUpdates(request, callback, context.mainLooper)
                gmsLocationTrackingCallback = callback
            } else {
                platformLocationTrackingListener =
                    LocationCompat.requestLocationUpdates(context, currentTrackingIntervalMs) { location ->
                        cacheTrackedLocation(location)
                    }
            }

            locationTrackingActive = true
            Log.d(TAG, "Location tracking started (BALANCED_POWER, interval=${currentTrackingIntervalMs}ms)")
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to start telemetry location tracking (permission missing)", e)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start telemetry location tracking", e)
        }
    }

    private fun cacheTrackedLocation(location: Location) {
        latestTrackedLocation = location
        latestTrackedLocationRecordedAtMs = timeProvider.millis()
    }

    /** Check if a fix from the OS is recent enough based on its capture time. */
    private fun isFixFresh(location: Location): Boolean {
        // location.time == 0 means the provider didn't set a timestamp (common in test/mock);
        // treat as fresh since we just received it from the OS
        if (location.time <= 0) return true
        return timeProvider.millis() - location.time <= MAX_ONE_SHOT_FIX_AGE_MS
    }

    private fun getTrackedLocationAgeMs(location: Location): Long {
        val fixTimestamp = if (location.time > 0) location.time else 0L
        val recordedTimestamp = latestTrackedLocationRecordedAtMs ?: 0L
        val bestTimestamp = maxOf(fixTimestamp, recordedTimestamp)
        return if (bestTimestamp > 0L) {
            timeProvider.millis() - bestTimestamp
        } else {
            Long.MAX_VALUE
        }
    }

    private fun isLocationRecent(location: Location): Boolean {
        // Cache TTL = tracking interval + buffer (roughly matches the send interval)
        val maxAge = currentTrackingIntervalMs + TRACKING_LEAD_TIME_MS + TRACKING_LEAD_TIME_MS
        return getTrackedLocationAgeMs(location) <= maxAge
    }

    /**
     * Get the current device location via a one-shot request (HIGH_ACCURACY fallback).
     */
    @Suppress("MissingPermission")
    private suspend fun getCurrentLocation(): Location? =
        suspendCancellableCoroutine { continuation ->
            if (useGms) {
                val cancellationTokenSource = CancellationTokenSource()

                continuation.invokeOnCancellation {
                    cancellationTokenSource.cancel()
                }

                if (continuation.isActive) {
                    try {
                        fusedLocationClient!!
                            .getCurrentLocation(
                                Priority.PRIORITY_HIGH_ACCURACY,
                                cancellationTokenSource.token,
                            ).addOnSuccessListener { location ->
                                if (continuation.isActive) {
                                    continuation.resume(location)
                                }
                            }.addOnFailureListener { exception ->
                                Log.e(TAG, "Failed to get location", exception)
                                if (continuation.isActive) {
                                    continuation.resume(null)
                                }
                            }
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Location permission revoked before one-shot request", e)
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "Location request cancelled before it could start", e)
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to request a one-shot location", e)
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    }
                }
            } else {
                val signal = android.os.CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }

                if (continuation.isActive) {
                    try {
                        LocationCompat.getCurrentLocation(context, signal) { location ->
                            if (continuation.isActive) {
                                continuation.resume(location)
                            }
                        }
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Location permission revoked before one-shot request", e)
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to request a one-shot location", e)
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    }
                }
            }
        }
}
