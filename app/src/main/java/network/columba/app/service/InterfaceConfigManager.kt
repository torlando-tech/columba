package network.columba.app.service

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import network.columba.app.R
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.di.ApplicationScope
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.LogLevel
import network.columba.app.rns.api.model.ReticulumConfig
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.host.ReticulumService
import network.columba.app.rns.host.manager.filterByTransport
import network.columba.app.rns.host.persistence.ReticulumConfigSnapshot
import network.columba.app.service.manager.InterfaceTransportObserver
import network.columba.app.startup.IdentityRestorationPolicy
import network.columba.app.viewmodel.UiMessage
import network.columba.app.viewmodel.UiMessageException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class PendingInterfaceChanges(
    val hasPendingChanges: Boolean = false,
    val interfaceIds: Set<Long> = emptySet(),
)

/** Completion event for an explicit [InterfaceConfigManager.applyInterfaceChanges]. */
data class ApplyCompletion(
    val revision: Long,
    val success: Boolean,
    val sequence: Long,
)

/**
 * Manager for applying interface configuration changes to the running Reticulum instance.
 *
 * Handles the complete lifecycle of restarting Reticulum with new configuration:
 * 1. Stop message collector and managers
 * 2. Load enabled interfaces from database
 * 3. Shutdown current Reticulum instance
 * 4. Regenerate config file
 * 5. Initialize Reticulum with new config
 * 6. Restore peer identities
 * 7. Restart message collector and managers (PropagationNodeManager, AutoAnnounceManager, etc.)
 */
