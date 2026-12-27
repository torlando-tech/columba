package network.columba.app.service

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationListener
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Task
import network.columba.app.data.db.dao.ReceivedLocationDao
import network.columba.app.data.db.entity.ReceivedLocationEntity
import network.columba.app.rns.api.model.IconAppearance
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.LocationTelemetry
import network.columba.app.di.ApplicationScope
import network.columba.app.domain.scheduling.ExpiryDeadlineWorker
import network.columba.app.domain.scheduling.ExpiryScheduleState
import network.columba.app.domain.scheduling.WALL_CLOCK_RECHECK_BOUND_MS
import network.columba.app.domain.scheduling.WakeupGate
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.ui.model.SharingDuration
import network.columba.app.util.LocationCompat
import network.columba.app.domain.util.HexCodec
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.Clock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.roundToInt


/**
 * Manages location sharing sessions and telemetry.
 *
 * Responsibilities:
 * - Track active outgoing sharing sessions
 * - Periodically send location updates to recipients
 * - Receive and store incoming location telemetry
 * - Handle session expiration
 */
@Singleton
@Suppress("TooManyFunctions") // Owns sharing sessions, expiry scheduling, sending and receiving telemetry.
class LocationSharingManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val rnsLxmf: RnsLxmf,
        private val rnsTelemetry: RnsTelemetry,
        private val receivedLocationDao: ReceivedLocationDao,
        private val settingsRepository: SettingsRepository,
        private val identityRepository: network.columba.app.data.repository.IdentityRepository,
        @ApplicationScope private val scope: CoroutineScope,
        private val timeProvider: Clock = Clock.systemUTC(),
    ) {
        companion object {
            private const val TAG = "LocationSharingManager"
            private const val LOCATION_UPDATE_INTERVAL_MS = 60_000L // 60 seconds
            private const val LOCATION_MIN_UPDATE_INTERVAL_MS = 30_000L // 30 seconds
            private const val CLEANUP_INTERVAL_MS = 5 * 60 * 1000L // 5 minutes
            private const val CLEANUP_WALL_CLOCK_RECHECK_BOUND_MS = 60_000L
            private const val SESSION_EXPIRY_ERROR_RETRY_MS = 5_000L
        }

        // Only initialize FusedLocationProviderClient when Google Play Services is available
        // to avoid flooding the log with warnings on devices without GMS (issue #456)
        private val useGms = LocationCompat.isPlayServicesAvailable(context)
        private val fusedLocationClient: FusedLocationProviderClient? =
            if (useGms) LocationServices.getFusedLocationProviderClient(context) else null

        // Active outgoing sharing sessions
        private val _activeSessions = MutableStateFlow<List<SharingSession>>(emptyList())
        val activeSessions: StateFlow<List<SharingSession>> = _activeSessions.asStateFlow()

        // Whether we're currently sharing with anyone
        private val _isSharing = MutableStateFlow(false)
        val isSharing: StateFlow<Boolean> = _isSharing.asStateFlow()

        // Events for UI feedback
        private val _sharingEvents = MutableSharedFlow<SharingEvent>(extraBufferCapacity = 10)
        val sharingEvents: SharedFlow<SharingEvent> = _sharingEvents.asSharedFlow()

        // Session mutations are serialized with tracking and expiry reconciliation so
        // expiry never writes a stale list over a concurrent stop/add.
        private val sessionStateLock = Any()
        private var nextSessionExpiryOwner = 0L
        private var activeSessionExpiryOwner = 0L

        // Location update ownership guards stale cancellation cleanup from touching a replacement.
        private val locationRegistrationLock = Any()
        private var nextLocationRegistrationOwner = 0L
        private var activeLocationRegistrationOwner = 0L
        private var locationUpdateJob: Job? = null
        private var sessionExpiryJob: Job? = null
        private var maintenanceJob: Job? = null
        private var lastLocation: Location? = null
        private val sessionWakeup = WakeupGate()
        private val sessionExpiryWorker =
            ExpiryDeadlineWorker(timeProvider, sessionWakeup, WALL_CLOCK_RECHECK_BOUND_MS)
        private val maintenanceWakeup = WakeupGate()
        private var nextCleanupAtMs = Long.MAX_VALUE
        private var lastMaintenanceClockMs = Long.MIN_VALUE
        private var wallClockReceiverRegistered = false
        private val wallClockChangeReceiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    Log.d(TAG, "Device wake or wall clock changed (${intent.action}); re-evaluating session expiry")
                    signalSessionClockChanged()
                }
            }

        // Registration handles owned by the active registration owner (used when GMS is not available).
        private var gmsLocationCallback: LocationCallback? = null
        private var platformLocationListener: LocationListener? = null

        // Master gate cache. `Settings → Location Sharing` is a hard
        // kill-switch — when OFF, [startSharing] refuses and outbound
        // telemetry pauses regardless of which call site triggered it.
        // Cached as a volatile field so `startSharing` (non-suspend, called
        // from synchronous UI handlers) can read it without blocking. The
        // init collector below keeps it in sync with the persisted flag.
        @Volatile
        private var masterEnabled: Boolean = true

        init {
            // Start listening for incoming location telemetry
            startListeningForLocationTelemetry()

            // Start periodic cleanup of expired locations
            startMaintenanceLoop()

            registerWallClockReceiver()

            // Mirror the persisted master-gate flag into the cache. Default
            // starts permissive (true) so a brand-new install lets the user
            // share before this collector has emitted its first value.
            scope.launch {
                settingsRepository.locationSharingEnabledFlow.collect { enabled ->
                    masterEnabled = enabled
                }
            }
        }

        /**
         * Start sharing location with specified contacts.
         *
         * @param contactHashes List of destination hashes to share with
         * @param displayNames Map of destination hash to display name
         * @param duration How long to share
         */
        @SuppressLint("MissingPermission")
        fun startSharing(
            contactHashes: List<String>,
            displayNames: Map<String, String>,
            duration: SharingDuration,
        ) {
            // Master gate. Refuse every outbound sharing attempt while the
            // settings toggle is OFF — covers per-conversation, multi-contact,
            // and any future call site. Emit a SharingEvent so UI can show
            // a snackbar / toast instead of a silent no-op.
            if (!masterEnabled) {
                Log.w(TAG, "startSharing blocked: Location Sharing is OFF in Settings")
                scope.launch { _sharingEvents.emit(SharingEvent.Blocked) }
                return
            }

            val startTime = timeProvider.millis()
            val endTime = duration.calculateEndTime(startTime)

            val newSessions =
                contactHashes.map { hash ->
                    SharingSession(
                        destinationHash = hash,
                        displayName = displayNames[hash] ?: "Unknown",
                        startTime = startTime,
                        endTime = endTime,
                    )
                }

            synchronized(sessionStateLock) {
                // Add to existing sessions (replacing any for same contacts)
                val existingHashes = newSessions.map { it.destinationHash }.toSet()
                val updated =
                    _activeSessions.value.filterNot { it.destinationHash in existingHashes } +
                        newSessions
                commitSessionsLocked(updated, reconcileExpiry = true)
            }

            Log.d(TAG, "Started sharing with ${newSessions.size} contacts, duration=$duration")

            // Send last known location immediately (don't wait for first GPS update)
            if (useGms) {
                fusedLocationClient!!.lastLocation.addOnSuccessListener { location ->
                    location?.let {
                        Log.d(TAG, "Sending immediate location to new recipients")
                        sendLocationToRecipients(it)
                    }
                }
            } else {
                LocationCompat.getLastKnownLocation(context)?.let { location ->
                    Log.d(TAG, "Sending immediate location to new recipients (platform)")
                    sendLocationToRecipients(location)
                }
            }

            scope.launch {
                _sharingEvents.emit(SharingEvent.Started(newSessions.size))
            }
        }

        /**
         * Send an immediate location update to all active sharing recipients.
         *
         * Call this when settings change (e.g., precision) to immediately notify
         * recipients of the new settings rather than waiting for the next scheduled update.
         */
        @SuppressLint("MissingPermission")
        fun sendImmediateUpdate() {
            if (_activeSessions.value.isEmpty()) {
                Log.d(TAG, "No active sessions, skipping immediate update")
                return
            }

            // Use last known location if available, otherwise get current location
            if (lastLocation != null) {
                Log.d(TAG, "Sending immediate update with cached location")
                sendLocationToRecipients(lastLocation!!)
            } else if (useGms) {
                fusedLocationClient!!.lastLocation.addOnSuccessListener { location ->
                    location?.let {
                        Log.d(TAG, "Sending immediate update with fresh location")
                        lastLocation = it
                        sendLocationToRecipients(it)
                    } ?: Log.w(TAG, "No location available for immediate update")
                }
            } else {
                val location = LocationCompat.getLastKnownLocation(context)
                if (location != null) {
                    Log.d(TAG, "Sending immediate update with fresh location (platform)")
                    lastLocation = location
                    sendLocationToRecipients(location)
                } else {
                    Log.w(TAG, "No location available for immediate update")
                }
            }
        }

        /**
         * Stop sharing with a specific contact.
         *
         * Sends a cease message to notify recipients before removing the session.
         *
         * @param destinationHash The contact to stop sharing with, or null to stop all
         */
        fun stopSharing(destinationHash: String? = null) {
            synchronized(sessionStateLock) {
                val current = _activeSessions.value
                val toNotify =
                    if (destinationHash != null) {
                        current.filter { it.destinationHash == destinationHash }
                    } else {
                        current
                    }

                // Launch cease messages before committing the removal, as before.
                toNotify.forEach { session ->
                    sendCeaseMessage(session.destinationHash)
                }

                val updated =
                    if (destinationHash != null) {
                        current.filterNot { it.destinationHash == destinationHash }
                    } else {
                        emptyList()
                    }
                commitSessionsLocked(updated, reconcileExpiry = true)
            }

            Log.d(TAG, "Stopped sharing, remaining sessions: ${_activeSessions.value.size}")

            scope.launch {
                _sharingEvents.emit(SharingEvent.Stopped(destinationHash))
            }
        }

        /**
         * Send a cease sharing message to a recipient.
         *
         * This tells the recipient to delete our location from their map.
         */
        private fun sendCeaseMessage(recipientHash: String) {
            scope.launch {
                val sourceIdentity =
                    try {
                        rnsLxmf.getLxmfIdentity().getOrNull()
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to get LXMF identity for cease message", e)
                        null
                    }

                if (sourceIdentity == null) {
                    Log.e(TAG, "No LXMF identity available for cease message")
                    return@launch
                }

                val ceaseTelemetry =
                    LocationTelemetry(
                        lat = 0.0,
                        lng = 0.0,
                        acc = 0f,
                        ts = timeProvider.millis(),
                        expires = null,
                        cease = true,
                    )

                try {
                    val destHashBytes = HexCodec.decodeIgnoringSpaceColon(recipientHash)
                    rnsTelemetry.sendLocationTelemetry(
                        destinationHash = destHashBytes,
                        telemetry = ceaseTelemetry,
                        sourceIdentity = sourceIdentity,
                    )
                    Log.d(TAG, "Sent cease sharing message to $recipientHash")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to send cease message to $recipientHash", e)
                }
            }
        }

        private fun createLocationCallback(): LocationCallback =
            object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    result.lastLocation?.let { location ->
                        lastLocation = location
                        sendLocationToRecipients(location)
                    }
                }
            }

        private fun hasActiveLocationUpdates(): Boolean =
            synchronized(locationRegistrationLock) { activeLocationRegistrationOwner != 0L }

        private fun startLocationUpdates() {
            synchronized(locationRegistrationLock) {
                if (activeLocationRegistrationOwner != 0L) return
                val owner = ++nextLocationRegistrationOwner
                activeLocationRegistrationOwner = owner
                val callback = if (useGms) createLocationCallback() else null
                gmsLocationCallback = callback
                locationUpdateJob =
                    scope.launch {
                        startLocationUpdatesForOwner(owner, callback)
                    }
            }
        }

        @SuppressLint("MissingPermission")
        private suspend fun startLocationUpdatesForOwner(
            owner: Long,
            callback: LocationCallback?,
        ) {
            try {
                if (useGms) {
                    // Active location sharing implies the user wants accuracy ("Precise" means radius=0).
                    val locationRequest =
                        LocationRequest
                            .Builder(
                                Priority.PRIORITY_HIGH_ACCURACY,
                                LOCATION_UPDATE_INTERVAL_MS,
                            ).apply {
                                setMinUpdateIntervalMillis(LOCATION_MIN_UPDATE_INTERVAL_MS)
                            }.build()
                    val gmsCallback = callback ?: return
                    val task =
                        fusedLocationClient!!.requestLocationUpdates(
                            locationRequest,
                            gmsCallback,
                            context.mainLooper,
                        )
                    val outcome = awaitGmsRegistration(task, gmsCallback)
                    if (outcome.isFailure) {
                        reportLocationStartFailure(
                            owner,
                            outcome.exceptionOrNull() ?: IllegalStateException("Location update registration failed"),
                        )
                    } else if (!isCurrentLocationOwner(owner)) {
                        fusedLocationClient!!.removeLocationUpdates(gmsCallback)
                    } else {
                        Log.d(TAG, "Location updates started")
                    }
                } else {
                    val listener =
                        LocationCompat.requestLocationUpdates(
                            context,
                            LOCATION_UPDATE_INTERVAL_MS,
                        ) { location ->
                            lastLocation = location
                            sendLocationToRecipients(location)
                        }
                    if (claimPlatformLocationListener(owner, listener)) {
                        Log.d(TAG, "Location updates started")
                    } else {
                        LocationCompat.removeLocationUpdates(context, listener)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportLocationStartFailure(owner, e)
            }
        }

        private suspend fun awaitGmsRegistration(
            task: Task<Void>,
            callback: LocationCallback,
        ): Result<Unit> =
            suspendCancellableCoroutine { continuation ->
                task.addOnCompleteListener { completed ->
                    if (!continuation.isActive) {
                        // Cancellation removed the callback before the async registration finished;
                        // remove it again once the task completes so GPS cannot stay registered.
                        if (completed.isSuccessful) {
                            fusedLocationClient?.removeLocationUpdates(callback)
                        }
                        return@addOnCompleteListener
                    }
                    if (completed.isSuccessful) {
                        continuation.resume(Result.success(Unit))
                    } else {
                        continuation.resume(
                            Result.failure(
                                completed.exception
                                    ?: IllegalStateException("Location update registration failed"),
                            ),
                        )
                    }
                }
            }

        private fun isCurrentLocationOwner(owner: Long): Boolean =
            synchronized(locationRegistrationLock) { activeLocationRegistrationOwner == owner }

        private fun claimPlatformLocationListener(
            owner: Long,
            listener: LocationListener,
        ): Boolean =
            synchronized(locationRegistrationLock) {
                if (activeLocationRegistrationOwner != owner) return@synchronized false
                platformLocationListener = listener
                true
            }

        private suspend fun reportLocationStartFailure(
            owner: Long,
            error: Throwable,
        ) {
            val wasCurrent =
                synchronized(locationRegistrationLock) {
                    if (activeLocationRegistrationOwner != owner) return@synchronized false
                    activeLocationRegistrationOwner = 0L
                    gmsLocationCallback = null
                    platformLocationListener = null
                    locationUpdateJob = null
                    true
                }
            if (!wasCurrent) return
            val permissionDenied = error is SecurityException
            Log.e(
                TAG,
                if (permissionDenied) "Location permission not granted" else "Failed to start location updates",
                error,
            )
            _sharingEvents.emit(
                SharingEvent.Error(
                    if (permissionDenied) "Location permission required" else "Unable to start location updates",
                ),
            )
        }

        private fun stopLocationUpdates() {
            var callbackToRemove: LocationCallback? = null
            var listenerToRemove: LocationListener? = null
            val jobToCancel =
                synchronized(locationRegistrationLock) {
                    val wasActive = activeLocationRegistrationOwner != 0L
                    activeLocationRegistrationOwner = 0L
                    val job = locationUpdateJob
                    locationUpdateJob = null
                    if (useGms) {
                        if (wasActive) callbackToRemove = gmsLocationCallback
                        gmsLocationCallback = null
                    } else {
                        listenerToRemove = platformLocationListener
                        platformLocationListener = null
                    }
                    job
                }
            jobToCancel?.cancel()
            callbackToRemove?.let { fusedLocationClient?.removeLocationUpdates(it) }
            listenerToRemove?.let { LocationCompat.removeLocationUpdates(context, it) }
            Log.d(TAG, "Location updates stopped")
        }

        private fun commitSessionsLocked(
            updated: List<SharingSession>,
            reconcileExpiry: Boolean,
        ) {
            _activeSessions.value = updated
            _isSharing.value = updated.isNotEmpty()
            if (reconcileExpiry) {
                reconcileSessionExpiryLocked()
            }
            if (updated.isEmpty()) {
                stopLocationUpdates()
            } else if (!hasActiveLocationUpdates()) {
                startLocationUpdates()
            }
        }

        private fun reconcileSessionExpiry() {
            synchronized(sessionStateLock) { reconcileSessionExpiryLocked() }
        }

        private fun reconcileSessionExpiryLocked() {
            val hasFiniteSession = _activeSessions.value.any { it.endTime != null }
            if (!hasFiniteSession) {
                activeSessionExpiryOwner = 0L
                sessionExpiryJob?.cancel()
                sessionExpiryJob = null
                return
            }

            if (activeSessionExpiryOwner != 0L && sessionExpiryJob?.isActive == true) {
                sessionWakeup.signal()
            } else {
                startSessionExpiryWorkerLocked()
            }
        }

        private fun startSessionExpiryWorkerLocked() {
            val owner = ++nextSessionExpiryOwner
            activeSessionExpiryOwner = owner
            sessionExpiryJob =
                scope.launch {
                    runSessionExpiryWorker(owner)
                }
        }

        private suspend fun runSessionExpiryWorker(owner: Long) {
            try {
                sessionExpiryWorker.run(
                    readState = {
                        synchronized(sessionStateLock) {
                            ExpiryScheduleState(
                                earliestEndTimeMs = _activeSessions.value.mapNotNull { it.endTime }.minOrNull(),
                                nowMs = 0L,
                            )
                        }
                    },
                    execute = {
                        checkExpiredSessions(timeProvider.millis())
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Session expiry job crashed", e)
                delay(SESSION_EXPIRY_ERROR_RETRY_MS)
                synchronized(sessionStateLock) {
                    if (activeSessionExpiryOwner != owner) return@synchronized
                    activeSessionExpiryOwner = 0L
                    sessionExpiryJob = null
                    reconcileSessionExpiryLocked()
                }
                return
            }

            synchronized(sessionStateLock) {
                if (activeSessionExpiryOwner == owner) {
                    activeSessionExpiryOwner = 0L
                    sessionExpiryJob = null
                }
            }
        }

        private fun registerWallClockReceiver() {
            if (wallClockReceiverRegistered) return
            val filter =
                IntentFilter().apply {
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
            try {
                ContextCompat.registerReceiver(
                    context,
                    wallClockChangeReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                wallClockReceiverRegistered = true
            } catch (e: Exception) {
                Log.w(TAG, "Unable to register wall-clock change receiver", e)
            }
        }

        @androidx.annotation.VisibleForTesting
        internal fun signalSessionClockChanged() {
            sessionWakeup.signal()
            maintenanceWakeup.signal()
            reconcileSessionExpiry()
        }

        /**
         * Start periodic cleanup of expired received locations.
         * Runs every 5 minutes to remove locations that have expired past the grace period.
         */
        private fun startMaintenanceLoop() {
            val initialNowMs = timeProvider.millis()
            nextCleanupAtMs = initialNowMs + CLEANUP_INTERVAL_MS
            lastMaintenanceClockMs = initialNowMs
            maintenanceJob =
                scope.launch {
                    while (isActive) {
                        val observedVersion = maintenanceWakeup.currentVersion
                        val nowMs = timeProvider.millis()
                        if (nowMs < lastMaintenanceClockMs) {
                            nextCleanupAtMs = nowMs + CLEANUP_INTERVAL_MS
                        }
                        lastMaintenanceClockMs = nowMs
                        val remainingMs = (nextCleanupAtMs - nowMs).coerceAtLeast(1L)
                        val waitMs = minOf(remainingMs, CLEANUP_WALL_CLOCK_RECHECK_BOUND_MS)
                        withTimeoutOrNull(waitMs) {
                            maintenanceWakeup.awaitChangeAfter(observedVersion)
                        }
                        val afterWaitMs = timeProvider.millis()
                        if (afterWaitMs < lastMaintenanceClockMs) {
                            nextCleanupAtMs = afterWaitMs + CLEANUP_INTERVAL_MS
                        }
                        lastMaintenanceClockMs = afterWaitMs
                        if (afterWaitMs >= nextCleanupAtMs) {
                            cleanupExpiredLocations()
                            nextCleanupAtMs = afterWaitMs + CLEANUP_INTERVAL_MS
                        }
                    }
                }
            Log.d(TAG, "Started maintenance loop for location cleanup")
        }

        private suspend fun checkExpiredSessions(nowMs: Long = timeProvider.millis()) {
            val expired =
                synchronized(sessionStateLock) {
                    val (expired, active) =
                        _activeSessions.value.partition { session ->
                            val endTime = session.endTime
                            endTime != null && endTime < nowMs
                        }
                    if (expired.isEmpty()) return@synchronized emptyList()
                    commitSessionsLocked(active, reconcileExpiry = false)
                    expired
                }

            if (expired.isNotEmpty()) {
                Log.d(TAG, "${expired.size} sessions expired")
                _sharingEvents.emit(SharingEvent.SessionsExpired(expired.size))
                // Emit before reconciling so expiring the last session cannot cancel
                // the worker before its event is delivered.
                reconcileSessionExpiry()
            }
        }

        private fun sendLocationToRecipients(location: Location) {
            if (_activeSessions.value.isEmpty()) return

            scope.launch {
                // Get LXMF identity from the protocol
                val sourceIdentity =
                    try {
                        rnsLxmf.getLxmfIdentity().getOrNull()
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to get LXMF identity", e)
                        null
                    }

                if (sourceIdentity == null) {
                    Log.e(TAG, "No LXMF identity available for sending location")
                    return@launch
                }

                // Get precision radius setting (0 = precise, >0 = coarsen to that radius)
                val precisionRadius = settingsRepository.locationPrecisionRadiusFlow.first()

                // Revalidate authorization after suspension before building/sending telemetry
                if (!masterEnabled) {
                    Log.d(TAG, "Skipping location send: Location Sharing master gate is OFF")
                    return@launch
                }
                val revalidatedAtMs = timeProvider.millis()
                checkExpiredSessions(revalidatedAtMs)
                val sessionSnapshot =
                    synchronized(sessionStateLock) { _activeSessions.value }
                if (sessionSnapshot.isEmpty()) return@launch
                if (!masterEnabled) return@launch

                val (finalLat, finalLng) = coarsenLocation(location.latitude, location.longitude, precisionRadius)

                // Get user's icon appearance for Sideband/MeshChat interoperability
                val iconAppearance =
                    identityRepository.getActiveIdentitySync()?.let { activeId ->
                        val name = activeId.iconName
                        val fg = activeId.iconForegroundColor
                        val bg = activeId.iconBackgroundColor
                        if (name != null && fg != null && bg != null) {
                            IconAppearance(
                                iconName = name,
                                foregroundColor = fg,
                                backgroundColor = bg,
                            )
                        } else {
                            null
                        }
                    }

                // Send to each authorized recipient, revalidating right before each send
                for (session in sessionSnapshot) {
                    if (!sendLocationToSession(session, location, finalLat, finalLng, precisionRadius, sourceIdentity, iconAppearance)) {
                        return@launch
                    }
                }
            }
        }

        private suspend fun sendLocationToSession(
            session: SharingSession,
            location: Location,
            finalLat: Double,
            finalLng: Double,
            precisionRadius: Int,
            sourceIdentity: Identity,
            iconAppearance: IconAppearance?,
        ): Boolean {
            val nowMs = timeProvider.millis()
            if (!masterEnabled) {
                Log.d(TAG, "Stopping location send loop: Location Sharing master gate is OFF")
                return false
            }

            val liveSessions = synchronized(sessionStateLock) { _activeSessions.value }
            val liveSession = liveSessions.firstOrNull { it.destinationHash == session.destinationHash }
            if (liveSession == null) {
                Log.d(TAG, "Skipping location send: session for ${session.destinationHash.take(16)} stopped")
            } else {
                val liveEndTime = liveSession.endTime
                if (liveEndTime != null && liveEndTime < nowMs) {
                    Log.d(TAG, "Skipping location send: session for ${session.destinationHash.take(16)} expired")
                } else {
                    val earliestExpiry =
                        liveSessions
                            .filter { live ->
                                val endTime = live.endTime
                                endTime == null || endTime >= nowMs
                            }.mapNotNull { it.endTime }
                            .minOrNull()
                    val telemetry =
                        LocationTelemetry(
                            lat = finalLat,
                            lng = finalLng,
                            acc = if (precisionRadius > 0) precisionRadius.toFloat() else location.accuracy,
                            ts = nowMs,
                            expires = earliestExpiry,
                            approxRadius = precisionRadius,
                        )
                    try {
                        val destHashBytes = HexCodec.decodeIgnoringSpaceColon(liveSession.destinationHash)
                        val result =
                            rnsTelemetry.sendLocationTelemetry(
                                destinationHash = destHashBytes,
                                telemetry = telemetry,
                                sourceIdentity = sourceIdentity,
                                iconAppearance = iconAppearance,
                            )
                        result
                            .onSuccess {
                                Log.d(TAG, "Location sent to ${liveSession.destinationHash.take(16)} (approxRadius=$precisionRadius)")
                            }.onFailure { e ->
                                Log.e(TAG, "Failed to send location to ${liveSession.destinationHash.take(16)}", e)
                            }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error sending location to ${liveSession.destinationHash}", e)
                    }
                }
            }
            return true
        }

        /**
         * Coarsen location coordinates to a grid based on the specified radius.
         *
         * @param lat Latitude in decimal degrees
         * @param lng Longitude in decimal degrees
         * @param radiusMeters Coarsening radius in meters (0 = no coarsening)
         * @return Pair of coarsened (lat, lng)
         */
        private fun coarsenLocation(
            lat: Double,
            lng: Double,
            radiusMeters: Int,
        ): Pair<Double, Double> {
            if (radiusMeters <= 0) return Pair(lat, lng)

            // Convert radius to degrees (approximate: 111km per degree at equator)
            val gridSizeDegrees = radiusMeters / 111_000.0
            val coarseLat = (lat / gridSizeDegrees).roundToInt() * gridSizeDegrees
            val coarseLng = (lng / gridSizeDegrees).roundToInt() * gridSizeDegrees
            return Pair(coarseLat, coarseLng)
        }

        private fun startListeningForLocationTelemetry() {
            scope.launch {
                rnsTelemetry.locationTelemetryFlow.collect { telemetry ->
                    handleReceivedLocation(telemetry)
                }
            }
        }

        private suspend fun handleReceivedLocation(telemetry: LocationTelemetry) {
            try {
                val senderHash = telemetry.sourceHash?.lowercase() ?: run {
                    Log.w(TAG, "Received telemetry without sourceHash — dropping")
                    return
                }

                // Cease frame — sender has stopped sharing.
                if (telemetry.cease) {
                    val latestLocation = receivedLocationDao.getLatestLocationForSender(senderHash)
                    if (latestLocation == null || telemetry.ts > latestLocation.receivedAt) {
                        receivedLocationDao.deleteLocationsForSender(senderHash)
                        Log.d(TAG, "Ceased sharing from $senderHash - deleted locations")
                    } else {
                        Log.d(TAG, "Ignoring stale cease from $senderHash (cease=${telemetry.ts}, latest=${latestLocation.receivedAt})")
                    }
                    return
                }

                // Re-serialize appearance to JSON for the existing
                // `ReceivedLocationEntity.appearanceJson` column — Room
                // stores the raw JSON string today, and reshaping the
                // schema to a Parcelable is out of scope for the
                // RnsTelemetry-surface refactor. One JSON encode per
                // received-location with appearance is the entire
                // remaining JSON cost on this path.
                val appearanceJson =
                    telemetry.appearance?.let { a ->
                        JSONObject()
                            .put("icon_name", a.iconName)
                            .put("foreground_color", a.foregroundColor)
                            .put("background_color", a.backgroundColor)
                            .toString()
                    }

                val entity =
                    ReceivedLocationEntity(
                        id = UUID.randomUUID().toString(),
                        senderHash = senderHash,
                        latitude = telemetry.lat,
                        longitude = telemetry.lng,
                        accuracy = telemetry.acc,
                        timestamp = telemetry.ts,
                        expiresAt = telemetry.expires,
                        receivedAt = System.currentTimeMillis(),
                        approximateRadius = telemetry.approxRadius,
                        appearanceJson = appearanceJson,
                    )

                receivedLocationDao.insert(entity)
                Log.d(
                    TAG,
                    "Stored location from $senderHash: (${telemetry.lat}, ${telemetry.lng}) " +
                        "approxRadius=${telemetry.approxRadius} appearance=${appearanceJson != null}",
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to store received location: $telemetry", e)
            }
        }

        /**
         * Clean up expired received locations.
         * Call this periodically from the foreground service.
         */
        suspend fun cleanupExpiredLocations() {
            try {
                receivedLocationDao.deleteExpiredLocations()
                Log.d(TAG, "Cleaned up expired locations")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to cleanup expired locations", e)
            }
        }


    }

/**
 * Events emitted by LocationSharingManager for UI feedback.
 */
sealed class SharingEvent {
    data class Started(
        val contactCount: Int,
    ) : SharingEvent()

    data class Stopped(
        val destinationHash: String?,
    ) : SharingEvent()

    data class SessionsExpired(
        val count: Int,
    ) : SharingEvent()

    data class Error(
        val message: String,
    ) : SharingEvent()

    /**
     * Emitted when a [LocationSharingManager.startSharing] call is refused
     * because the master `Settings → Location Sharing` toggle is OFF. UI
     * can show a snackbar pointing the user back to Settings.
     */
    data object Blocked : SharingEvent()
}
