package network.columba.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import network.columba.app.di.ApplicationScope
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.util.LocationCompat
import network.columba.app.domain.scheduling.DeadlineDecision
import network.columba.app.domain.scheduling.DeadlineExecutionResult
import network.columba.app.domain.scheduling.DeadlineScheduleState
import network.columba.app.domain.scheduling.RecurringDeadlinePolicy
import network.columba.app.domain.scheduling.RecurringDeadlineWorker
import network.columba.app.domain.scheduling.WALL_CLOCK_RECHECK_BOUND_MS
import network.columba.app.domain.scheduling.WakeupGate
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Result of a telemetry send operation.
 */
sealed class TelemetrySendResult {
    data object Success : TelemetrySendResult()

    data class Error(
        val message: String,
    ) : TelemetrySendResult()

    data object NoCollectorConfigured : TelemetrySendResult()

    data object NoLocationAvailable : TelemetrySendResult()

    data object NetworkNotReady : TelemetrySendResult()
}

/**
 * Result of a telemetry request operation.
 */
sealed class TelemetryRequestResult {
    data object Success : TelemetryRequestResult()

    data class Error(
        val message: String,
    ) : TelemetryRequestResult()

    data object NoCollectorConfigured : TelemetryRequestResult()

    data object NetworkNotReady : TelemetryRequestResult()
}

/**
 * Location telemetry data for sending to collector.
 */
@Serializable
private data class LocationTelemetryData(
    val lat: Double,
    val lng: Double,
    val acc: Float,
    val ts: Long,
    val altitude: Double = 0.0,
    val speed: Float = 0.0f,
    val bearing: Float = 0.0f,
)

/**
 * Manages sending location telemetry to a configured collector.
 *
 * Features:
 * - Configure collector address (32-char hex destination hash)
 * - Automatic scheduled sending at configurable intervals
 * - Manual send trigger
 * - State tracking (enabled, last send time, sending status)
 *
 * The collector can respond with FIELD_TELEMETRY_STREAM containing locations
 * from multiple sources, which are handled by the Python layer and passed
 * to LocationSharingManager for storage.
 */