@Singleton
@Suppress("LongParameterList") // Dependencies required for full restart lifecycle
class InterfaceConfigManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val rnsCore: RnsCore,
        private val rnsTransportAdmin: RnsTransportAdmin,
        private val interfaceRepository: InterfaceRepository,
        private val identityRepository: IdentityRepository,
        private val identityKeyProvider: network.columba.app.data.crypto.IdentityKeyProvider,
        private val conversationRepository: ConversationRepository,
        private val messageCollector: MessageCollector,
        private val database: ColumbaDatabase,
        private val settingsRepository: SettingsRepository,
        private val autoAnnounceManager: AutoAnnounceManager,
        private val identityResolutionManager: IdentityResolutionManager,
        private val propagationNodeManager: PropagationNodeManager,
        private val transportObserver: InterfaceTransportObserver,
        @ApplicationScope private val applicationScope: CoroutineScope,
        private val identityRestorationPolicy: IdentityRestorationPolicy = IdentityRestorationPolicy(),
    ) {
        companion object {
            private const val TAG = "InterfaceConfigManager"
            private const val APPLY_CHANGES_TIMEOUT_MS = 60_000L
            private const val PREFS_NAME = "columba_prefs"
            private const val KEY_HAS_PENDING_INTERFACE_CHANGES = "has_pending_interface_changes"
            private const val KEY_PENDING_INTERFACE_IDS = "pending_interface_ids"
        }

        private val applyMutex = Mutex()
        private val snapshotMutex = Mutex()
        private val applyRevision = AtomicLong(0)
        private val pendingApplyRequests = AtomicInteger(0)
        private val applyCompletionSequence = AtomicLong(0)

        // Live configuration ownership vs. successful persistence. applyRevision
        // advances whenever a config takes ownership of the running stack, even
        // if the snapshot write fails; lastPersistedRevision tracks only writes
        // that actually reached disk so a failed write can be safely retried.
        private var lastLiveConfig: ReticulumConfig? = null
        private var lastLiveIdentityHash: String? = null
        private var lastPersistedRevision: Long = -1L

        private val _applyCompletions = MutableSharedFlow<ApplyCompletion>(replay = 1, extraBufferCapacity = 16)
        val applyCompletions: SharedFlow<ApplyCompletion> = _applyCompletions.asSharedFlow()

        /** Monotonic sequence of completion events, used to ignore replay of already-observed events. */
        fun currentApplyCompletionSequence(): Long = applyCompletionSequence.get()

        private class TeardownGuard(val allow: suspend () -> Boolean) {
            var denied: Boolean = false
        }

        enum class GuardedApplyOutcome {
            APPLIED,
            SKIPPED,
            FAILED,
        }

        /**
         * Version of the last confirmed live configuration. Captured before a
         * startup initialize so a later successful apply (configured during the
         * race) invalidates that startup's older snapshot write.
         */
        fun currentApplyRevision(): Long = applyRevision.get()

        /**
         * Apply pending interface configuration changes.
         *
         * This RESTARTS THE SERVICE PROCESS to ensure clean port release.
         * The process typically takes 8-12 seconds.
         *
         * @param onServiceReady Called as soon as Reticulum is initialized with the new
         *   identity (inside the apply timeout, before snapshot writes and post-init
         *   bookkeeping). Callers can use this
         *   to clear UI loading state early since the service is usable at this point.
         * @param onAppliedConfig Called right after the discovery settings are read from
         *   DataStore (and coerced) and just before the config is applied. Reports the
         *   EXACT autoconnect count + mode this restart will apply. Callers that need to
         *   detect a newer change saved while the restart was in flight (the discovery
         *   Apply / toggle paths) should use these values - not a read they took before
         *   invoking this method - as the baseline for their compare-and-clear, since a
         *   setter can save a newer value between that earlier read and this one.
         * @return Result indicating success or failure with error details
         */
        suspend fun applyInterfaceChanges(
            onServiceReady: (() -> Unit)? = null,
            onAppliedConfig: ((count: Int, mode: String?) -> Unit)? = null,
        ): Result<Unit> = runExplicitApply(onServiceReady, onAppliedConfig)

        /**
         * Let onboarding continue after initialization and snapshot persistence.
         * Restoration stays under the same apply lock and survives navigation to Chats.
         */
        suspend fun applyForOnboarding(): Result<Unit> {
            val ready = CompletableDeferred<Result<Unit>>()
            val apply = applicationScope.async {
                runExplicitApply(null, null, ready)
            }
            return select {
                ready.onAwait { it }
                // Failures before readiness must also release the caller.
                apply.onAwait { it }
            }
        }

        private suspend fun runExplicitApply(
            onServiceReady: (() -> Unit)?,
            onAppliedConfig: ((count: Int, mode: String?) -> Unit)?,
            ready: CompletableDeferred<Result<Unit>>? = null,
        ): Result<Unit> {
            pendingApplyRequests.incrementAndGet()
            var outcome: Result<Unit> =
                Result.failure(IllegalStateException("Interface config apply did not complete"))
            try {
                outcome = applyMutex.withLock {
                    applyInterfaceChangesLocked(onServiceReady, onAppliedConfig, ready = ready)
                }
            } finally {
                pendingApplyRequests.decrementAndGet()
                _applyCompletions.tryEmit(
                    ApplyCompletion(
                        revision = applyRevision.get(),
                        success = outcome.isSuccess,
                        sequence = applyCompletionSequence.incrementAndGet(),
                    ),
                )
            }
            return outcome
        }

        /**
         * Run a corrective apply only if [allow] still approves it while holding
         * [applyMutex] and no other apply request is queued. [allow] is evaluated
         * under the same lock immediately before the restart, so an explicit apply
         * or active session starting during its probes cannot be missed.
         */
        suspend fun applyInterfaceChangesIfAllowed(
            allow: suspend () -> Boolean,
            onServiceReady: (() -> Unit)? = null,
            onAppliedConfig: ((count: Int, mode: String?) -> Unit)? = null,
        ): GuardedApplyOutcome =
            applyMutex.withLock {
                if (pendingApplyRequests.get() > 0) {
                    return@withLock GuardedApplyOutcome.SKIPPED
                }
                if (!allow()) {
                    return@withLock GuardedApplyOutcome.SKIPPED
                }
                // An explicit apply may have requested the lock while allow() was
                // probing; let that request win instead of restarting twice.
                if (pendingApplyRequests.get() > 0) {
                    return@withLock GuardedApplyOutcome.SKIPPED
                }
                val teardownGuard = TeardownGuard(allow)
                val result =
                    applyInterfaceChangesLocked(
                        onServiceReady = onServiceReady,
                        onAppliedConfig = onAppliedConfig,
                        teardownGuard = teardownGuard,
                    )
                when {
                    teardownGuard.denied -> GuardedApplyOutcome.SKIPPED
                    result.isSuccess -> GuardedApplyOutcome.APPLIED
                    else -> GuardedApplyOutcome.FAILED
                }
            }

        @Suppress("CyclomaticComplexMethod", "LongMethod", "ThrowsCount") // Complex but necessary service restart orchestration; each throw carries its own localized UiMessage
        private suspend fun applyInterfaceChangesLocked(
            onServiceReady: (() -> Unit)? = null,
            onAppliedConfig: ((count: Int, mode: String?) -> Unit)? = null,
            teardownGuard: TeardownGuard? = null,
            ready: CompletableDeferred<Result<Unit>>? = null,
        ): Result<Unit> {
            // Apply flag lifecycle: set in Step 3, cleared HERE in finally. Keeping
            // the flag set across the whole apply (not just until initialize returns)
            // matters for two cross-process races:
            //  • ColumbaApplication.onCreate in the UI process — sees a stale flag
            //    on the next cold start and clears it via isStaleFlag(); a clean
            //    apply just lets this finally cover the exit.
            //  • ReticulumService.onStartCommand in :reticulum — when an Android
            //    auto-restart redelivers an in-flight ACTION_STOP onto the
            //    freshly-spawned process, the gate added in punch-list item 10
            //    consults this same flag to decide whether to ignore the stale
            //    STOP (yes, mid-apply) or honour it (no, real user shutdown).
            //    Clearing the flag in initialize.onFailure used to drop this gate
            //    just in time for the redelivered STOP to kill every restart in
            //    the cascade.
            val clearApplyFlag: () -> Unit = {
                context
                    .getSharedPreferences("columba_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("is_applying_config", false)
                    .commit()
            }
            var outcome: Result<Unit> =
                Result.failure(IllegalStateException("Interface config apply did not complete"))
            var snapshotFailure: Throwable? = null
            var guardDenied = false
            try {
                withTimeout(APPLY_CHANGES_TIMEOUT_MS) {
                    Log.i(TAG, "==== Applying Interface Configuration Changes (Service Restart) ====")

                    // Step 0: Resolve the active identity's key BEFORE any
                    // teardown. A password-protected identity whose password was
                    // not supplied this process cannot be decrypted, and the
                    // restart below stops the service before Step 9 would
                    // previously have noticed — leaving the app offline with no
                    // way to apply. Fail now, while the old (still-working)
                    // Reticulum instance is untouched. An unlocked protected
                    // identity has its key cached, so a password-protected but
                    // already-unlocked state passes here and proceeds.
                    val activeIdentityEarly = identityRepository.getActiveIdentitySync()
                    val earlyDeliveryKey =
                        if (activeIdentityEarly != null) {
                            identityKeyProvider
                                .getDecryptedKeyData(activeIdentityEarly.identityHash)
                                .onFailure { Log.e(TAG, "Could not decrypt identity key: $it") }
                                .getOrNull()
                        } else {
                            null
                        }
                    if (activeIdentityEarly != null && earlyDeliveryKey == null) {
                        Log.w(
                            TAG,
                            "Active identity key not decryptable (password-protected and locked?) " +
                                "- refusing to apply before service shutdown",
                        )
                        throw UiMessageException(UiMessage.Text(R.string.iface_apply_requires_unlock))
                    }

                    // Step 1: Stop message collector
                    Log.d(TAG, "Step 1: Stopping message collector...")
                    messageCollector.stopCollecting()
                    Log.d(TAG, "✓ Message collector stopped")

                    // Step 1b: Stop managers to prepare for restart
                    Log.d(TAG, "Step 1b: Stopping managers...")
                    autoAnnounceManager.stop()
                    identityResolutionManager.stop()
                    propagationNodeManager.stop()
                    Log.d(TAG, "✓ Managers stopped")

                    // Step 2: Load interfaces BEFORE stopping service
                    Log.d(TAG, "Step 2: Loading interfaces from database...")
                    val rawEnabledInterfaces = interfaceRepository.enabledInterfaces.first()
                    val transport = transportObserver.snapshotTransport()
                    val enabledInterfaces = filterByTransport(rawEnabledInterfaces, transport)
                    Log.d(
                        TAG,
                        "✓ Loaded ${rawEnabledInterfaces.size} enabled interface(s); " +
                            "${enabledInterfaces.size} active for transport=$transport",
                    )

                    // Revalidate before setting our own apply flag: the guard checks
                    // ConfigApplyFlagManager for a competing apply, so seeing our own
                    // flag would falsely reject the corrective restart. Identity
                    // resolution, manager stops, and database reads above can suspend
                    // while a call or direct transfer starts; defer instead of
                    // interrupting it. pendingApplyRequests catches an explicit apply
                    // queued behind our lock during those probes.
                    if (
                        teardownGuard != null &&
                        (pendingApplyRequests.get() > 0 || !teardownGuard.allow())
                    ) {
                        teardownGuard.denied = true
                        Log.w(
                            TAG,
                            "Session activity or queued apply appeared before teardown — restoring managers and keeping backend running",
                        )
                        restoreAppComponentsAfterGuardDenial()
                        guardDenied = true
                        return@withTimeout
                    }

                    // Step 3: Set flag to prevent ColumbaApplication from auto-initializing on service restart
                    // CRITICAL: Use commit() not apply() to ensure flag is written to disk BEFORE service starts
                    // Service runs in separate process and needs to read this from disk
                    Log.d(TAG, "Step 3: Setting config apply flag (synchronous write)...")
                    context
                        .getSharedPreferences("columba_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean("is_applying_config", true)
                        .commit() // Synchronous write - blocks until written to disk
                    Log.d(TAG, "✓ Flag written to disk - service process will skip auto-init")

                    // Step 4: Shutdown + unbind + send ACTION_STOP in quick succession
                    // We just need Python to start teardown (2s), then immediately unbind and
                    // send ACTION_STOP to trigger System.exit(0) for clean JVM shutdown hooks.
                    Log.d(TAG, "Step 4: Shutting down ReticulumService process...")
                    val reticulumProcessName = "${context.packageName}:reticulum"
                    try {
                        try {
                            withTimeout(2000L) {
                                rnsCore.shutdown().getOrNull()
                            }
                        } catch (e: TimeoutCancellationException) {
                            Log.w(TAG, "Shutdown timed out after 2s, proceeding with unbind", e)
                        }
                        // unbindService() was a legacy no-op on the kotlin backend
                    } catch (e: Exception) {
                        Log.w(TAG, "Error during service shutdown", e)
                    }

                    // Send ACTION_STOP to let the service shut down gracefully.
                    // This triggers System.exit(0) inside the service process, which
                    // allows JVM shutdown hooks (including Chaquopy's Python VM teardown)
                    // to run — preventing SIGSEGV in PyGILState_Ensure.
                    var reticulumProcessFound = false
                    try {
                        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                        val runningProcesses = activityManager.runningAppProcesses.orEmpty()
                        val reticulumProcess = runningProcesses.find { it.processName == reticulumProcessName }

                        if (reticulumProcess != null) {
                            reticulumProcessFound = true
                            Log.d(TAG, "Found reticulum process PID ${reticulumProcess.pid}, sending ACTION_STOP intent...")
                            val stopIntent =
                                Intent(context, ReticulumService::class.java).apply {
                                    action = ReticulumService.ACTION_STOP
                                }
                            ContextCompat.startForegroundService(context, stopIntent)
                        } else {
                            Log.d(TAG, "Service process not found (may have already stopped)")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not send ACTION_STOP to service: ${e.message}")
                    }

                    // Step 5: Verify process is dead (poll up to 2 seconds)
                    // This is CRITICAL - if process survives, old identity keeps running
                    if (reticulumProcessFound) {
                        Log.d(TAG, "Step 5: Verifying service process terminated...")
                        val maxVerifyAttempts = 8
                        var processDied = false
                        for (attempt in 1..maxVerifyAttempts) {
                            delay(250)
                            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                            val stillRunning =
                                activityManager.runningAppProcesses
                                    .orEmpty()
                                    .any { it.processName == reticulumProcessName }
                            if (!stillRunning) {
                                Log.d(TAG, "✓ Service process confirmed dead after ${attempt * 250}ms")
                                processDied = true
                                break
                            }
                        }
                        if (!processDied) {
                            Log.w(TAG, "Service process didn't exit gracefully after ${maxVerifyAttempts * 250}ms, sending SIGKILL...")
                            try {
                                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                                val proc = am.runningAppProcesses.orEmpty().find { it.processName == reticulumProcessName }
                                if (proc != null) {
                                    Process.killProcess(proc.pid)
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "SIGKILL fallback failed: ${e.message}")
                            }
                        }
                    }

                    // Step 6: Wait for ports to be fully released by OS
                    // TCP ports in TIME_WAIT on Android release within ~100ms after process death
                    Log.d(TAG, "Step 6: Waiting for ports to release (1000ms)...")
                    delay(1000)
                    Log.d(TAG, "✓ Ports should be released")

                    // Step 7: Start service again (fresh process, no port conflicts)
                    // Clear user shutdown flag so the service starts normally
                    context
                        .getSharedPreferences(SettingsRepository.PREFS_NAME_LOCAL, Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(SettingsRepository.KEY_IS_USER_SHUTDOWN, false)
                        .commit()
                    Log.d(TAG, "Step 7: Starting ReticulumService in fresh process...")
                    val startIntent =
                        Intent(context, ReticulumService::class.java).apply {
                            action = ReticulumService.ACTION_START
                        }
                    ContextCompat.startForegroundService(context, startIntent)
                    Log.d(TAG, "✓ Service start initiated")

                    // Step 8: Wait for the new :reticulum process to be live.
                    // The Hilt-bound BoundRnsBackend always wraps its connection in a
                    // StateFlow<RnsBackend?> that emits null on onServiceDisconnected
                    // (post-punch-list-10 fix), so the next initialize() call on the
                    // wrapped RnsCore would suspend until rebind anyway — BUT, between
                    // Step 4's ACTION_STOP and Android's auto-restart from the crash,
                    // the previous binder reference can linger as the StateFlow's most
                    // recent value for up to a few tens of milliseconds. Poll for the
                    // fresh pid before invoking initialize() so the AIDL call lands on
                    // the new process's stub instead of the dead one.
                    Log.d(TAG, "Step 8: Waiting for new :reticulum process to spawn...")
                    val maxBindAttempts = 24 // ~6s at 250ms intervals — covers Android's 1s + 4s service-restart backoff
                    var newProcessUp = false
                    for (attempt in 1..maxBindAttempts) {
                        delay(250)
                        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                        val freshProcess =
                            activityManager.runningAppProcesses
                                .orEmpty()
                                .find { it.processName == reticulumProcessName }
                        if (freshProcess != null) {
                            Log.d(TAG, "✓ New :reticulum process spawned with PID ${freshProcess.pid} after ${attempt * 250}ms")
                            newProcessUp = true
                            break
                        }
                    }
                    if (!newProcessUp) {
                        Log.w(TAG, "Timed out waiting for new :reticulum process to spawn — proceeding with initialize() anyway")
                    }

                    // Step 9: Initialize Reticulum with new config
                    Log.d(TAG, "Step 9: Initializing Reticulum with new configuration...")

                    // The key is decrypted in memory (never written to
                    // files/reticulum/identity_<hash>), same pattern ColumbaApplication
                    // uses on cold start, so interface toggles do not recreate the
                    // plaintext file and defeat the on-disk scrub.
                    //
                    // The is_applying_config flag was set synchronously in Step 3 to keep
                    // ColumbaApplication.onCreate from racing us to reinitialize. The
                    // outer try/finally clears it on every exit path (success, throw,
                    // timeout), so individual early-return branches just throw.
                    // The active identity and its key were resolved in Step 0,
                    // BEFORE the service was shut down — an undecryptable
                    // (password-locked) identity already failed the apply there,
                    // while the old instance was still serving. Reuse that
                    // snapshot instead of re-reading: re-decrypting here could
                    // fail after the fact, when the service is already down.
                    val activeIdentity = activeIdentityEarly
                    val deliveryKey = earlyDeliveryKey
                    val displayName = activeIdentity?.displayName
                    Log.d(TAG, "Active identity: ${if (activeIdentity != null) "set (in-memory key)" else "none"}")

                    // Load shared instance preferences
                    val preferOwnInstance = settingsRepository.preferOwnInstanceFlow.first()
                    Log.d(TAG, "Prefer own instance: $preferOwnInstance")

                    // Load RPC key for shared instance authentication
                    val rpcKey = settingsRepository.rpcKeyFlow.first()
                    if (rpcKey != null) {
                        Log.d(TAG, "RPC key configured for shared instance auth")
                    }

                    // Load transport node setting
                    val transportNodeEnabled = settingsRepository.getTransportNodeEnabled()
                    Log.d(TAG, "Transport node enabled: $transportNodeEnabled")

                    // Load battery profile
                    val batteryProfile = settingsRepository.getBatteryProfile()
                    Log.d(TAG, "Battery profile: $batteryProfile")

                    // Load the incoming-message size limit so the restarting backend
                    // primes the user's gate before the first delivery (columba#1106)
                    val incomingMessageSizeLimitKb =
                        settingsRepository.getIncomingMessageSizeLimitKb().toLong()

                    // Load discovery settings
                    val discoverInterfaces = settingsRepository.getDiscoverInterfacesEnabled()
                    val savedAutoconnect = settingsRepository.getAutoconnectDiscoveredCount()
                    // Coerce -1 (never configured sentinel) to 0
                    val autoconnectDiscoveredCount = if (savedAutoconnect >= 0) savedAutoconnect else 0
                    val autoconnectIfacOnly = settingsRepository.getAutoconnectIfacOnly()
                    val autoconnectInterfaceMode = settingsRepository.getAutoconnectInterfaceMode()
                    val shareInstanceHosting = settingsRepository.getShareInstanceHostingEnabled()
                    val announceFilterEnabled = settingsRepository.getAnnounceFilterEnabled()
                    val announceFilterWhileHosting = settingsRepository.getAnnounceFilterWhileHosting()
                    val announceFilterAllowNodes = settingsRepository.getAnnounceFilterAllowNodes()
                    val announceFilterAllowCalls = settingsRepository.getAnnounceFilterAllowCalls()
                    val announceFilterAllowDiscovery = settingsRepository.getAnnounceFilterAllowDiscovery()
                    val announceFilterCustomAspects = settingsRepository.getAnnounceFilterCustomAspects()
                    val announceFilterMaxHops = settingsRepository.getAnnounceFilterMaxHops()
                    Log.d(
                        TAG,
                        "Discovery settings: discover=$discoverInterfaces, autoconnect=$autoconnectDiscoveredCount " +
                            "(saved=$savedAutoconnect), ifacOnly=$autoconnectIfacOnly, " +
                            "shareInstanceHosting=$shareInstanceHosting, " +
                            "announceFilter=$announceFilterEnabled (hops=$announceFilterMaxHops)",
                    )

                    // Report the exact discovery values this restart read from
                    // DataStore so callers can use them as the baseline for their
                    // compare-and-clear. The raw saved count (not the coerced -1->0
                    // value) is reported because clearPendingDiscoveryRestartIfUnchanged
                    // compares against the raw DataStore state. A change saved AFTER
                    // this point is NOT what RNS ends up running, and must keep its
                    // Apply action.
                    onAppliedConfig?.invoke(savedAutoconnect, autoconnectInterfaceMode)

                    val config =
                        ReticulumConfig(
                            storagePath = context.filesDir.absolutePath + "/reticulum",
                            enabledInterfaces = enabledInterfaces,
                            deliveryIdentityKey = deliveryKey,
                            displayName = displayName,
                            logLevel = LogLevel.DEBUG,
                            allowAnonymous = false,
                            batteryProfile = batteryProfile,
                            preferOwnInstance = preferOwnInstance,
                            rpcKey = rpcKey,
                            enableTransport = transportNodeEnabled,
                            shareInstanceHosting = shareInstanceHosting,
                            // Discovery aspect forced through while discovery is on
                            // (same rule as ColumbaApplication's cold-start config).
                            announceFilterEnabled = announceFilterEnabled,
                            announceFilterWhileHosting = announceFilterWhileHosting,
                            announceFilterAllowNodes = announceFilterAllowNodes,
                            announceFilterAllowCalls = announceFilterAllowCalls,
                            announceFilterAllowDiscovery = announceFilterAllowDiscovery || discoverInterfaces,
                            announceFilterCustomAspects = announceFilterCustomAspects,
                            announceFilterMaxHops = announceFilterMaxHops,
                            discoverInterfaces = discoverInterfaces,
                            autoconnectDiscoveredInterfaces = autoconnectDiscoveredCount,
                            autoconnectIfacOnly = autoconnectIfacOnly,
                            autoconnectInterfaceMode = autoconnectInterfaceMode,
                            incomingMessageSizeLimitKb = incomingMessageSizeLimitKb,
                        )

                    val initResult = rnsCore.initialize(config)
                    initResult.onFailure { error ->
                        // The outer finally clears is_applying_config — keep the flag set
                        // here so any stale ACTION_STOP redelivery during the in-flight
                        // service restart (Step 4 → Step 7 window) is still recognised
                        // as an apply-time redelivery and ignored in
                        // ReticulumService.onStartCommand.
                        Log.e(TAG, "Failed to initialize Reticulum", error)
                        throw UiMessageException(UiMessage.Text(R.string.iface_apply_init_failed, listOf(error.message ?: "null")), error)
                    }
                    Log.d(TAG, "✓ Reticulum initialized successfully")

                    // Signal caller that the service is usable BEFORE the
                    // remaining bookkeeping: from this point Reticulum runs
                    // the new identity, so the caller must treat the switch
                    // as committed even if a later step fails or the 60s
                    // apply window expires during snapshot writes.
                    onServiceReady?.invoke()

                    // Refresh the persisted snapshot with the config we just
                    // applied. Without this, the snapshot only ever reflects
                    // ColumbaApplication.onCreate's cold-start config — so any
                    // field changed via Apply & Restart (e.g. shareInstanceHosting)
                    // silently reverts the next time the OS reaps and START_STICKY-
                    // restarts the :reticulum process from the stale snapshot.
                    val snapshotWritten = recordAppliedSnapshot(config, activeIdentity?.identityHash)
                    if (!snapshotWritten) {
                        // The new stack is live and owns the config revision, but
                        // its startup snapshot did not reach disk. Keep the
                        // best-effort post-init bookkeeping below so managers are
                        // not left stopped; report failure at the end so callers
                        // can retry persistence instead of believing headless
                        // startup is safe.
                        snapshotFailure =
                            UiMessageException(
                                UiMessage.Text(R.string.iface_apply_snapshot_failed),
                            )
                        Log.e(TAG, "Applied configuration snapshot write failed", snapshotFailure)
                    }

                    // Persist shared instance status so the Settings UI banner reflects
                    // the actual transport mode. This is the same check performed in
                    // ColumbaApplication.onCreate(); without it the `isSharedInstance`
                    // DataStore flag is never written on the restart path, so the
                    // shared-instance banner/toggle stay stuck on "own instance" even
                    // after the daemon switches modes (e.g. toggling "Use Columba's own
                    // instance" off). Both call sites share
                    // SharedInstanceStatus.persist() so they cannot drift apart.
                    // Best-effort: a failure to persist the status flag must not fail
                    // an otherwise-successful restart (the daemon is already up).
                    SharedInstanceStatus.persist(rnsTransportAdmin, settingsRepository)

                    Unit // Hint inference: function return is Result<Unit>.
                } // withTimeout — wraps ONLY the critical-path RNS restart (Steps 1-9, onServiceReady fires inside).
                if (guardDenied) {
                    // Not an applied restart; applyInterfaceChangesIfAllowed reads
                    // the guard's denied flag to return SKIPPED. Managers were
                    // already restored above; skip post-init bookkeeping.
                    return Result.success(Unit)
                }
                ready?.complete(snapshotFailure?.let { Result.failure(it) } ?: Result.success(Unit))
                // Post-init bookkeeping (Steps 10-12) runs outside the timeout: by
                // this point RNS is up and the user-facing apply has succeeded.
                // Identity restoration on devices with thousands of stored peers
                // can take 45-60s on its own, which used to trip the apply-wide
                // 60s timeout and incorrectly mark the apply as failed even though
                // RNS was healthy. The is_applying_config flag (cleared in the
                // outer finally) stays set across these steps too, so the stale-
                // STOP gate in ReticulumService keeps fielding any redelivered
                // STOP cascades from the Step-4 shutdown.

                var cancellation: CancellationException? = null
                try {
                    // Step 10: Restore peer identities (uses batched loading to prevent OOM)
                    if (identityRestorationPolicy.restoreReconfigurationPeers) {
                        Log.d(TAG, "Step 10: Batch restoring peer identities...")
                        try {
                            restorePeerIdentitiesInBatches()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Error batch restoring peer identities", e)
                            // Not fatal - continue
                        }
                    } else {
                        Log.d(
                            TAG,
                            "Step 10: Skipping peer identity restoration (RNS_IMPL=${identityRestorationPolicy.rnsImpl})",
                        )
                    }

                    // Step 10b: Restore announce identities (uses batched loading to prevent OOM)
                    if (identityRestorationPolicy.restoreReconfigurationAnnounces) {
                        Log.d(TAG, "Step 10b: Batch restoring announce identities...")
                        try {
                            restoreAnnounceIdentitiesInBatches()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Error batch restoring announce identities", e)
                            // Not fatal - continue
                        }
                    } else {
                        Log.d(
                            TAG,
                            "Step 10b: Skipping announce identity restoration (RNS_IMPL=${identityRestorationPolicy.rnsImpl})",
                        )
                    }

                    // Blocked-peer ignores were applied inside initialize() by
                    // the Python backend (before delivery callbacks are wired),
                    // so no separate restore step is needed here.
                } catch (e: CancellationException) {
                    cancellation = e
                }

                // Steps 11-12 restart app-owned collector/managers. Run this
                // restart work even when the caller's scope was cancelled after
                // onServiceReady, then propagate cancellation so managers are
                // not left stopped until another apply or app restart.
                withContext(NonCancellable) {
                    // Step 11: Restart message collector
                    // Best-effort: RNS is already up with the new identity, so a
                    // failure here must not fail the Result — callers would show
                    // an error for an apply that effectively succeeded (same rule
                    // as Steps 10/10b above).
                    Log.d(TAG, "Step 11: Starting message collector...")
                    try {
                        messageCollector.startCollecting()
                        Log.d(TAG, "✓ Message collector started")
                    } catch (e: CancellationException) {
                        if (cancellation == null) cancellation = e
                    } catch (e: Exception) {
                        Log.w(TAG, "Error starting message collector", e)
                    }

                    // Step 12: Restart managers (same as ColumbaApplication.onCreate)
                    Log.d(TAG, "Step 12: Restarting managers...")
                    try {
                        autoAnnounceManager.start()
                        identityResolutionManager.start(applicationScope)
                        propagationNodeManager.start()
                        Log.d(TAG, "✓ AutoAnnounceManager, IdentityResolutionManager, PropagationNodeManager started")
                    } catch (e: CancellationException) {
                        if (cancellation == null) cancellation = e
                    } catch (e: Exception) {
                        Log.w(TAG, "Error restarting managers", e)
                    }
                }

                cancellation?.let { throw it }

                if (snapshotFailure != null) {
                    outcome = Result.failure(snapshotFailure)
                } else {
                    Log.i(TAG, "==== Configuration Changes Applied Successfully ====")
                    outcome = Result.success(Unit)
                }
            } catch (e: TimeoutCancellationException) {
                outcome = Result.failure(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                outcome = Result.failure(e)
            } finally {
                // Always clear the apply flag — even when initialize() failed, the
                // withTimeout fired, or cancellation propagated. Keeping it set across
                // the whole apply (Step 3 → here) means ReticulumService.onStartCommand's
                // stale-STOP gate stays live until the apply has finished one way or
                // the other, preventing the redelivered ACTION_STOP cascade that turned
                // into "Backend not ready".
                Log.d(
                    TAG,
                    "Clearing is_applying_config flag (apply complete: success=${outcome.isSuccess})",
                )
                clearApplyFlag()
            }
            return outcome
        }

        private suspend fun recordAppliedSnapshot(config: ReticulumConfig, identityHashHex: String?): Boolean =
            snapshotMutex.withLock {
                // Advance live ownership before writing so a stale startup
                // confirmation waiting on this mutex sees the newer live config
                // and skips — even when this write fails.
                val revision = applyRevision.incrementAndGet()
                lastLiveConfig = config
                lastLiveIdentityHash = identityHashHex
                val persisted =
                    ReticulumConfigSnapshot.write(
                        context = context,
                        config = config,
                        identityHashHex = identityHashHex,
                    )
                if (persisted) lastPersistedRevision = revision
                persisted
            }

        private suspend fun restoreAppComponentsAfterGuardDenial() {
            withContext(NonCancellable) {
                try {
                    messageCollector.startCollecting()
                } catch (e: Exception) {
                    Log.w(TAG, "Error resuming message collector after guard denial", e)
                }
                try {
                    autoAnnounceManager.start()
                    identityResolutionManager.start(applicationScope)
                    propagationNodeManager.start()
                } catch (e: Exception) {
                    Log.w(TAG, "Error resuming managers after guard denial", e)
                }
            }
        }

        /**
         * Publish the cold-start config only if no newer Apply & Restart
         * confirmed a live configuration since [expectedRevision] was read.
         * Returns true when the snapshot was written.
         */
        suspend fun confirmStartupSnapshot(
            config: ReticulumConfig,
            identityHashHex: String?,
            expectedRevision: Long,
        ): Boolean =
            snapshotMutex.withLock {
                if (expectedRevision != applyRevision.get()) {
                    Log.w(
                        TAG,
                        "Skipping stale startup snapshot write (revision $expectedRevision -> ${applyRevision.get()})",
                    )
                    return@withLock false
                }
                // Advance ownership before persistence so an older completion
                // with the same captured revision cannot overwrite this live
                // config after a failed write.
                val revision = applyRevision.incrementAndGet()
                lastLiveConfig = config
                lastLiveIdentityHash = identityHashHex
                val persisted =
                    ReticulumConfigSnapshot.write(
                        context = context,
                        config = config,
                        identityHashHex = identityHashHex,
                    )
                if (persisted) {
                    lastPersistedRevision = revision
                } else {
                    Log.w(
                        TAG,
                        "Startup snapshot persistence failed; live config revision ownership retained",
                    )
                }
                persisted
            }

        /**
         * Safely retry persisting the last live config if its snapshot write
         * failed or is still behind the current live ownership revision. Uses
         * the latest live owner, so a stale caller cannot resurrect an older
         * config; a successful write repairs headless startup.
         */
        suspend fun retryPersistLiveSnapshot(): Boolean =
            snapshotMutex.withLock {
                val config = lastLiveConfig ?: return@withLock false
                val revision = applyRevision.get()
                if (lastPersistedRevision == revision) return@withLock true
                val persisted =
                    ReticulumConfigSnapshot.write(
                        context = context,
                        config = config,
                        identityHashHex = lastLiveIdentityHash,
                    )
                if (persisted) {
                    lastPersistedRevision = revision
                } else {
                    Log.w(TAG, "Retry of live config snapshot persistence failed")
                }
                persisted
            }

        /**
         * Check if Reticulum is currently running and ready.
         */
        fun isReticulumRunning(): Boolean =
            try {
                val status = rnsCore.networkStatus.value
                status.toString().contains("RUNNING") || status.toString().contains("READY")
            } catch (e: Exception) {
                false
            }

        /**
         * Mark that there are pending interface changes that need to be applied.
         * Used when interfaces are modified outside of InterfaceManagementViewModel
         * (e.g., from RNode wizard).
         */
        @Synchronized
        fun setPendingChanges(
            hasPending: Boolean,
            interfaceId: Long? = null,
        ) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val editor = prefs.edit().putBoolean(KEY_HAS_PENDING_INTERFACE_CHANGES, hasPending)
            if (!hasPending) {
                editor.remove(KEY_PENDING_INTERFACE_IDS)
            } else if (interfaceId != null) {
                val pendingIds = prefs.getStringSet(KEY_PENDING_INTERFACE_IDS, emptySet()).orEmpty().toMutableSet()
                pendingIds += interfaceId.toString()
                editor.putStringSet(KEY_PENDING_INTERFACE_IDS, pendingIds)
            }
            editor.apply()
        }

        /**
         * Consume externally written pending state, including the identities of
         * interfaces whose pre-update runtime diagnostics are now stale.
         */
        @Synchronized
        fun consumePendingChanges(): PendingInterfaceChanges {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val hasPending = prefs.getBoolean(KEY_HAS_PENDING_INTERFACE_CHANGES, false)
            val interfaceIds =
                prefs
                    .getStringSet(KEY_PENDING_INTERFACE_IDS, emptySet())
                    .orEmpty()
                    .mapNotNull(String::toLongOrNull)
                    .toSet()
            if (hasPending || interfaceIds.isNotEmpty()) {
                prefs
                    .edit()
                    .putBoolean(KEY_HAS_PENDING_INTERFACE_CHANGES, false)
                    .remove(KEY_PENDING_INTERFACE_IDS)
                    .apply()
            }
            return PendingInterfaceChanges(hasPending, interfaceIds)
        }

        /**
         * Get the current RSSI of the active RNode BLE connection.
         *
         * @return RSSI in dBm, or -100 if not connected or not available
         */
        fun getRNodeRssi(): Int = rnsTransportAdmin.getRNodeRssi()

        /**
         * Generic batched restoration to prevent OOM when loading large tables across the
         * Chaquopy bridge. Fetches records in pages and yields between batches so the GC
         * can reclaim the previous batch's bridge objects.
         *
         * Batch size is kept at 200 (not 500) to reduce binder pressure: each batch
         * serializes to ~20-24KB of JSON over binder IPC. Smaller batches with brief
         * delays between them prevent saturating the 1MB binder buffer, which otherwise
         * causes cascading DeadObjectException crashes in Room's multi-instance
         * invalidation. See: GitHub #647, COLUMBA-14.
         */
        private suspend fun <T> restoreInBatches(
            label: String,
            batchSize: Int = 200,
            fetchBatch: suspend (limit: Int, offset: Int) -> List<T>,
            processBatch: suspend (List<T>) -> Result<Int>,
        ): Int {
            var offset = 0
            var totalRestored = 0

            Log.d(TAG, "Starting batched $label restoration (batch size: $batchSize)")

            var batch =
                try {
                    fetchBatch(batchSize, offset)
                } catch (e: Exception) {
                    rethrowIfCancellation(e)
                    Log.e(TAG, "Error fetching initial $label batch", e)
                    emptyList()
                }

            while (batch.isNotEmpty()) {
                Log.d(TAG, "Processing batch ${offset / batchSize + 1}: ${batch.size} $label (offset $offset)")

                val batchCount = batch.size
                try {
                    processBatch(batch)
                        .onSuccess { count ->
                            totalRestored += count
                            Log.d(TAG, "✓ Restored $count $label from batch (total: $totalRestored)")
                        }.onFailure { error ->
                            rethrowIfCancellation(error)
                            Log.w(TAG, "Failed to restore $label batch at offset $offset: ${error.message}", error)
                        }

                    offset += batchSize
                    batch =
                        if (batchCount < batchSize) {
                            emptyList()
                        } else {
                            // Brief delay lets the binder buffer drain between batches,
                            // preventing buffer saturation on devices with slow Python execution.
                            kotlinx.coroutines.delay(100)
                            yield() // Let GC reclaim previous batch's bridge objects
                            fetchBatch(batchSize, offset)
                        }
                } catch (e: Exception) {
                    rethrowIfCancellation(e)
                    Log.e(TAG, "Error processing $label batch at offset $offset", e)
                    batch = emptyList()
                }
            }

            Log.d(TAG, "✓ Batch restore complete: $totalRestored $label restored")
            return totalRestored
        }

        private fun rethrowIfCancellation(error: Throwable) {
            if (error is CancellationException) throw error
        }

        private suspend fun restorePeerIdentitiesInBatches() {
            restoreInBatches(
                label = "peer identities",
                fetchBatch = { limit, offset -> conversationRepository.getPeerIdentitiesBatch(limit, offset) },
                processBatch = { batch -> rnsCore.restorePeerIdentities(batch) },
            )
        }

        private suspend fun restoreAnnounceIdentitiesInBatches() {
            restoreInBatches(
                label = "announce identities",
                fetchBatch = { limit, offset -> database.announceDao().getAnnouncesBatch(limit, offset) },
                processBatch = { batch ->
                    val identities = batch.map { it.destinationHash to it.publicKey }
                    rnsCore.restoreAnnounceIdentities(identities)
                },
            )
        }
    }
