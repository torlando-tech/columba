package network.columba.app

import android.app.Application
import android.os.StrictMode
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.model.LogLevel
import network.columba.app.rns.api.model.ReticulumConfig
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.security.AppLockController
import network.columba.app.service.IdentityResolutionManager
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.MessageCollector
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.SharedInstanceStatus
import network.columba.app.service.TelemetryCollectorManager
import network.columba.app.startup.ConfigApplyFlagManager
import network.columba.app.startup.IdentityRestorationPolicy
import network.columba.app.startup.ServiceIdentityVerifier
import network.columba.app.startup.StartupConfigLoader
import network.columba.app.startup.StartupConfigReconciler
import network.columba.app.startup.StartupPeerIdentityRestorer
import network.columba.app.telemetry.CrashReporter
import network.columba.app.telemetry.CrashReporterProvider
import network.columba.app.util.CrashReportManager
import network.columba.app.domain.util.HexCodec
import javax.inject.Inject

/**
 * Main application class for Columba LXMF Messenger.
 * Annotated with @HiltAndroidApp to enable Hilt dependency injection.
 */
@HiltAndroidApp
class ColumbaApplication : Application() {
    companion object {
        /** Timeout for IPC calls to prevent ANR during initialization */
        internal const val IPC_TIMEOUT_MS = 5000L
        internal const val PEER_IDENTITY_BULK_RESTORE_DELAY_MS = 5000L
    }

    @Inject
    lateinit var rnsCore: RnsCore

    @Inject
    lateinit var rnsLxmf: RnsLxmf

    @Inject
    lateinit var rnsTelephony: network.columba.app.rns.api.RnsTelephony

    @Inject
    lateinit var rnsTransportAdmin: RnsTransportAdmin

    // Cross-process SharedPreferences wrapper shared with the :reticulum process.
    // Constructed lazily rather than via Hilt because it only needs a Context and has
    // no other dependencies — this avoids adding a module binding for a single call site.
    private val serviceSettingsAccessor by lazy {
        network.columba.app.rns.host.persistence
            .ServiceSettingsAccessor(this)
    }

    @Inject
    lateinit var startupConfigLoader: StartupConfigLoader

    @Inject
    lateinit var configApplyFlagManager: ConfigApplyFlagManager

    @Inject
    lateinit var interfaceConfigManager: InterfaceConfigManager

    @Inject
    lateinit var startupConfigReconciler: StartupConfigReconciler

    @Inject
    lateinit var serviceIdentityVerifier: ServiceIdentityVerifier

    @Inject
    lateinit var identityRestorationPolicy: IdentityRestorationPolicy

    @Inject
    lateinit var messageCollector: MessageCollector

    @Inject
    lateinit var incomingCallPresenter: network.columba.app.service.IncomingCallPresenter

    // Foreground heartbeat shared with :reticulum, which uses it to decide whether
    // this process (alive) or the service (frozen/killed/never started) owns a
    // received-message notification. Lazily constructed like serviceSettingsAccessor:
    // a Context is all it needs, and there is exactly one call site.
    private val uiPresencePublisher by lazy {
        network.columba.app.notifications.UiPresencePublisher(this)
    }

    @Inject
    lateinit var conversationRepository: ConversationRepository

    @Inject
    lateinit var contactRepository: ContactRepository

    @Inject
    lateinit var interfaceRepository: InterfaceRepository

    @Inject
    lateinit var autoAnnounceManager: network.columba.app.service.AutoAnnounceManager

    @Inject
    lateinit var identityRepository: IdentityRepository

    @Inject
    lateinit var database: network.columba.app.data.db.ColumbaDatabase

    @Inject
    lateinit var identityKeyProvider: network.columba.app.data.crypto.IdentityKeyProvider

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var identityResolutionManager: IdentityResolutionManager

    @Inject
    lateinit var propagationNodeManager: PropagationNodeManager

    @Inject
    lateinit var crashReportManager: CrashReportManager

    @Inject
    lateinit var telemetryCollectorManager: TelemetryCollectorManager

    @Inject
    lateinit var appLockController: AppLockController

    @Inject
    lateinit var interfaceTransportObserver: network.columba.app.service.manager.InterfaceTransportObserver

    @Inject
    lateinit var rnsTransportRecoveryManager: network.columba.app.service.manager.RnsTransportRecoveryManager

    // Application-level coroutine scope for app-wide operations
    // Uses Dispatchers.Default for background initialization (no main-thread work needed)
    // SupervisorJob ensures failures don't crash the entire app
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Ensures at most one corrective startup reconciliation loop starts per process startup. */
    @Volatile private var startupConflictReconciliationStarted = false

    /** True once startup reconciliation reached a terminal outcome (not merely deferred). */
    @Volatile private var startupConflictReconciled = false

    // Build-time-swappable crash reporter. The `sentry` flavor binds a Sentry-backed
    // implementation; `noSentry` binds a no-op (the SDK is stripped from that APK).
    // Constructed via a plain factory rather than Hilt because it is used at the very top
    // of onCreate(), before the DI graph is guaranteed ready.
    private val crashReporter: CrashReporter = CrashReporterProvider.create()