@Singleton
@Suppress("TooManyFunctions") // Manager class with distinct responsibilities
class TelemetryCollectorManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val settingsRepository: SettingsRepository,
        private val rnsCore: RnsCore,
        private val rnsLxmf: RnsLxmf,
        private val rnsTelemetry: RnsTelemetry,
        private val identityRepository: network.columba.app.data.repository.IdentityRepository,
        @ApplicationScope private val scope: CoroutineScope,
        private val timeProvider: Clock = Clock.systemUTC(),
    ) {
        // Only initialize FusedLocationProviderClient when Google Play Services is available
        // to avoid flooding the log with warnings on devices without GMS (issue #456)
        private val useGms = LocationCompat.isPlayServicesAvailable(context)
        private val fusedLocationClient: FusedLocationProviderClient? =
            if (useGms) LocationServices.getFusedLocationProviderClient(context) else null

        companion object {
            private const val TAG = "TelemetryCollectorManager"
            private const val DEST_HASH_LENGTH = 32
            private const val ALREADY_SENDING = "Already sending"
            private const val ALREADY_REQUESTING = "Already requesting"
            private const val WORKER_RETRY_DELAY_MS = 5_000L
        }

        private enum class RequiredSetting {
            COLLECTOR_ADDRESS,
            SEND_ENABLED,
            SEND_INTERVAL,
            LAST_SEND_TIME,
            REQUEST_ENABLED,
            REQUEST_INTERVAL,
            LAST_REQUEST_TIME,
        }

        // State flows for UI observation
        private val _collectorAddress = MutableStateFlow<String?>(null)
        val collectorAddress: StateFlow<String?> = _collectorAddress.asStateFlow()

        private val _isEnabled = MutableStateFlow(false)
        val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

        // Fires when [setEnabled] is called with `enabled = true` while the
        // master `Settings → Location Sharing` toggle is OFF. UI subscribes
        // and surfaces a Toast pointing the user back to the master gate.
        // Currently the only refusal vector — the toggle row in the
        // settings card is preemptively disabled when master is off, so
        // this should only fire if some other code path manages to call
        // setEnabled(true) through the gate.
        private val _setEnabledRefused = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        val setEnabledRefused: SharedFlow<Unit> = _setEnabledRefused.asSharedFlow()

        private val _sendIntervalSeconds = MutableStateFlow(SettingsRepository.DEFAULT_TELEMETRY_SEND_INTERVAL_SECONDS)
        val sendIntervalSeconds: StateFlow<Int> = _sendIntervalSeconds.asStateFlow()

        private val _lastSendTime = MutableStateFlow<Long?>(null)
        val lastSendTime: StateFlow<Long?> = _lastSendTime.asStateFlow()

        private val _isSending = MutableStateFlow(false)
        val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

        // Request state flows
        private val _isRequestEnabled = MutableStateFlow(false)
        val isRequestEnabled: StateFlow<Boolean> = _isRequestEnabled.asStateFlow()

        private val _requestIntervalSeconds = MutableStateFlow(SettingsRepository.DEFAULT_TELEMETRY_REQUEST_INTERVAL_SECONDS)
        val requestIntervalSeconds: StateFlow<Int> = _requestIntervalSeconds.asStateFlow()

        private val _lastRequestTime = MutableStateFlow<Long?>(null)
        val lastRequestTime: StateFlow<Long?> = _lastRequestTime.asStateFlow()

        private val _isRequesting = MutableStateFlow(false)
        val isRequesting: StateFlow<Boolean> = _isRequesting.asStateFlow()

        // Host mode state (acting as collector for others)
        private val _isHostModeEnabled = MutableStateFlow(false)
        val isHostModeEnabled: StateFlow<Boolean> = _isHostModeEnabled.asStateFlow()

        // Allowed requesters for host mode (empty = block all for security)
        private val _allowedRequesters = MutableStateFlow<Set<String>>(emptySet())
        val allowedRequesters: StateFlow<Set<String>> = _allowedRequesters.asStateFlow()

        // Lifecycle and worker ownership are guarded by lifecycleLock.
        private val lifecycleLock = Any()
        private var started = false
        private var settingsSnapshotReady = false
        private val loadedSettings = mutableSetOf<RequiredSetting>()
        private var settingsObserverJob: Job? = null
        private var nextSendWorkerOwner = 0L
        private var activeSendWorkerOwner = 0L
        private var periodicSendJob: Job? = null
        private var nextRequestWorkerOwner = 0L
        private var activeRequestWorkerOwner = 0L
        private var periodicRequestJob: Job? = null
        private var scheduledSendCollectorAddress: String? = null
        private var scheduledRequestCollectorAddress: String? = null

        private val sendWakeup = WakeupGate()
        private val requestWakeup = WakeupGate()
        private val sendWorker =
            RecurringDeadlineWorker(timeProvider, sendWakeup, WALL_CLOCK_RECHECK_BOUND_MS)
        private val requestWorker =
            RecurringDeadlineWorker(timeProvider, requestWakeup, WALL_CLOCK_RECHECK_BOUND_MS)

        private var wallClockReceiverRegistered = false
        private val wallClockChangeReceiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    Log.d(TAG, "Device wake or wall clock changed (${intent.action}); re-evaluating telemetry deadlines")
                    signalWallClockChanged()
                }
            }

        // On-demand location fixes for background sends.
        private val locationTracker = TelemetryLocationTracker(context, useGms, fusedLocationClient, timeProvider)

        @androidx.annotation.VisibleForTesting
        internal fun ensureLocationTrackerActive() {
            locationTracker.activateForTest()
        }

        // Last attempt timestamps (success OR failure) used to throttle retries.
        // We keep last successful timestamps in SettingsRepository for UI/history,
        // and use these in-memory values only for scheduler pacing.
        // Initialize from persisted values to avoid immediate retry after process death.
        private var lastSendAttemptAt: Long? = _lastSendTime.value
        private var lastRequestAttemptAt: Long? = _lastRequestTime.value

        /**
         * Start the manager - begin observing settings and schedule periodic sends.
         * Call this when the Reticulum service becomes ready.
         */
        fun start() {
            synchronized(lifecycleLock) {
                if (settingsObserverJob != null) {
                    Log.d(TAG, "TelemetryCollectorManager already started, skipping")
                    return
                }
                Log.d(TAG, "Starting TelemetryCollectorManager")

                started = true
                settingsSnapshotReady = false
                loadedSettings.clear()
                registerWallClockReceiver()

                // Observe settings changes. Scheduling waits until every required
                // persisted setting has emitted once.
                settingsObserverJob =
                    scope.launch {
                        launchSendSettingsObservers()
                        launchRequestSettingsObservers()
                        launchHostModeObservers()
                    }
            }
        }

        private fun applySettingUpdate(
            key: RequiredSetting,
            update: () -> Unit,
        ) {
            synchronized(lifecycleLock) {
                if (!started) return
                update()
                loadedSettings += key
                if (loadedSettings.size == RequiredSetting.entries.size) {
                    settingsSnapshotReady = true
                }
                reconcileAllLocked()
            }
        }

        private fun reconcileAllLocked() {
            reconcilePeriodicSendLocked()
            reconcilePeriodicRequestLocked()
            reconcileLocationTrackerLocked()
        }

        private fun CoroutineScope.launchSendSettingsObservers() {
            launch {
                settingsRepository.telemetryCollectorAddressFlow
                    .distinctUntilChanged()
                    .collect { address ->
                        // Migrate legacy truncated collector addresses: earlier versions
                        // could persist a truncated destination hash prefix. Only treat as
                        // legacy when the short address is a prefix of the local identity
                        // hash — non-Columba peers may use valid shorter representations.
                        if (address != null && address.length < DEST_HASH_LENGTH) {
                            val localDestHash = identityRepository.getActiveIdentitySync()?.destinationHash?.lowercase()
                            if (localDestHash != null && localDestHash.startsWith(address.lowercase())) {
                                Log.i(TAG, "Migrating truncated collector address (${address.length} chars) to full local destination hash")
                                settingsRepository.saveTelemetryCollectorAddress(localDestHash)
                                return@collect // The save will re-emit via the flow
                            } else {
                                Log.w(TAG, "Collector address is ${address.length} chars (expected $DEST_HASH_LENGTH) — not a local prefix, clearing")
                                settingsRepository.saveTelemetryCollectorAddress(null)
                                return@collect
                            }
                        }
                        applySettingUpdate(RequiredSetting.COLLECTOR_ADDRESS) {
                            _collectorAddress.value = address
                        }
                        Log.d(TAG, "Collector address updated: ${address?.take(16) ?: "none"}")
                    }
            }
            launch {
                settingsRepository.telemetryCollectorEnabledFlow
                    .distinctUntilChanged()
                    .collect { enabled ->
                        applySettingUpdate(RequiredSetting.SEND_ENABLED) {
                            _isEnabled.value = enabled
                        }
                        Log.d(TAG, "Collector enabled: $enabled")
                    }
            }
            launch {
                settingsRepository.telemetrySendIntervalSecondsFlow
                    .distinctUntilChanged()
                    .collect { interval ->
                        applySettingUpdate(RequiredSetting.SEND_INTERVAL) {
                            _sendIntervalSeconds.value = interval
                        }
                        Log.d(TAG, "Send interval updated: ${interval}s")
                    }
            }
            launch {
                settingsRepository.lastTelemetrySendTimeFlow
                    .distinctUntilChanged()
                    .collect { timestamp ->
                        applySettingUpdate(RequiredSetting.LAST_SEND_TIME) {
                            _lastSendTime.value = timestamp
                            sendWakeup.signal()
                        }
                    }
            }
            launch {
                identityRepository.activeIdentity
                    .collect {
                        // Local/self collector handling depends on the active identity.
                        sendWakeup.signal()
                        requestWakeup.signal()
                    }
            }
        }

        private fun CoroutineScope.launchRequestSettingsObservers() {
            launch {
                settingsRepository.telemetryRequestEnabledFlow
                    .distinctUntilChanged()
                    .collect { enabled ->
                        applySettingUpdate(RequiredSetting.REQUEST_ENABLED) {
                            _isRequestEnabled.value = enabled
                        }
                        Log.d(TAG, "Request enabled: $enabled")
                    }
            }
            launch {
                settingsRepository.telemetryRequestIntervalSecondsFlow
                    .distinctUntilChanged()
                    .collect { interval ->
                        applySettingUpdate(RequiredSetting.REQUEST_INTERVAL) {
                            _requestIntervalSeconds.value = interval
                        }
                        Log.d(TAG, "Request interval updated: ${interval}s")
                    }
            }
            launch {
                settingsRepository.lastTelemetryRequestTimeFlow
                    .distinctUntilChanged()
                    .collect { timestamp ->
                        applySettingUpdate(RequiredSetting.LAST_REQUEST_TIME) {
                            _lastRequestTime.value = timestamp
                            requestWakeup.signal()
                        }
                    }
            }
        }

        private fun CoroutineScope.launchHostModeObservers() {
            launch {
                settingsRepository.telemetryHostModeEnabledFlow
                    .distinctUntilChanged()
                    .collect { enabled ->
                        _isHostModeEnabled.value = enabled
                        Log.d(TAG, "Host mode: $enabled")
                        syncHostModeWithPython(enabled)
                    }
            }
            launch {
                settingsRepository.telemetryAllowedRequestersFlow
                    .distinctUntilChanged()
                    .collect { allowedHashes ->
                        Log.d(TAG, "telemetryAllowedRequestersFlow emitted: ${allowedHashes.size} hashes")
                        _allowedRequesters.value = allowedHashes
                        syncAllowedRequestersWithPython(allowedHashes)
                    }
            }

            // Settings can emit before Reticulum network reaches READY.
            // Re-apply current host-mode + allowlist once READY to avoid stale Python-side state.
            launch {
                rnsCore.networkStatus
                    .collect { status ->
                        if (status is NetworkStatus.READY) {
                            Log.d(TAG, "Network became READY, re-syncing host mode + allowed requesters")
                            syncHostModeWithPython(_isHostModeEnabled.value)
                            syncAllowedRequestersWithPython(_allowedRequesters.value)
                        }
                    }
            }

            // Wake scheduled workers whenever readiness changes so due/offline work
            // executes promptly on READY without losing a just-before-registration event.
            launch {
                rnsCore.networkStatus
                    .collect {
                        sendWakeup.signal()
                        requestWakeup.signal()
                    }
            }
        }

        /**
         * Stop the manager.
         */
        fun stop() {
            synchronized(lifecycleLock) {
                Log.d(TAG, "Stopping TelemetryCollectorManager")
                started = false
                settingsSnapshotReady = false
                loadedSettings.clear()
                settingsObserverJob?.cancel()
                settingsObserverJob = null
                cancelPeriodicSendWorkerLocked()
                cancelPeriodicRequestWorkerLocked()
                unregisterWallClockReceiver()
                locationTracker.stop()
            }
        }

        @androidx.annotation.VisibleForTesting
        internal fun signalWallClockChanged() {
            sendWakeup.signal()
            requestWakeup.signal()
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

        private fun unregisterWallClockReceiver() {
            if (!wallClockReceiverRegistered) return
            wallClockReceiverRegistered = false
            try {
                context.unregisterReceiver(wallClockChangeReceiver)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to unregister wall-clock change receiver", e)
            }
        }

        private fun shouldTrackLocation(): Boolean =
            _isEnabled.value &&
                _collectorAddress.value != null &&
                RecurringDeadlinePolicy.isValidIntervalSeconds(_sendIntervalSeconds.value)

        private fun trackerSendIntervalMs(): Long =
            if (RecurringDeadlinePolicy.isValidIntervalSeconds(_sendIntervalSeconds.value)) {
                _sendIntervalSeconds.value.toLong() * 1000L
            } else {
                0L
            }

        private fun reconcileLocationTrackerLocked() {
            if (!started || !settingsSnapshotReady) {
                locationTracker.stop()
                return
            }
            locationTracker.update(shouldTrackLocation(), trackerSendIntervalMs())
        }

        /**
         * Update the collector address.
         *
         * @param address 32-character hex destination hash, or null to clear
         */
        suspend fun setCollectorAddress(address: String?) {
            if (address != null) {
                if (address.length != 32) {
                    Log.w(TAG, "Invalid collector address length: ${address.length} (expected 32)")
                    return
                }
                // Normalize to lowercase for consistent storage and comparison
                val normalized = address.lowercase()
                if (!normalized.matches(Regex("^[0-9a-f]{32}$"))) {
                    Log.w(TAG, "Invalid collector address: contains non-hex characters")
                    return
                }
                settingsRepository.saveTelemetryCollectorAddress(normalized)
            } else {
                settingsRepository.saveTelemetryCollectorAddress(null)
            }
        }

        /**
         * Enable or disable automatic telemetry sending.
         *
         * Gated on the master `Settings → Location Sharing` toggle: when
         * the master flag is OFF, enabling group-telemetry sending is
         * refused and the persisted state stays false. Disabling is
         * always allowed.
         */
        suspend fun setEnabled(enabled: Boolean) {
            if (enabled && !settingsRepository.locationSharingEnabledFlow.first()) {
                Log.w(TAG, "TelemetryCollector.setEnabled(true) refused: master location sharing is OFF")
                _setEnabledRefused.tryEmit(Unit)
                return
            }
            settingsRepository.saveTelemetryCollectorEnabled(enabled)
        }

        /**
         * Update the send interval.
         *
         * @param seconds Interval in seconds (minimum 60, maximum 86400)
         */
        suspend fun setSendIntervalSeconds(seconds: Int) {
            settingsRepository.saveTelemetrySendIntervalSeconds(seconds)
        }

        /**
         * Enable or disable automatic telemetry requesting from collector.
         */
        suspend fun setRequestEnabled(enabled: Boolean) {
            settingsRepository.saveTelemetryRequestEnabled(enabled)
        }

        /**
         * Update the request interval.
         *
         * @param seconds Interval in seconds (minimum 60, maximum 86400)
         */
        suspend fun setRequestIntervalSeconds(seconds: Int) {
            settingsRepository.saveTelemetryRequestIntervalSeconds(seconds)
        }

        /**
         * Enable or disable host mode (acting as a collector for others).
         * When enabled, this device will:
         * - Store incoming FIELD_TELEMETRY location data from peers
         * - Handle FIELD_COMMANDS telemetry requests
         * - Respond with FIELD_TELEMETRY_STREAM containing all stored entries
         *
         * @param enabled True to enable host mode, False to disable
         */
        suspend fun setHostModeEnabled(enabled: Boolean) {
            settingsRepository.saveTelemetryHostModeEnabled(enabled)
            // The observer will automatically sync with Python
        }

        /**
         * Sync host mode state with Python layer.
         * Called when the setting changes.
         */
        private suspend fun syncHostModeWithPython(enabled: Boolean) {
            if (rnsCore.networkStatus.value !is NetworkStatus.READY) {
                Log.d(TAG, "Network not ready, will sync host mode when ready")
                return
            }

            try {
                val result = rnsTelemetry.setTelemetryCollectorMode(enabled)
                if (result.isSuccess) {
                    Log.i(TAG, "✅ Host mode synced with Python: $enabled")
                } else {
                    Log.e(TAG, "❌ Failed to sync host mode with Python: ${result.exceptionOrNull()?.message}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing host mode with Python", e)
            }
        }

        /**
         * Set the list of identity hashes allowed to request telemetry when in host mode.
         * Only requesters in the set will receive responses; others will be blocked.
         * If the set is empty, all requests will be blocked.
         *
         * @param allowedHashes Set of 32-character hex identity hash strings
         */
        suspend fun setAllowedRequesters(allowedHashes: Set<String>) {
            Log.d(TAG, "setAllowedRequesters: saving ${allowedHashes.size} hashes to repository")
            settingsRepository.saveTelemetryAllowedRequesters(allowedHashes)
            Log.d(TAG, "setAllowedRequesters: saved to repository, observer will sync with Python")
            // The observer will automatically sync with Python
        }

        /**
         * Return local identity hashes used to detect self-echo telemetry entries.
         */
        suspend fun getLocalIdentityHashes(): List<String> =
            identityRepository
                .getActiveIdentitySync()
                ?.let { activeIdentity ->
                    listOfNotNull(activeIdentity.destinationHash, activeIdentity.identityHash)
                        .map { it.lowercase() }
                } ?: emptyList()

        /**
         * Sync allowed requesters with Python layer.
         * Called when the setting changes.
         */
        private suspend fun syncAllowedRequestersWithPython(allowedHashes: Set<String>) {
            if (rnsCore.networkStatus.value !is NetworkStatus.READY) {
                Log.d(TAG, "Network not ready, will sync allowed requesters when ready")
                return
            }

            try {
                val result = rnsTelemetry.setTelemetryAllowedRequesters(allowedHashes)
                if (result.isSuccess) {
                    Log.i(TAG, "✅ Allowed requesters synced with Python: ${allowedHashes.size}")
                } else {
                    Log.e(TAG, "❌ Failed to sync allowed requesters with Python: ${result.exceptionOrNull()?.message}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing allowed requesters with Python", e)
            }
        }

        /**
         * Manually trigger a telemetry request from the collector.
         *
         * @return Result of the request operation
         */
        suspend fun requestTelemetryNow(): TelemetryRequestResult {
            val collector = _collectorAddress.value
            if (collector == null) {
                Log.d(TAG, "No collector configured for request")
                return TelemetryRequestResult.NoCollectorConfigured
            }

            if (rnsCore.networkStatus.value !is NetworkStatus.READY) {
                Log.d(TAG, "Network not ready for request")
                return TelemetryRequestResult.NetworkNotReady
            }

            return requestTelemetryFromCollector(collector)
        }

        /**
         * Manually trigger a telemetry send to the collector.
         *
         * @return Result of the send operation
         */
        suspend fun sendTelemetryNow(): TelemetrySendResult {
            val collector = _collectorAddress.value
            if (collector == null) {
                Log.d(TAG, "No collector configured")
                return TelemetrySendResult.NoCollectorConfigured
            }

            if (rnsCore.networkStatus.value !is NetworkStatus.READY) {
                Log.d(TAG, "Network not ready")
                return TelemetrySendResult.NetworkNotReady
            }

            return sendTelemetryToCollector(collector)
        }

        private fun cancelPeriodicSendWorkerLocked(clearCollectorAddress: Boolean = true) {
            activeSendWorkerOwner = 0L
            periodicSendJob?.cancel()
            periodicSendJob = null
            if (clearCollectorAddress) {
                scheduledSendCollectorAddress = null
            }
        }

        /**
         * Reconcile the periodic send worker with current settings. Invalid or
         * disabled configurations cancel the worker; valid edits wake an active
         * worker; collector changes cancel in-flight work to avoid old recipients.
         */
        private fun reconcilePeriodicSendLocked() {
            if (!started || !settingsSnapshotReady) {
                cancelPeriodicSendWorkerLocked()
                return
            }

            val enabled = _isEnabled.value
            val collector = _collectorAddress.value
            val validInterval = RecurringDeadlinePolicy.isValidIntervalSeconds(_sendIntervalSeconds.value)
            val shouldRun = enabled && collector != null && validInterval

            if (!shouldRun) {
                Log.d(TAG, "Periodic send disabled (enabled=$enabled, collector=${collector != null}, validInterval=$validInterval)")
                cancelPeriodicSendWorkerLocked()
                return
            }

            if (scheduledSendCollectorAddress != collector) {
                cancelPeriodicSendWorkerLocked(clearCollectorAddress = false)
                scheduledSendCollectorAddress = collector
                startPeriodicSendWorkerLocked()
                return
            }

            if (activeSendWorkerOwner == 0L || periodicSendJob?.isActive != true) {
                startPeriodicSendWorkerLocked()
            } else {
                sendWakeup.signal()
            }
        }

        private fun startPeriodicSendWorkerLocked() {
            val owner = ++nextSendWorkerOwner
            activeSendWorkerOwner = owner
            periodicSendJob =
                scope.launch {
                    runPeriodicSendWorker(owner)
                }
        }

        private suspend fun runPeriodicSendWorker(owner: Long) {
            try {
                sendWorker.run(
                    readState = { sendScheduleState() },
                    execute = { executePeriodicSendIfDue() },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Periodic send job crashed", e)
                delay(WORKER_RETRY_DELAY_MS)
                synchronized(lifecycleLock) {
                    if (activeSendWorkerOwner != owner) return@synchronized
                    activeSendWorkerOwner = 0L
                    periodicSendJob = null
                    reconcilePeriodicSendLocked()
                }
                return
            }

            synchronized(lifecycleLock) {
                if (activeSendWorkerOwner == owner) {
                    activeSendWorkerOwner = 0L
                    periodicSendJob = null
                }
            }
        }

        private fun sendScheduleState(nowMs: Long = 0L): DeadlineScheduleState =
            synchronized(lifecycleLock) {
                DeadlineScheduleState(
                    enabled = started && settingsSnapshotReady && _isEnabled.value,
                    collectorConfigured = _collectorAddress.value != null,
                    intervalSeconds = _sendIntervalSeconds.value,
                    lastSuccessAtMs = _lastSendTime.value,
                    lastAttemptAtMs = lastSendAttemptAt,
                    nowMs = nowMs,
                    networkReady = rnsCore.networkStatus.value is NetworkStatus.READY,
                    operationInFlight = _isSending.value,
                )
            }

        private suspend fun executePeriodicSendIfDue(): DeadlineExecutionResult {
            val decision =
                RecurringDeadlinePolicy.decide(sendScheduleState(timeProvider.millis()))
            if (decision !is DeadlineDecision.Execute) return DeadlineExecutionResult.Deferred

            val currentCollector =
                synchronized(lifecycleLock) {
                    if (!started || !settingsSnapshotReady) return@synchronized null
                    _collectorAddress.value
                } ?: return DeadlineExecutionResult.Deferred
            Log.d(TAG, "📡 Periodic telemetry send to collector")
            val result = sendTelemetryToCollector(currentCollector)
            logSendResult(result)
            return if (result == TelemetrySendResult.Error(ALREADY_SENDING)) {
                DeadlineExecutionResult.Deferred
            } else {
                DeadlineExecutionResult.Advanced
            }
        }

        private fun logSendResult(result: TelemetrySendResult) {
            when (result) {
                is TelemetrySendResult.Success -> Log.i(TAG, "✅ Periodic telemetry sent successfully")
                is TelemetrySendResult.Error -> Log.w(TAG, "❌ Periodic telemetry send failed: ${result.message}")
                else -> Log.d(TAG, "Periodic send skipped: $result")
            }
        }

        private fun cancelPeriodicRequestWorkerLocked(clearCollectorAddress: Boolean = true) {
            activeRequestWorkerOwner = 0L
            periodicRequestJob?.cancel()
            periodicRequestJob = null
            if (clearCollectorAddress) {
                scheduledRequestCollectorAddress = null
            }
        }

        /**
         * Reconcile the periodic request worker with current settings. Invalid or
         * disabled configurations cancel the worker; valid edits wake an active
         * worker; collector changes cancel in-flight work to avoid old recipients.
         */
        private fun reconcilePeriodicRequestLocked() {
            if (!started || !settingsSnapshotReady) {
                cancelPeriodicRequestWorkerLocked()
                return
            }

            val enabled = _isRequestEnabled.value
            val collector = _collectorAddress.value
            val validInterval = RecurringDeadlinePolicy.isValidIntervalSeconds(_requestIntervalSeconds.value)
            val shouldRun = enabled && collector != null && validInterval

            if (!shouldRun) {
                Log.d(TAG, "Periodic request disabled (enabled=$enabled, collector=${collector != null}, validInterval=$validInterval)")
                cancelPeriodicRequestWorkerLocked()
                return
            }

            if (scheduledRequestCollectorAddress != collector) {
                cancelPeriodicRequestWorkerLocked(clearCollectorAddress = false)
                scheduledRequestCollectorAddress = collector
                startPeriodicRequestWorkerLocked()
                return
            }

            if (activeRequestWorkerOwner == 0L || periodicRequestJob?.isActive != true) {
                startPeriodicRequestWorkerLocked()
            } else {
                requestWakeup.signal()
            }
        }

        private fun startPeriodicRequestWorkerLocked() {
            val owner = ++nextRequestWorkerOwner
            activeRequestWorkerOwner = owner
            periodicRequestJob =
                scope.launch {
                    runPeriodicRequestWorker(owner)
                }
        }

        private suspend fun runPeriodicRequestWorker(owner: Long) {
            try {
                requestWorker.run(
                    readState = { requestScheduleState() },
                    execute = { executePeriodicRequestIfDue() },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Periodic request job crashed", e)
                delay(WORKER_RETRY_DELAY_MS)
                synchronized(lifecycleLock) {
                    if (activeRequestWorkerOwner != owner) return@synchronized
                    activeRequestWorkerOwner = 0L
                    periodicRequestJob = null
                    reconcilePeriodicRequestLocked()
                }
                return
            }

            synchronized(lifecycleLock) {
                if (activeRequestWorkerOwner == owner) {
                    activeRequestWorkerOwner = 0L
                    periodicRequestJob = null
                }
            }
        }

        private fun requestScheduleState(nowMs: Long = 0L): DeadlineScheduleState =
            synchronized(lifecycleLock) {
                DeadlineScheduleState(
                    enabled = started && settingsSnapshotReady && _isRequestEnabled.value,
                    collectorConfigured = _collectorAddress.value != null,
                    intervalSeconds = _requestIntervalSeconds.value,
                    lastSuccessAtMs = _lastRequestTime.value,
                    lastAttemptAtMs = lastRequestAttemptAt,
                    nowMs = nowMs,
                    networkReady = rnsCore.networkStatus.value is NetworkStatus.READY,
                    operationInFlight = _isRequesting.value,
                )
            }

        private suspend fun executePeriodicRequestIfDue(): DeadlineExecutionResult {
            val decision =
                RecurringDeadlinePolicy.decide(requestScheduleState(timeProvider.millis()))
            if (decision !is DeadlineDecision.Execute) return DeadlineExecutionResult.Deferred

            val currentCollector =
                synchronized(lifecycleLock) {
                    if (!started || !settingsSnapshotReady) return@synchronized null
                    _collectorAddress.value
                } ?: return DeadlineExecutionResult.Deferred
            Log.d(TAG, "📡 Periodic telemetry request from collector")
            val result = requestTelemetryFromCollector(currentCollector)
            logRequestResult(result)
            return if (result == TelemetryRequestResult.Error(ALREADY_REQUESTING)) {
                DeadlineExecutionResult.Deferred
            } else {
                DeadlineExecutionResult.Advanced
            }
        }

        private fun logRequestResult(result: TelemetryRequestResult) {
            when (result) {
                is TelemetryRequestResult.Success -> Log.i(TAG, "✅ Periodic telemetry request sent successfully")
                is TelemetryRequestResult.Error -> Log.w(TAG, "❌ Periodic telemetry request failed: ${result.message}")
                else -> Log.d(TAG, "Periodic request skipped: $result")
            }
        }

        /**
         * Check if the given collector hash is the local device's own destination hash.
         */
        private suspend fun isLocalDestination(collectorHash: String): Boolean {
            val localHash = identityRepository.getActiveIdentitySync()?.destinationHash ?: return false
            return collectorHash.equals(localHash, ignoreCase = true)
        }

        private suspend fun syncHostModeIfNeededForLocalStore(): TelemetrySendResult.Error? {
            if (!_isHostModeEnabled.value) return null

            val hostModeSyncResult = rnsTelemetry.setTelemetryCollectorMode(true)
            if (hostModeSyncResult.isSuccess) return null

            val syncError = hostModeSyncResult.exceptionOrNull()?.message ?: "Unknown host mode sync error"
            Log.e(TAG, "❌ Failed to re-sync host mode before self telemetry store: $syncError")
            return TelemetrySendResult.Error("Failed to enable host mode: $syncError")
        }

        /**
         * Send telemetry to the specified collector.
         */
        @Suppress("ReturnCount") // Early returns for validation are clearer than nested conditions
        private suspend fun sendTelemetryToCollector(collectorHash: String): TelemetrySendResult {
            if (!_isSending.compareAndSet(false, true)) {
                Log.d(TAG, "Already sending, skipping")
                return TelemetrySendResult.Error(ALREADY_SENDING)
            }
            synchronized(lifecycleLock) { lastSendAttemptAt = timeProvider.millis() }

            try {
                // Use continuously tracked location when available; otherwise try a fresh one-shot fix.
                val location = locationTracker.getTelemetryLocation()
                if (location == null) {
                    Log.w(TAG, "No recent valid location available")
                    return TelemetrySendResult.NoLocationAvailable
                }

                // Build typed location payload using the location's actual capture time
                // (fall back to current time if location.time is 0 / unknown).
                val telemetry =
                    network.columba.app.rns.api.model.LocationTelemetry(
                        lat = location.latitude,
                        lng = location.longitude,
                        acc = location.accuracy,
                        ts = if (location.time > 0) location.time else timeProvider.millis(),
                        altitude = location.altitude,
                        speed = location.speed.toDouble(),
                        bearing = location.bearing.toDouble(),
                    )
                // storeOwnTelemetry still accepts a JSON string (the
                // collector-host TODO path; not Sideband-interop relevant).
                // Re-serialize from `telemetry` only for that branch.
                val locationJson by lazy {
                    val data =
                        LocationTelemetryData(
                            lat = telemetry.lat,
                            lng = telemetry.lng,
                            acc = telemetry.acc,
                            ts = telemetry.ts,
                            altitude = telemetry.altitude,
                            speed = telemetry.speed.toFloat(),
                            bearing = telemetry.bearing.toFloat(),
                        )
                    Json.encodeToString(data)
                }

                // Get user's icon appearance for Sideband/MeshChat interoperability
                val iconAppearance =
                    identityRepository.getActiveIdentitySync()?.let { activeId ->
                        val name = activeId.iconName
                        val fg = activeId.iconForegroundColor
                        val bg = activeId.iconBackgroundColor
                        if (name != null && fg != null && bg != null) {
                            network.columba.app.rns.api.model.IconAppearance(
                                iconName = name,
                                foregroundColor = fg,
                                backgroundColor = bg,
                            )
                        } else {
                            null
                        }
                    }

                // If the collector is ourselves, store locally instead of sending via network
                val result =
                    if (isLocalDestination(collectorHash)) {
                        syncHostModeIfNeededForLocalStore()?.let { return it }
                        Log.d(TAG, "📍 Collector is self, storing own telemetry locally")
                        rnsTelemetry.storeOwnTelemetry(locationJson, iconAppearance)
                    } else {
                        // Get LXMF identity for network send
                        val sourceIdentity =
                            try {
                                rnsLxmf.getLxmfIdentity().getOrNull()
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to get LXMF identity", e)
                                null
                            } ?: return TelemetrySendResult.Error("No LXMF identity")

                        val collectorBytes = HexCodec.decodeChunkedPadded(collectorHash)
                        rnsTelemetry.sendLocationTelemetry(
                            destinationHash = collectorBytes,
                            telemetry = telemetry,
                            sourceIdentity = sourceIdentity,
                            iconAppearance = iconAppearance,
                        )
                    }

                return if (result.isSuccess) {
                    // Update last send time
                    val timestamp = timeProvider.millis()
                    settingsRepository.saveLastTelemetrySendTime(timestamp)
                    Log.i(TAG, "✅ Telemetry sent to collector ${collectorHash.take(16)}")
                    TelemetrySendResult.Success
                } else {
                    val error = result.exceptionOrNull()?.message ?: "Unknown error"
                    Log.e(TAG, "❌ Failed to send telemetry: $error")
                    TelemetrySendResult.Error(error)
                }
            } finally {
                _isSending.value = false
                sendWakeup.signal()
            }
        }

        /**
         * Request telemetry from the specified collector.
         * The collector will respond with FIELD_TELEMETRY_STREAM containing locations from all peers.
         */
        @Suppress("ReturnCount") // Early returns for guard conditions improve readability
        private suspend fun requestTelemetryFromCollector(collectorHash: String): TelemetryRequestResult {
            if (!_isRequesting.compareAndSet(false, true)) {
                Log.d(TAG, "Already requesting, skipping")
                return TelemetryRequestResult.Error(ALREADY_REQUESTING)
            }
            synchronized(lifecycleLock) { lastRequestAttemptAt = timeProvider.millis() }

            try {
                // Get LXMF identity
                val sourceIdentity =
                    try {
                        rnsLxmf.getLxmfIdentity().getOrNull()
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to get LXMF identity", e)
                        null
                    } ?: return TelemetryRequestResult.Error("No LXMF identity")

                // Convert collector hash to bytes
                val collectorBytes = HexCodec.decodeChunkedPadded(collectorHash)

                // Use last request time as timebase (request telemetry since last request)
                // Pass null for first request to get all available telemetry
                val timebase = _lastRequestTime.value

                // Send telemetry request via protocol
                val result =
                    rnsTelemetry.sendTelemetryRequest(
                        destinationHash = collectorBytes,
                        sourceIdentity = sourceIdentity,
                        timebase = timebase,
                        isCollectorRequest = true,
                    )

                return if (result.isSuccess) {
                    // Update last request time
                    val timestamp = timeProvider.millis()
                    settingsRepository.saveLastTelemetryRequestTime(timestamp)
                    Log.i(TAG, "✅ Telemetry request sent to collector ${collectorHash.take(16)}")
                    TelemetryRequestResult.Success
                } else {
                    val error = result.exceptionOrNull()?.message ?: "Unknown error"
                    Log.e(TAG, "❌ Failed to send telemetry request: $error")
                    TelemetryRequestResult.Error(error)
                }
            } finally {
                _isRequesting.value = false
                requestWakeup.signal()
            }
        }


    }