    override fun onCreate() {
        super.onCreate()

        // Install crash handler FIRST (before anything else that might crash)
        // This ensures we capture crashes from any subsequent initialization
        crashReportManager.installCrashHandler()
        // Only the app process reports: its settings UI owns the live consent lifecycle.
        // A service-process SDK would retain stale consent after an in-app opt-out.
        // Unknown process identity fails closed. This never changes service startup.
        if (BuildConfig.CRASH_REPORTING_AVAILABLE && getCurrentProcessName() == packageName) {
            crashReporter.configure(
                context = this,
                environment = if (BuildConfig.DEBUG) "debug" else "production",
            )
            applicationScope.launch {
                crashReportManager.initializeCrashReportingConsent(crashReporter) {
                    settingsRepository.crashReportingConsentFlow.first()
                }
            }
        }

        // Phase 4 Task 4.1: StrictMode for debug builds
        // Detect threading violations during development
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy
                    .Builder()
                    .detectAll() // Detect disk reads, disk writes, network, custom slow calls
                    .penaltyLog() // Log violations to logcat
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy
                    .Builder()
                    .detectAll() // Detect leaks, file URI exposure, etc.
                    .penaltyLog()
                    .build(),
            )
            android.util.Log.d("ColumbaApplication", "StrictMode enabled for debug build")
        }

        // Skip RNS auto-init in service process or test environment
        // Only the main app process should initialize
        val processName = getCurrentProcessName()
        if (processName?.contains(":reticulum") == true || isRunningInTest()) {
            val context = if (isRunningInTest()) "test" else "service"
            android.util.Log.d("ColumbaApplication", "$context process detected ($processName) - skipping auto-initialization")
            return
        }

        android.util.Log.d("ColumbaApplication", "Main app process detected ($processName) - proceeding with auto-initialization")

        // Present incoming calls even when the app is backgrounded or the device is
        // locked: the presenter posts the full-screen-intent notification on
        // CallState.Incoming (issue #1079). Started before backend init because the
        // bound callState flow is safe to observe before the service is ready - it
        // just stays Idle until the service connection syncs state.
        incomingCallPresenter.start()

        // Tell :reticulum whether this process is foregrounded (it decides who owns
        // received-message notifications), and mirror the notification gates it needs.
        // The mirror must be written on every start, not only on change: the service's
        // defaults are permissive, so a previously chosen "hide everything" level would
        // otherwise leak previews on the lock screen until the user touched the setting.
        uiPresencePublisher.start()
        applicationScope.launch {
            runCatching { settingsRepository.syncNotificationMirror() }
                .onFailure {
                    android.util.Log.w("ColumbaApplication", "Notification mirror sync failed: ${it.message}")
                }
        }

        // Preload theme preference into DataStore's in-memory cache
        // This eliminates theme flash on app startup by ensuring the theme is cached
        // before MainActivity renders. Combined with SplashScreen API for zero-flash UX.
        applicationScope.launch {
            try {
                settingsRepository.themePreferenceFlow.first()
                android.util.Log.d("ColumbaApplication", "Theme preference preloaded and cached")
            } catch (e: Exception) {
                android.util.Log.w(
                    "ColumbaApplication",
                    "Failed to preload theme preference (will use default): ${e.message}",
                )
            }
        }

        // Build the MDI name→codepoint table off the main thread, before any screen first
        // touches it. First access compiles ~7,188 hand-written entries; reached from the icon
        // picker's composition instead, that work freezes the main thread (COLUMBA-FC).
        // MaterialDesignIcons.prewarm only reads process-local memory — Default is enough.
        applicationScope.launch {
            network.columba.app.ui.theme.MaterialDesignIcons.prewarm()
        }

        // Clean up old temp files from previous sessions (attachments, share_images)
        // Run on IO dispatcher to avoid blocking main thread with file operations
        applicationScope.launch(Dispatchers.IO) {
            network.columba.app.util.FileUtils
                .cleanupAllTempFiles(this@ColumbaApplication)
        }

        // Migrate unencrypted identity keys to encrypted storage (one-time, idempotent),
        // then scrub any stale plaintext identity_<hash> files. The migration reads those
        // same files for upgraders whose keys were only on disk, so the scrub MUST run
        // after the migration completes — otherwise a lost race deletes the only copy of
        // the private key and the identity is permanently gone.
        //
        // The scrub itself removes forensic liability: the native stack now gets the key
        // in memory via ReticulumConfig.deliveryIdentityKey; the disk copies are dead
        // weight. Best-effort zero-overwrite + delete — true secure erase isn't achievable
        // on wear-levelled / journalled storage, but we remove the dangling-reference risk.
        applicationScope.launch(Dispatchers.IO) {
            // Gate the scrub on full migration success. If migration throws, returns
            // Result.failure, or reports any per-identity failureCount > 0, the on-disk
            // identity_<hash> files are still the only copy of the key for at least one
            // identity — deleting them here would permanently destroy it on upgraders
            // hitting a transient Keystore or DB error on first boot.
            val migrationSucceeded =
                try {
                    val result = identityRepository.runEncryptionMigration()
                    result.isSuccess && (result.getOrNull()?.failureCount ?: 1) == 0
                } catch (e: Exception) {
                    android.util.Log.e("ColumbaApplication", "Identity key encryption migration failed", e)
                    false
                }
            if (!migrationSucceeded) {
                android.util.Log.w(
                    "ColumbaApplication",
                    "Skipping stale identity file scrub - encryption migration did not fully succeed",
                )
                return@launch
            }
            // Skip scrub if the active identity requires a password — in that case
            // ColumbaApplication can't decrypt the key at startup (no UI prompt yet),
            // so the on-disk identity file is still the only usable fallback for
            // handing the identity to the native stack. Deleting it silently rotates
            // the user onto a fresh ephemeral identity.
            if (anyActiveIdentityRequiresPassword()) {
                android.util.Log.w(
                    "ColumbaApplication",
                    "Skipping stale identity file scrub - active identity is password-protected",
                )
                return@launch
            }
            try {
                val reticulumDir = java.io.File(filesDir, "reticulum")
                // Both layouts are now write-free in normal operation — the
                // createIdentityWithName / importIdentityFile refactor returns
                // the key via ReticulumConfig.deliveryIdentityKey in memory.
                // These scrub passes exist purely to clean up stale files left
                // by earlier builds on upgrade:
                //   - reticulum/identity_<hash>   (pre-#785 flat layout)
                //   - reticulum/identities/<hash> (post-#785, pre-this-refactor)
                // The reticulum-kt FileMigrator handles the LXMF per-destination
                // ratchet directory (reticulum/lxmf/ratchets/) upstream.
                val staleIdentityFiles =
                    (reticulumDir.listFiles { f -> f.isFile && f.name.startsWith("identity_") } ?: emptyArray()) +
                        (java.io.File(reticulumDir, "identities").listFiles { f -> f.isFile } ?: emptyArray())
                staleIdentityFiles.forEach { f ->
                    runCatching { f.writeBytes(ByteArray(f.length().toInt())) }
                    if (f.delete()) {
                        android.util.Log.i(
                            "ColumbaApplication",
                            "Removed stale identity file: ${f.parentFile?.name}/${f.name}",
                        )
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("ColumbaApplication", "Stale identity file cleanup failed: ${e.message}")
            }
        }

        // Register existing companion device associations (Android 12+)
        // This ensures RNodeCompanionService is bound when associated devices connect,
        // even for associations created before this code was added
        // Run on IO dispatcher to avoid blocking main thread with system service calls
        applicationScope.launch(Dispatchers.IO) {
            registerExistingCompanionDevices()
        }

        // Mutable-closure registration for `alternativeRelayHandler` and
        // `onServiceNeedsInitialization` was removed in A.10 — the legacy
        // protocol interface declared these as `var` with
        // no-op default setters, and no production implementation ever
        // overrode them, so the assignments were dead code. The plan's
        // replacement is explicit `register*Handler` / `register*Listener`
        // AIDL callbacks on `RnsCore`, to be added when the native backend
        // actually wires propagation failover and rebind-reinit invocation
        // sites (Phase B alongside the python flavor restoration). See
        // `rns-dual-build-handoff.md` for the deviation rationale.

        // Mirror the protocol's networkStatus into the :reticulum service process so the
        // foreground notification stays in sync. Post-A.10 the protocol lives in :reticulum
        // and `rnsCore` here is the AIDL-proxied BoundRnsCore — its networkStatus republishes
        // upstream via flatMapLatest, so this collector survives binder-death + START_STICKY
        // recovery without resubscribing. We still persist via cross-process prefs so that if
        // Android kills and restarts :reticulum, onCreate() can restore the correct initial
        // text instead of defaulting to SHUTDOWN / "Disconnected".
        applicationScope.launch {
            rnsCore.networkStatus.collect { status ->
                val serviceStatus = networkStatusToServiceString(status)
                // applicationScope runs on Dispatchers.Default; commit() is a synchronous
                // disk write, so move the persistence hop to IO to keep StrictMode quiet
                // in debug builds. updateServiceNotification itself just dispatches an
                // Intent and can stay on the collector's context.
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    serviceSettingsAccessor.saveLastNetworkStatus(serviceStatus)
                }
                updateServiceNotification(serviceStatus)
            }
        }

        // App lock: evaluate on cold start (process-lifecycle callbacks handle
        // subsequent foreground/background transitions).
        applicationScope.launch { appLockController.recomputeLock() }

        // Observe Android transport changes (Wi-Fi/Ethernet ↔ cellular ↔ none) so per-interface
        // network restrictions are re-applied on carrier transitions. Independent of the Reticulum
        // init pipeline above — fires whenever the OS reports a transport change, and reloads
        // the filtered enabled set into the native stack. Safe to start before Reticulum is ready
        // (early `reloadInterfaces` calls just log a failure and the next transport change wins).
        interfaceTransportObserver.start(applicationScope)

        // Auto-recovery for #1127: on restart-gated (python) backends, re-apply the
        // interface set if the stack comes up READY but missing enabled interfaces
        // after a transport transition (profile-swap / network-gap restart). No-op
        // on hot-reload (kotlin) backends and while the stack is healthy.
        rnsTransportRecoveryManager.start()

        runDeferredRnsInit()
    }

    /** Set when auto-init bailed on the password gate and still needs resuming. */
    @Volatile
    private var rnsInitDeferred = false

    /**
     * Resume auto-init that the startup password gate deferred. A no-op when
     * Reticulum already initialized normally (and may still be running):
     * initialize()'s success path commits pending discovery settings as the
     * startup snapshot, so replaying it after a warm unlock would silently
     * apply edits the user never pressed Apply on.
     */
    fun resumeDeferredRnsInit() {
        if (rnsInitDeferred) {
            rnsInitDeferred = false
            runDeferredRnsInit()
        }
    }

    /**
     * Auto-initialize Reticulum from the database config.
     *
     * Extracted from onCreate so the lock screen can resume init after a
     * password-protected identity is unlocked: the password gate inside defers
     * auto-init until the key can be decrypted, and the unlock flow is the only
     * way back. [resumeDeferredRnsInit] is invoked by AppUnlockViewModel on a
     * successful unlock.
     */
    fun runDeferredRnsInit() {
        applicationScope.launch {
            try {
                // Check if we're in the middle of applying config changes
                val isApplyingConfig = configApplyFlagManager.isApplyingConfig()

                if (isApplyingConfig) {
                    android.util.Log.d("ColumbaApp", "Config apply flag set - checking service...")
                    // Bind to service to check status
                    // bindService() was a legacy no-op on the kotlin backend

                    // Check if service is actually being configured, or if the flag is stale
                    // from a crashed/failed previous config apply
                    // Use timeout to prevent ANR if service is slow
                    val status =
                        withTimeoutOrNull(IPC_TIMEOUT_MS) {
                            // getStatus() was a legacy no-op returning "ready" on kotlin
                            // backend — the legacy "READY" string comparison below never
                            // matched, so this is dead-code branch on the current backend.
                            // Phase B's python flavor must re-add a real status check.
                            null

                        }
                    android.util.Log.d("ColumbaApplication", "Service status with config flag set: $status")

                    if (configApplyFlagManager.isStaleFlag(status)) {
                        // Service is not running/ready - the flag is stale from a failed config apply
                        // Clear it and proceed with normal initialization
                        android.util.Log.w(
                            "ColumbaApp",
                            "Stale config flag (status: $status) - clearing",
                        )
                        configApplyFlagManager.clearFlag()
                        // Fall through to normal initialization below
                    } else {
                        // Service is INITIALIZING or READY - InterfaceConfigManager is handling it
                        android.util.Log.d("ColumbaApplication", "Config apply in progress - skipping auto-init")
                        return@launch
                    }
                }

                // Bind to service first (skip if already bound above for config flag check)
                if (!isApplyingConfig) {
                    // bindService() was a legacy no-op on the kotlin backend
                }
                android.util.Log.d("ColumbaApplication", "Successfully bound to ReticulumService")

                // Start PropagationNodeManager early so relay is synced to the native
                // stack ASAP. This allows PROPAGATED sends to work before full
                // initialization completes.
                propagationNodeManager.start()
                android.util.Log.d("ColumbaApplication", "PropagationNodeManager started early (relay sync)")

                // Start telemetry settings observation early so map UI state
                // (collector address + send/request toggles) is available even if
                // startup exits early while service is INITIALIZING/RESTARTING.
                telemetryCollectorManager.start()
                android.util.Log.d("ColumbaApplication", "TelemetryCollectorManager started early after bind")

                // Check if service is already initialized (handle service process surviving app restart)
                // Use timeout to prevent ANR if service is slow
                // getStatus() was a legacy no-op returning "ready" on kotlin backend —
                // the legacy "READY" comparison below never matched (case sensitivity), so
                // this entire "already initialized" branch was dead code on the kotlin
                // backend. Always fall through to fresh initialization. Phase B's python
                // flavor must wire a real service-status probe when it lands.
                val currentStatus: String? = null
                android.util.Log.d("ColumbaApplication", "Service status after binding: $currentStatus")

                if (currentStatus == "READY") {
                    android.util.Log.d("ColumbaApplication", "Service already initialized and ready")

                    // Verify service identity matches database active identity
                    // This catches mismatches from interrupted identity switches or data imports
                    val serviceIdentity =
                        withTimeoutOrNull(IPC_TIMEOUT_MS) {
                            rnsLxmf
                                .getLxmfIdentity()
                                .getOrNull()
                        }
                    val verificationResult = serviceIdentityVerifier.verify(serviceIdentity)

                    if (!verificationResult.isMatch) {
                        android.util.Log.w(
                            "ColumbaApplication",
                            "Identity mismatch detected! Service: ${verificationResult.serviceIdentityHash?.take(8)}..., " +
                                "DB: ${verificationResult.dbIdentityHash?.take(8)}... - forcing reinitialization",
                        )
                        // Fall through to initialization code below to fix the mismatch
                    } else {
                        android.util.Log.d(
                            "ColumbaApplication",
                            "Identity verified (${verificationResult.dbIdentityHash?.take(8) ?: "none"}...) - reconnecting",
                        )
                        // Identity matches - reconnect collectors and managers
                        messageCollector.startCollecting()
                        autoAnnounceManager.start()
                        identityResolutionManager.start(applicationScope)
                        propagationNodeManager.start()
                        telemetryCollectorManager.start()
                        applySavedIncomingMessageSizeLimit()
                        android.util.Log.d(
                            "ColumbaApplication",
                            "MessageCollector, AutoAnnounceManager, IdentityResolutionManager, PropagationNodeManager, TelemetryCollectorManager started",
                        )
                        return@launch
                    }
                } else if (currentStatus != "SHUTDOWN" &&
                    currentStatus != null &&
                    !currentStatus.startsWith("ERROR:")
                ) {
                    // Service is in INITIALIZING or RESTARTING state - wait for it
                    android.util.Log.d("ColumbaApplication", "Service is $currentStatus - waiting for completion")
                    return@launch
                }

                // Service is SHUTDOWN or ERROR - need to initialize
                android.util.Log.d("ColumbaApplication", "Service needs initialization (status: $currentStatus)")

                // Capture before loading startup config so any apply that finishes
                // while config is being read makes this startup write stale.
                val startupApplyRevision = interfaceConfigManager.currentApplyRevision()

                // Load all configuration from database in parallel for faster startup
                android.util.Log.d("ColumbaApplication", "Loading configuration from database (parallel)...")
                val startupConfig = startupConfigLoader.loadConfig()
                val enabledInterfaces = startupConfig.interfaces
                val activeIdentity = startupConfig.identity

                // Password-protected identity: we can't decrypt the key without a
                // password prompt. Bailing out here keeps the existing identity file
                // usable as a future unlock-flow input rather than silently booting
                // a fresh ephemeral identity that severs contact with the user's
                // peers. TODO: wire an unlock screen that resumes this init path.
                // Fail safe on a DB/Keystore error: a thrown requiresPassword would
                // otherwise escape to the outer catch and get logged as "Failed to bind
                // to ReticulumService" — the real failure is a DB query, and we want to
                // skip init in that case rather than power on with the wrong identity.
                if (activeIdentity != null &&
                    runCatching {
                        identityRepository.requiresPassword(activeIdentity.identityHash)
                    }.getOrDefault(true) &&
                    // A password-verified unlock (LockScreen password field) leaves
                    // the verified key cached; init may proceed without re-prompting.
                    !identityRepository.hasCachedKey(activeIdentity.identityHash)
                ) {
                    android.util.Log.w(
                        "ColumbaApplication",
                        "Active identity ${activeIdentity.identityHash.take(8)}... is password-protected " +
                            "(or password status unreadable) - skipping auto-init until unlock",
                    )
                    rnsInitDeferred = true
                    return@launch
                }

                val preferOwnInstance = startupConfig.preferOwn
                val rpcKey = startupConfig.rpcKey
                val transportNodeEnabled = startupConfig.transport
                val discoverInterfaces = startupConfig.discoverInterfaces
                val autoconnectDiscoveredCount = startupConfig.autoconnectDiscoveredCount
                val autoconnectInterfaceMode = startupConfig.autoconnectInterfaceMode
                // The compare-and-clear baseline MUST be the exact values the config
                // above was built from (read inside loadConfig()), not a separate
                // DataStore read. A separate read - whether before or after loadConfig()
                // - leaves a window where a setter saves a newer value: a read AFTER
                // captures it (wrongly clearing the pending flag), a read BEFORE misses
                // it (wrongly keeping Apply visible for a change Reticulum already
                // started with). Sourcing the baseline from startupConfig eliminates
                // both windows.
                val autoconnectCountAtStart = startupConfig.autoconnectDiscoveredCountRaw
                val autoconnectModeAtStart = startupConfig.autoconnectInterfaceMode
                android.util.Log.d("ColumbaApplication", "Loaded ${enabledInterfaces.size} enabled interface(s)")
                android.util.Log.d("ColumbaApplication", "Prefer own instance: $preferOwnInstance")
                android.util.Log.d("ColumbaApplication", "Transport node enabled: $transportNodeEnabled")
                android.util.Log.d("ColumbaApplication", "Discover interfaces: $discoverInterfaces, autoconnect: $autoconnectDiscoveredCount")

                val displayName = activeIdentity?.displayName
                val deliveryKey = decryptDeliveryKey(activeIdentity)

                // Bail before Reticulum init if we have an active identity in Room but
                // couldn't produce its key bytes. Proceeding would start the native stack
                // with NativeIdentity.create() (a fresh ephemeral identity) while Room
                // still has the original active — the mismatch is invisible post-init
                // because the service check only asserts `existingActive != null`. Most
                // common cause: first-launch race where decryptDeliveryKey runs before
                // runEncryptionMigration has populated the Keystore-wrapped blob.
                if (activeIdentity != null && deliveryKey == null) {
                    android.util.Log.e(
                        "ColumbaApplication",
                        "Active identity ${activeIdentity.identityHash.take(8)}... present but key decryption " +
                            "returned null - skipping init to avoid silently substituting a fresh identity",
                    )
                    // Raise the unlock flag so the UI routes to IdentityUnlockScreen
                    // instead of showing a broken chats tab. Most common cause is an
                    // Auto Backup restore on a new device — the encrypted key blob
                    // came back but the Keystore AES key that produced it didn't.
                    settingsRepository.setNeedsIdentityUnlock(true)
                    return@launch
                }
                // Clear any stale flag from a previous failed boot.
                settingsRepository.setNeedsIdentityUnlock(false)

                // Auto-initialize Reticulum with config from database
                android.util.Log.d("ColumbaApplication", "Auto-initializing Reticulum...")
                val config =
                    ReticulumConfig(
                        storagePath = filesDir.absolutePath + "/reticulum",
                        enabledInterfaces = enabledInterfaces,
                        deliveryIdentityKey = deliveryKey,
                        displayName = displayName,
                        logLevel = LogLevel.DEBUG,
                        allowAnonymous = false,
                        preferOwnInstance = preferOwnInstance,
                        rpcKey = rpcKey,
                        enableTransport = transportNodeEnabled,
                        shareInstanceHosting = startupConfig.shareInstanceHosting,
                        // RNS 1.6.0 announce ingress filter. Discovery aspect
                        // is forced through while interface discovery is on:
                        // RNS's own discovery handler registers that aspect
                        // and dropping it breaks AutoInterface peering.
                        announceFilterEnabled = startupConfig.announceFilterEnabled,
                        announceFilterWhileHosting = startupConfig.announceFilterWhileHosting,
                        announceFilterAllowNodes = startupConfig.announceFilterAllowNodes,
                        announceFilterAllowCalls = startupConfig.announceFilterAllowCalls,
                        announceFilterAllowDiscovery =
                            startupConfig.announceFilterAllowDiscovery || discoverInterfaces,
                        announceFilterCustomAspects = startupConfig.announceFilterCustomAspects,
                        announceFilterMaxHops = startupConfig.announceFilterMaxHops,
                        discoverInterfaces = discoverInterfaces,
                        autoconnectDiscoveredInterfaces = autoconnectDiscoveredCount,
                        autoconnectIfacOnly = startupConfig.autoconnectIfacOnly,
                        autoconnectInterfaceMode = autoconnectInterfaceMode,
                        // Prime the backend's delivery gate with the persisted
                        // limit at startup, before any delivery is possible
                        // (columba#1106 startup window)
                        incomingMessageSizeLimitKb =
                            settingsRepository.getIncomingMessageSizeLimitKb().toLong(),
                    )

                rnsCore
                    .initialize(config)
                    .onSuccess {
                        android.util.Log.i("ColumbaApplication", "Reticulum initialized successfully")

                        // Belt-and-braces: the config already primed the backend's
                        // delivery gate at startup (columba#1106); re-pushing the
                        // persisted value covers the reconnect-to-running-backend
                        // path where the backend outlived a settings change.
                        applySavedIncomingMessageSizeLimit()

                        // Publish a sanitized snapshot so :reticulum can self-init after
                        // OOM/force-stop restart when UI isn't around. Versioned against
                        // successful Apply & Restart so a newer live config wins if the
                        // two paths overlap; identity key is stripped for on-demand decrypt.
                        val snapshotWritten =
                            interfaceConfigManager.confirmStartupSnapshot(
                                config = config,
                                identityHashHex = activeIdentity?.identityHash,
                                expectedRevision = startupApplyRevision,
                            )
                        if (!snapshotWritten) {
                            android.util.Log.w(
                                "ColumbaApplication",
                                "Startup snapshot skipped — a newer applied configuration owns the snapshot",
                            )
                            val repaired = interfaceConfigManager.retryPersistLiveSnapshot()
                            if (repaired) {
                                android.util.Log.i(
                                    "ColumbaApplication",
                                    "Live configuration snapshot repaired after startup persistence check",
                                )
                            } else {
                                android.util.Log.w(
                                    "ColumbaApplication",
                                    "Live configuration snapshot still unpersisted after startup persistence check",
                                )
                            }
                        }

                        // Persist shared instance status so the Settings UI banner reflects
                        // the actual transport mode. Without this write the
                        // `isSharedInstance` DataStore flag is only ever touched by unit
                        // tests, so the banner always shows "Using Columba's Own Instance"
                        // even when connected to a shared instance (e.g. reticulum-android
                        // or Sideband on 127.0.0.1:37428) - and after a toggle-off restart
                        // the banner/toggle snap back to "own instance" and look stuck.
                        // This is the cold-start counterpart of the same check in
                        // InterfaceConfigManager.applyInterfaceChanges(); both call
                        // SharedInstanceStatus.persist() so they cannot drift apart.
                        // Best-effort: a failure here must not fail app startup.
                        SharedInstanceStatus.persist(rnsTransportAdmin, settingsRepository)

                        // A successful cold start rebuilds the Reticulum config from
                        // the saved autoconnect count + mode (see config above), so a
                        // deferred discovery change left pending before this start is
                        // now in effect. Clear the persisted pending-restart flag so
                        // reopening the discovery screen doesn't offer a stale Apply
                        // that would needlessly restart Reticulum and drop
                        // connections.
                        //
                        // The compare and the clear happen in ONE atomic DataStore
                        // edit: a setter that saves a newer value (with
                        // pending=true) while the (suspended) initialize call ran must
                        // keep its Apply action, and a separate read-then-clear would
                        // race it. The baseline is the raw DataStore values startup
                        // read BEFORE initialize (the values the config was built
                        // from). Best-effort: must not fail startup.
                        clearPendingDiscoveryRestartIfUnchanged(
                            countAtStart = autoconnectCountAtStart,
                            modeAtStart = autoconnectModeAtStart,
                            context = "Cold-start init applied",
                        )

                        // networkStatus.collect (set up earlier) already pushes
                        // ACTION_UPDATE_NOTIFICATION when status transitions to READY, so no
                        // explicit call is needed here.

                        // Battery optimization exemption is now handled in OnboardingPagerScreen
                        // for new users, and via Settings for existing users

                        ensureIdentityRegisteredInRoom(displayName)

                        restorePeerIdentities(rnsCore)
                        restoreBlockedPeerIgnores(rnsCore)

                        // Start the message collector service after Reticulum is ready
                        messageCollector.startCollecting()
                        autoAnnounceManager.start()
                        identityResolutionManager.start(applicationScope)
                        propagationNodeManager.start()
                        telemetryCollectorManager.start()
                        android.util.Log.d(
                            "ColumbaApplication",
                            "MessageCollector, AutoAnnounceManager, IdentityResolutionManager, PropagationNodeManager, TelemetryCollectorManager started",
                        )
                    }.onFailure { error ->
                        if (error.isRunningConfigConflict()) {
                            if (startupConflictReconciliationStarted) {
                                android.util.Log.w(
                                    "ColumbaApplication",
                                    "Startup conflict reconciliation already started this process — not retrying",
                                )
                            } else {
                                startupConflictReconciliationStarted = true
                                handleStartupConfigConflict(
                                    autoconnectCountAtStart = autoconnectCountAtStart,
                                    autoconnectModeAtStart = autoconnectModeAtStart,
                                    startupApplyRevision = startupApplyRevision,
                                )
                            }
                        } else {
                            android.util.Log.e("ColumbaApplication", "Failed to initialize Reticulum: ${error.message}", error)
                        }
                    }
            } catch (e: Exception) {
                android.util.Log.e("ColumbaApplication", "Failed to bind to ReticulumService", e)
            }
        }
    }

    override fun onTerminate() {
        super.onTerminate()

        // Stop auto-announce manager, message collection, and identity resolution
        autoAnnounceManager.stop()
        messageCollector.stopCollecting()
        identityResolutionManager.stop()
        interfaceTransportObserver.stop()
        rnsTransportRecoveryManager.stop()

        // Shutdown and unbind from service when app terminates
        applicationScope.launch {
            try {
                rnsCore.shutdown()
            } catch (e: Exception) {
                android.util.Log.e("ColumbaApplication", "Error shutting down Reticulum", e)
            }
            // unbindService() was a legacy no-op on the kotlin backend
        }
    }

    private fun Throwable.isRunningConfigConflict(): Boolean =
        (this as? RnsException)?.error is RnsError.RunningConfigConflict

    private suspend fun handleStartupConfigConflict(
        autoconnectCountAtStart: Int,
        autoconnectModeAtStart: String?,
        startupApplyRevision: Long,
    ) {
        var appliedDiscoveryReported = false
        var appliedDiscoveryCount = autoconnectCountAtStart
        var appliedDiscoveryMode = autoconnectModeAtStart
        val onAppliedConfig: (Int, String?) -> Unit = { count, mode ->
            appliedDiscoveryReported = true
            appliedDiscoveryCount = count
            appliedDiscoveryMode = mode
        }
        val outcome =
            startupConfigReconciler.reconcile(
                expectedRevision = startupApplyRevision,
                onAppliedConfig = onAppliedConfig,
            )
        when (outcome) {
            StartupConfigReconciler.Outcome.APPLIED ->
                finishReconciliation(
                    finalOutcome = outcome,
                    appliedDiscoveryReported = true,
                    appliedDiscoveryCount = appliedDiscoveryCount,
                    appliedDiscoveryMode = appliedDiscoveryMode,
                )
            StartupConfigReconciler.Outcome.SKIPPED_NEWER_APPLY -> {
                startupConflictReconciled = true
                logTerminalOutcome(outcome)
            }
            StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION -> {
                // Keep the call/transfer alive; start app collectors so the app is usable
                // with the running stack. Do NOT publish the conflicting startup config.
                android.util.Log.w(
                    "ColumbaApplication",
                    "Startup config mismatch deferred during active session — keeping running stack",
                )
                startCollectorsForDeferredStartupConflict()
                val finalOutcome =
                    startupConfigReconciler.reconcileDeferred(
                        expectedRevision = startupApplyRevision,
                        onAppliedConfig = onAppliedConfig,
                    )
                finishReconciliation(
                    finalOutcome = finalOutcome,
                    appliedDiscoveryReported = appliedDiscoveryReported,
                    appliedDiscoveryCount = appliedDiscoveryCount,
                    appliedDiscoveryMode = appliedDiscoveryMode,
                )
            }
            StartupConfigReconciler.Outcome.SKIPPED_APPLY_IN_PROGRESS -> {
                android.util.Log.i(
                    "ColumbaApplication",
                    "Explicit config apply in progress — waiting for its completion before reconsidering",
                )
                val finalOutcome =
                    startupConfigReconciler.reconcileDeferred(
                        expectedRevision = startupApplyRevision,
                        onAppliedConfig = onAppliedConfig,
                    )
                finishReconciliation(
                    finalOutcome = finalOutcome,
                    appliedDiscoveryReported = appliedDiscoveryReported,
                    appliedDiscoveryCount = appliedDiscoveryCount,
                    appliedDiscoveryMode = appliedDiscoveryMode,
                )
            }
            StartupConfigReconciler.Outcome.FAILED -> {
                startupConflictReconciled = true
                logTerminalOutcome(outcome)
            }
        }
    }

    private suspend fun finishReconciliation(
        finalOutcome: StartupConfigReconciler.Outcome,
        appliedDiscoveryReported: Boolean,
        appliedDiscoveryCount: Int,
        appliedDiscoveryMode: String?,
    ) {
        when (finalOutcome) {
            StartupConfigReconciler.Outcome.APPLIED -> {
                startupConflictReconciled = true
                logTerminalOutcome(finalOutcome)
                clearPendingDiscoveryRestartIfUnchanged(
                    countAtStart = appliedDiscoveryCount,
                    modeAtStart = appliedDiscoveryMode,
                    context = "Corrective startup apply completed",
                )
                ensureIdentityRegisteredInRoom(null)
            }
            StartupConfigReconciler.Outcome.SKIPPED_NEWER_APPLY -> {
                startupConflictReconciled = true
                logTerminalOutcome(finalOutcome)
            }
            StartupConfigReconciler.Outcome.FAILED -> {
                startupConflictReconciled = true
                logTerminalOutcome(finalOutcome)
            }
            StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION,
            StartupConfigReconciler.Outcome.SKIPPED_APPLY_IN_PROGRESS,
            -> {
                // Bounded attempts exhausted while still deferred; leave the pending
                // correction unresolved rather than claiming reconciliation completed.
                android.util.Log.w(
                    "ColumbaApplication",
                    "Startup config reconciliation still deferred after bounded attempts — keeping running stack",
                )
            }
        }
        if (appliedDiscoveryReported && finalOutcome != StartupConfigReconciler.Outcome.APPLIED) {
            android.util.Log.w(
                "ColumbaApplication",
                "Corrective apply reported discovery values before failing; keeping startup discovery baseline",
            )
        }
    }

    private suspend fun logTerminalOutcome(outcome: StartupConfigReconciler.Outcome) {
        when (outcome) {
            StartupConfigReconciler.Outcome.APPLIED ->
                android.util.Log.i("ColumbaApplication", "Startup config reconciled via corrective apply")
            StartupConfigReconciler.Outcome.SKIPPED_NEWER_APPLY ->
                android.util.Log.i(
                    "ColumbaApplication",
                    "A newer successful apply already owns the startup snapshot — skipping corrective apply",
                )
            StartupConfigReconciler.Outcome.FAILED ->
                android.util.Log.e(
                    "ColumbaApplication",
                    "Corrective apply for startup config conflict failed — backend may already be shut down",
                )
            StartupConfigReconciler.Outcome.SKIPPED_ACTIVE_SESSION,
            StartupConfigReconciler.Outcome.SKIPPED_APPLY_IN_PROGRESS,
            -> android.util.Log.w("ColumbaApplication", "Startup reconciliation deferred ($outcome)")
        }
    }

    private suspend fun startCollectorsForDeferredStartupConflict() {
        applySavedIncomingMessageSizeLimit()
        try {
            SharedInstanceStatus.persist(rnsTransportAdmin, settingsRepository)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ColumbaApplication", "Failed to persist shared instance status", e)
        }
        restorePeerIdentities(rnsCore)
        restoreBlockedPeerIgnores(rnsCore)
        messageCollector.startCollecting()
        autoAnnounceManager.start()
        identityResolutionManager.start(applicationScope)
        propagationNodeManager.start()
        telemetryCollectorManager.start()
    }

    private suspend fun clearPendingDiscoveryRestartIfUnchanged(
        countAtStart: Int,
        modeAtStart: String?,
        context: String,
    ) {
        try {
            val stillUnchanged =
                settingsRepository.clearPendingDiscoveryRestartIfUnchanged(
                    countAtStart = countAtStart,
                    modeAtStart = modeAtStart,
                )
            if (!stillUnchanged) {
                android.util.Log.d(
                    "ColumbaApplication",
                    "$context but a newer discovery change is pending; keeping Apply visible",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ColumbaApplication", "$context — failed to clear pending discovery flag", e)
        }
    }

    private fun ensureIdentityRegisteredInRoom(displayName: String?) {
        // On the native path, the identity exists only in reticulum-kt's memory —
        // Columba's Room DB needs it for conversations, messages, and contacts.
        applicationScope.launch(Dispatchers.IO) {
            try {
                val existingActive = identityRepository.getActiveIdentitySync()
                if (existingActive != null) {
                    android.util.Log.d("ColumbaApplication", "Active identity already in Room: ${existingActive.identityHash.take(8)}")
                } else {
                    // No active identity in Room — create one from the native stack
                    val identity = rnsLxmf.getLxmfIdentity().getOrNull()
                    val destination = rnsLxmf.getLxmfDestination().getOrNull()
                    val idHash = identity?.hash?.let { HexCodec.encode(it) }
                    val destHash = destination?.hash?.let { HexCodec.encode(it) }

                    if (idHash != null && destHash != null) {
                        // Get the full 64-byte keypair directly from the protocol
                        // (bypasses the Columba model which only carries 32-byte sigPrv)
                        val keyData = rnsCore.getFullIdentityKey()

                        val result =
                            identityRepository.createIdentity(
                                identityHash = idHash,
                                displayName = displayName ?: "Anonymous Peer",
                                destinationHash = destHash,
                                filePath = "", // No raw file on native path
                                keyData = keyData,
                            )
                        if (result.isSuccess) {
                            identityRepository.switchActiveIdentity(idHash)
                            android.util.Log.i(
                                "ColumbaApplication",
                                "Created active identity in Room: ${idHash.take(8)} (key encrypted: ${keyData != null})",
                            )
                        } else {
                            android.util.Log.e("ColumbaApplication", "Failed to create identity in Room: ${result.exceptionOrNull()}")
                        }
                    } else {
                        // Fallback: try legacy file-based migration
                        identityRepository.migrateDefaultIdentityIfNeeded(idHash, destHash)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("ColumbaApplication", "Error ensuring identity in Room", e)
            }
        }
    }

    /**
     * Push the persisted incoming-message size limit to the protocol stack.
     *
     * Primary startup coverage comes from [ReticulumConfig.incomingMessageSizeLimitKb]
     * (primed by the backend before its delivery destination becomes reachable);
     * this push covers the reconnect-to-running-backend path and any drift
     * between the backend's startup value and the current persisted setting.
     * Called on both backend-ready paths: fresh init and reconnect.
     */
    private fun applySavedIncomingMessageSizeLimit() {
        applicationScope.launch(Dispatchers.IO) {
            runCatching {
                val limitKb = settingsRepository.getIncomingMessageSizeLimitKb()
                rnsLxmf.setIncomingMessageSizeLimit(limitKb)
                android.util.Log.d(
                    "ColumbaApplication",
                    "Applied saved incoming message size limit: ${limitKb}KB",
                )
            }.onFailure { e ->
                android.util.Log.w("ColumbaApplication", "Failed to apply saved incoming message size limit", e)
            }
        }
    }

    /**
     * Map the protocol's sealed NetworkStatus to the string vocabulary that
     * ServiceNotificationManager.getStatusTexts already branches on.
     */
    private fun networkStatusToServiceString(status: network.columba.app.rns.api.model.NetworkStatus): String =
        when (status) {
            is network.columba.app.rns.api.model.NetworkStatus.READY -> "READY"
            is network.columba.app.rns.api.model.NetworkStatus.INITIALIZING -> "INITIALIZING"
            is network.columba.app.rns.api.model.NetworkStatus.CONNECTING -> "CONNECTING"
            is network.columba.app.rns.api.model.NetworkStatus.SHUTDOWN -> "SHUTDOWN"
            is network.columba.app.rns.api.model.NetworkStatus.ERROR -> "ERROR:${status.message}"
        }

    /**
     * Send a network status update to the service process to refresh
     * the foreground notification text.
     */
    private fun updateServiceNotification(status: String) {
        try {
            val intent =
                android.content.Intent(this, network.columba.app.rns.host.ReticulumService::class.java).apply {
                    action = network.columba.app.rns.host.ReticulumService.ACTION_UPDATE_NOTIFICATION
                    putExtra(network.columba.app.rns.host.ReticulumService.EXTRA_NETWORK_STATUS, status)
                }
            // startForegroundService also spins up the :reticulum process if it isn't running.
            // ReticulumService.onStartCommand guards on ::managers.isInitialized and returns
            // START_STICKY if onCreate hasn't finished, so an ACTION_UPDATE_NOTIFICATION
            // delivered during that brief window is dropped. Because this function now fires
            // for every networkStatus transition (including early SHUTDOWN / INITIALIZING /
            // CONNECTING emissions during startup), the drop window can be hit — but
            // ReticulumService.onCreate reads saveLastNetworkStatus back from cross-process
            // prefs before it calls startForeground, so the initial notification still
            // reflects the most recent status even when an early intent was dropped.
            androidx.core.content.ContextCompat
                .startForegroundService(this, intent)
        } catch (e: Exception) {
            android.util.Log.w("ColumbaApplication", "Failed to update service notification: ${e.message}")
        }
    }

    /**
     * Get the current process name.
     * Used to detect if we're running in the main app or service process.
     */
    private fun getCurrentProcessName(): String? =
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            Application.getProcessName()
        } else {
            try {
                val mypid = android.os.Process.myPid()
                val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
                manager.runningAppProcesses?.find { it.pid == mypid }?.processName
            } catch (e: Exception) {
                android.util.Log.w("ColumbaApplication", "Could not determine process name", e)
                null
            }
        }

    /**
     * Detect if we're running in a test environment.
     * Used to skip auto-initialization during instrumented tests.
     */
    private fun isRunningInTest(): Boolean =
        try {
            Class.forName("androidx.test.espresso.Espresso")
            true
        } catch (e: ClassNotFoundException) {
            false
        }

    /**
     * Register existing companion device associations for device presence monitoring.
     * This ensures that RNodeCompanionService is bound when associated devices connect,
     * even for associations that were created before startObservingDevicePresence() was added.
     *
     * Only runs on Android 13+ (API 33+) where CompanionDeviceManager.myAssociations is available.
     */
    internal fun registerExistingCompanionDevices() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
            return
        }

        try {
            val companionDeviceManager =
                getSystemService(android.companion.CompanionDeviceManager::class.java)
                    ?: return

            val associations = companionDeviceManager.myAssociations
            if (associations.isEmpty()) {
                android.util.Log.d("ColumbaApplication", "No companion device associations found")
                return
            }

            android.util.Log.d("ColumbaApplication", "████ COMPANION DEVICE REGISTRATION ████ Found ${associations.size} association(s)")

            for (association in associations) {
                try {
                    observeCompanionPresence(companionDeviceManager, association)
                } catch (e: Exception) {
                    android.util.Log.w(
                        "ColumbaApplication",
                        "Failed to register device presence for association ${association.id}: ${e.message}",
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("ColumbaApplication", "Failed to register companion devices: ${e.message}")
        }
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.TIRAMISU)
    private fun observeCompanionPresence(
        companionDeviceManager: android.companion.CompanionDeviceManager,
        association: android.companion.AssociationInfo,
    ) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.BAKLAVA) {
            // API 36 makes association-id observation the supported path; the
            // String(MAC) overload is deprecated and does not reliably deliver
            // onDevicePresenceEvent.
            val request =
                android.companion.ObservingDevicePresenceRequest
                    .Builder()
                    .setAssociationId(association.id)
                    .build()
            android.util.Log.d(
                "ColumbaApplication",
                "████ REGISTERING OBSERVER ████ id=${association.id} name=${association.displayName}",
            )
            companionDeviceManager.startObservingDevicePresence(request)
            android.util.Log.d(
                "ColumbaApplication",
                "████ OBSERVER REGISTERED ████ id=${association.id}",
            )
        } else {
            val macAddress = association.deviceMacAddress?.toString() ?: return
            android.util.Log.d(
                "ColumbaApplication",
                "████ REGISTERING OBSERVER ████ MAC=$macAddress name=${association.displayName}",
            )
            companionDeviceManager.startObservingDevicePresence(macAddress)
            android.util.Log.d(
                "ColumbaApplication",
                "████ OBSERVER REGISTERED ████ MAC=$macAddress",
            )
        }
    }

    /**
     * True when the currently active identity is password-protected. Used to gate
     * both the stale-file scrub and Reticulum auto-init: without a password prompt
     * we can't decrypt the key, and deleting the on-disk file would silently rotate
     * the user onto a fresh ephemeral identity.
     */
    private suspend fun anyActiveIdentityRequiresPassword(): Boolean {
        // Fail safe: if we can't read the active identity or its password status, assume
        // yes. The caller uses this to decide whether to delete on-disk key files; a
        // transient DB/Keystore error shouldn't let the scrub proceed and potentially
        // destroy the only copy of a password-protected identity.
        val active =
            runCatching { identityRepository.getActiveIdentitySync() }
                .getOrElse { return true }
                ?: return false
        return runCatching {
            identityRepository.requiresPassword(active.identityHash)
        }.getOrDefault(true)
    }

    /**
     * Decrypt the active identity's private key into memory so it can be handed
     * to the native stack without ever writing plaintext to disk. Returns null
     * when no active identity exists (native stack will create a fresh one) or
     * when decryption fails (caller falls back to the same path).
     */
    private suspend fun decryptDeliveryKey(activeIdentity: network.columba.app.data.db.entity.LocalIdentityEntity?): ByteArray? {
        if (activeIdentity == null) {
            android.util.Log.d(
                "ColumbaApplication",
                "decryptDeliveryKey: No active identity found, native stack will create default",
            )
            return null
        }
        android.util.Log.d(
            "ColumbaApplication",
            "decryptDeliveryKey: Active identity: ${activeIdentity.displayName} " +
                "(${activeIdentity.identityHash.take(8)}...)",
        )
        val keyResult = identityKeyProvider.getDecryptedKeyData(activeIdentity.identityHash)
        return keyResult.fold(
            onSuccess = { key ->
                android.util.Log.d(
                    "ColumbaApplication",
                    "decryptDeliveryKey: Decrypted delivery identity key into memory (${key.size} bytes)",
                )
                key
            },
            onFailure = { error ->
                android.util.Log.e(
                    "ColumbaApplication",
                    "decryptDeliveryKey: Could not decrypt identity key: $error",
                )
                null
            },
        )
    }

    /** Helper to restore peer identities in background after Reticulum initialization. */
    private fun restorePeerIdentities(rnsCore: RnsCore) {
        if (!identityRestorationPolicy.shouldStartStartupPeerRestoration) {
            android.util.Log.d(
                "ColumbaApplication",
                "Skipping startup peer identity restoration (RNS_IMPL=${identityRestorationPolicy.rnsImpl})",
            )
            return
        }

        val restorer =
            StartupPeerIdentityRestorer(
                contactRepository = contactRepository,
                conversationRepository = conversationRepository,
            )
        applicationScope.launch(Dispatchers.IO) {
            try {
                restorer.restore(rnsCore, identityRestorationPolicy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ColumbaApplication", "Error restoring peer identities", e)
            }
        }
    }

    /**
     * Helper to re-apply blocked-peer ignores to the LXMF router after Reticulum
     * (re)initialization. The router's `ignored_list` is in-memory only, so a
     * freshly created router starts without the user's blocks; this rebuilds it
     * from `blocked_peers` before the message collector starts, so blocked
     * senders are dropped at the router instead of leaking notifications.
     */
    private suspend fun restoreBlockedPeerIgnores(rnsCore: RnsCore) {
        try {
            val restored =
                network.columba.app.rns.host.persistence.BlockedPeerIgnoreRestorer.restore(rnsCore, database)
            if (restored > 0) {
                android.util.Log.d("ColumbaApplication", "Re-applied $restored blocked destination ignore(s)")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("ColumbaApplication", "Error restoring blocked-peer ignores", e)
        }
    }

}
