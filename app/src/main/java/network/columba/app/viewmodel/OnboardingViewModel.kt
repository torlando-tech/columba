package network.columba.app.viewmodel

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.R
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.data.model.TcpCommunityServer
import network.columba.app.data.model.TcpCommunityServers
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.notifications.NotificationHelper
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.ui.screens.onboarding.ConnectionPrompt
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import network.columba.app.ui.screens.onboarding.OnboardingState
import network.columba.app.util.BatteryOptimizationManager
import network.columba.app.util.CrashReportManager
import network.columba.app.util.getBlePermissions
import javax.inject.Inject

/**
 * ViewModel for managing the multi-page onboarding flow.
 * Handles identity setup, interface selection, and permission requests.
 */
@HiltViewModel
class OnboardingViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val identityRepository: IdentityRepository,
        private val interfaceRepository: InterfaceRepository,
        private val interfaceConfigManager: InterfaceConfigManager,
        private val crashReportManager: CrashReportManager,
        private val notificationHelper: NotificationHelper,
        private val transportAdmin: RnsTransportAdmin,
    ) : ViewModel() {
        companion object {
            private const val TAG = "OnboardingViewModel"
            const val DEFAULT_DISPLAY_NAME = "Anonymous Peer"

            /** Bounded set of distinct community servers tried before giving up. */
            const val MAX_TCP_SERVER_ATTEMPTS = 3
        }

        /**
         * Record that a community TCP server was attempted, so a failed first
         * endpoint can be followed by the next distinct suitable server
         * instead of retrying the same one.
         */
        fun recordTcpServerAttempt(host: String) {
            _state.value = _state.value.copy(tcpAttemptedHosts = _state.value.tcpAttemptedHosts + host)
        }

        /**
         * The next distinct community server not yet attempted, bounded to
         * [MAX_TCP_SERVER_ATTEMPTS] distinct servers. Null when the bounded
         * set is exhausted — the caller then continues offline with the
         * other selected interfaces.
         */
        fun nextCommunityServer(): TcpCommunityServer? {
            val attempted = _state.value.tcpAttemptedHosts
            if (attempted.size >= MAX_TCP_SERVER_ATTEMPTS) return null
            return TcpCommunityServers.servers.firstOrNull { it.host !in attempted }
        }

        private val _state = MutableStateFlow(OnboardingState())
        val state: StateFlow<OnboardingState> = _state.asStateFlow()

        /**
         * True when the active identity's Keystore-wrapped key blob survived a
         * backup restore but the Keystore AES key that produced it did not
         * (Keystore keys are app-UID-bound and don't cross uninstall). Navigation
         * routes to IdentityUnlockScreen so the user can re-import their identity
         * file rather than landing on a chats tab that can't send anything.
         */
        val needsIdentityUnlock: StateFlow<Boolean> =
            settingsRepository.needsIdentityUnlockFlow.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = false,
            )

        /**
         * True once the BLE permission set has been observed fully granted, either by the
         * launcher callback or by an on-resume re-check.
         *
         * This is the only reliable signal that distinguishes "not granted because the user
         * has never been asked" (fresh install) from "not granted because the user revoked
         * the permission in system Settings". `shouldShowRequestPermissionRationale` cannot
         * make that distinction: revoking in Settings clears the user-set flags, so the
         * rationale reads exactly like "never asked". Session-scoped on purpose — losing it
         * on process death only reverts the card to neutral, never to a false "granted".
         */
        private var blePermissionsEverGranted = false

        /**
         * False when the stored message privacy level could not be read, so onboarding
         * exits must not overwrite it with the in-memory default (which reveals text).
         * Set by a successful read or by an explicit user selection.
         */
        private var privacyLevelLoaded = false

        init {
            checkOnboardingStatus()
        }

        /**
         * Check if onboarding has already been completed.
         *
         * Trust the persisted flag alone. A previous heuristic treated "any active
         * identity exists" as evidence of a pre-onboarding upgrade and auto-marked
         * onboarding complete, but the native stack now auto-creates an identity
         * on cold start so that signal fires on fresh installs too and skips the
         * welcome flow. Users upgrading from the brief pre-onboarding window will
         * see onboarding once and can Skip to keep their data.
         */
        private fun checkOnboardingStatus() {
            viewModelScope.launch {
                try {
                    val hasCompleted = settingsRepository.hasCompletedOnboardingFlow.first()
                    // Load the persisted level so re-running onboarding starts from the
                    // user's current choice instead of silently resetting it.
                    val privacyLevel = settingsRepository.notificationPrivacyLevelFlow.first()
                    _state.value =
                        _state.value.copy(
                            isLoading = false,
                            hasCompletedOnboarding = hasCompleted,
                            notificationPrivacyLevel = privacyLevel,
                        )
                    privacyLevelLoaded = true
                    Log.d(TAG, "Onboarding status checked: hasCompleted=$hasCompleted, privacyLevel=${privacyLevel.name}")
                } catch (e: Exception) {
                    Log.e(TAG, "Error checking onboarding status", e)
                    _state.value = _state.value.copy(isLoading = false)
                }
            }
        }

        /**
         * Set the current page index.
         */
        fun setCurrentPage(page: Int) {
            _state.value = _state.value.copy(currentPage = page)
        }

        /**
         * Update the display name as the user types.
         */
        fun updateDisplayName(name: String) {
            _state.value = _state.value.copy(displayName = name, error = null)
        }

        /**
         * Update the anonymous crash reporting opt-in choice. Persisted when onboarding
         * completes (see [completeOnboarding]).
         */
        fun setCrashReportingEnabled(enabled: Boolean) {
            _state.value = _state.value.copy(crashReportingEnabled = enabled)
        }

        /**
         * Update the message privacy choice. Persisted when onboarding completes
         * (see [completeOnboarding]).
         */
        fun setNotificationPrivacyLevel(level: NotificationPrivacyLevel) {
            _state.value = _state.value.copy(notificationPrivacyLevel = level)
            privacyLevelLoaded = true
        }

        /**
         * Toggle an interface type selection.
         */
        fun toggleInterface(interfaceType: OnboardingInterfaceType) {
            val currentSelection = _state.value.selectedInterfaces.toMutableSet()
            if (currentSelection.contains(interfaceType)) {
                currentSelection.remove(interfaceType)
            } else {
                currentSelection.add(interfaceType)
            }
            _state.value = _state.value.copy(selectedInterfaces = currentSelection)
        }

        /**
         * Handle notification permission result.
         */
        fun onNotificationPermissionResult(granted: Boolean) {
            _state.value =
                _state.value.copy(
                    notificationsEnabled = granted,
                    notificationsGranted = granted,
                )
            Log.d(TAG, "Notification permission result: granted=$granted")
        }

        /**
         * Handle BLE permissions result.
         */
        fun onBlePermissionsResult(
            allGranted: Boolean,
            anyDenied: Boolean,
        ) {
            if (allGranted) {
                blePermissionsEverGranted = true
            }
            _state.value =
                _state.value.copy(
                    blePermissionsGranted = allGranted,
                    blePermissionsDenied = anyDenied && !allGranted,
                )
            Log.d(TAG, "BLE permissions result: allGranted=$allGranted, anyDenied=$anyDenied")

            // If permissions were denied, remove BLE from selected interfaces
            if (!allGranted && anyDenied) {
                val currentSelection = _state.value.selectedInterfaces.toMutableSet()
                currentSelection.remove(OnboardingInterfaceType.BLE)
                _state.value = _state.value.copy(selectedInterfaces = currentSelection)
            }
        }

        /**
         * Check current battery optimization status.
         */
        fun checkBatteryOptimizationStatus(context: Context) {
            val isExempt = BatteryOptimizationManager.isIgnoringBatteryOptimizations(context)
            _state.value = _state.value.copy(batteryOptimizationExempt = isExempt)
            Log.d(TAG, "Battery optimization status: exempt=$isExempt")
        }

        /**
         * Re-evaluate the POST_NOTIFICATIONS runtime permission. Used by the
         * onboarding lifecycle observer to refresh the permission card after the
         * user grants the permission via the system Settings UI (the launcher
         * callback path does not fire when the user goes through the
         * "Don't ask again" → app Settings flow).
         *
         * On API < 33 the permission is granted at install time; we mirror that
         * by setting both flags to true.
         */
        fun checkNotificationPermissionStatus(context: Context) {
            val granted =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                } else {
                    true
                }
            _state.value =
                _state.value.copy(
                    notificationsGranted = granted,
                    notificationsEnabled = granted,
                )
            Log.d(TAG, "Notification permission status: granted=$granted")
        }

        /**
         * Re-evaluate the BLE runtime permission set. Mirrors
         * [checkNotificationPermissionStatus] for the BLE card on the
         * ConnectivityPage; covers both the manual-Settings grant flow and the
         * revoke-in-Settings flow, for which the permission launcher callback
         * never fires.
         *
         * Intentionally does NOT mutate selectedInterfaces. The launcher
         * callback path in [onBlePermissionsResult] is the only place that
         * removes BLE from selection on denial — an idempotent on-resume
         * re-check should not undo a user toggle.
         */
        fun checkBlePermissionsStatus(context: Context) {
            val permissions = getBlePermissions()
            val grantedFlags =
                permissions.map {
                    ContextCompat.checkSelfPermission(context, it) ==
                        PackageManager.PERMISSION_GRANTED
                }
            val allGranted = grantedFlags.all { it }
            val anyDenied = grantedFlags.any { !it }
            if (allGranted) {
                blePermissionsEverGranted = true
            }
            // Asymmetric on purpose. Before any full grant has been observed, "not
            // granted" means "not asked yet" (fresh install: BLE runtime perms are
            // never pre-granted), so the flag is left untouched and the card stays
            // neutral. After a full grant has been observed, "not granted" can only
            // mean the user revoked it in system Settings — the one case where the
            // red state must appear even though the launcher never fired.
            // `shouldShowRequestPermissionRationale` is unusable here: revoking in
            // Settings clears the user-set flags, so it reports false for a revoked
            // permission exactly as for a never-asked one (and it needs an Activity).
            val denied =
                when {
                    allGranted -> false
                    blePermissionsEverGranted -> true
                    else -> _state.value.blePermissionsDenied
                }
            _state.value =
                _state.value.copy(
                    blePermissionsGranted = allGranted,
                    blePermissionsDenied = denied,
                )
            Log.d(TAG, "BLE permissions status: allGranted=$allGranted, anyDenied=$anyDenied")
        }

        /**
         * Complete onboarding with all selected settings.
         * Creates interfaces and saves display name.
         *
         * @param onComplete Callback invoked after successful completion
         */
        fun completeOnboarding(onComplete: () -> Unit) {
            if (_state.value.isSaving || submitted) return
            _state.value = _state.value.copy(isSaving = true, error = null, tcpAttemptedHosts = emptySet())
            viewModelScope.launch {
                try {
                    var hasWarnings = false

                    val nameToSave =
                        _state.value.displayName.trim().ifEmpty {
                            DEFAULT_DISPLAY_NAME
                        }

                    // Update display name in database
                    val activeIdentity = identityRepository.getActiveIdentitySync()
                    if (activeIdentity != null) {
                        identityRepository
                            .updateDisplayName(activeIdentity.identityHash, nameToSave)
                            .onSuccess {
                                Log.d(TAG, "Display name set to: $nameToSave")
                            }.onFailure { error ->
                                Log.e(TAG, "Failed to update display name", error)
                                hasWarnings = true
                            }
                    } else {
                        Log.w(TAG, "No active identity found - display name will be set when identity is created")
                    }

                    // Create selected interfaces
                    val setup = createSelectedInterfaces()
                    if (!setup.success) hasWarnings = true

                    // Persist the message privacy choice. If onboarding is being re-run and
                    // the level got stricter, drop message notifications already in the
                    // shade — they were built with the previous level. Skip the write when the
                    // stored level never loaded: the default in state would silently re-enable
                    // message previews the user had turned off.
                    if (privacyLevelLoaded) {
                        notificationHelper.setMessagePrivacyLevel(_state.value.notificationPrivacyLevel)
                    }

                    // Persist the crash-reporting opt-in choice. Writes the DataStore source
                    // of truth + the synchronous startup mirror, and activates reporting
                    // immediately (no restart). Mark the one-time update prompt seen since
                    // the user has now made an explicit choice during onboarding.
                    val crashReportingEnabled = _state.value.crashReportingEnabled
                    crashReportManager.updateCrashReportingConsent(crashReportingEnabled) { granted ->
                        settingsRepository.setCrashReportingConsent(granted)
                    }
                    settingsRepository.markCrashReportingPromptSeen()

                    applyOnboardingInterfaceChanges(setup, hasWarnings)
                    settingsRepository.markOnboardingCompleted()
                    submitted = true
                    _state.value = _state.value.copy(isSaving = false, checkingEndpoint = null, hasCompletedOnboarding = true)
                    onComplete()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.e(TAG, "Error completing onboarding", e)
                    _state.value =
                        _state.value.copy(
                            isSaving = false,
                            checkingEndpoint = null,
                            error = e.toUiMessage(R.string.onboarding_save_failed),
                        )
                }
            }
        }

        private data class InterfaceSetup(
            val success: Boolean,
            val tcp: InterfaceConfig.TCPClient?,
            // Only a row inserted by this submission can be replaced.
            val createdTcpId: Long?,
        )

        // A prompt can outlive the activity that started setup. Deliver completion
        // to the current binding even when the screen was recreated mid-check.
        private var submitted = false
        internal val completed = Channel<Boolean>(Channel.BUFFERED)
        private val choices = ConnectionChoices(_state)

        fun answerConnectionPrompt(tryNext: Boolean) {
            choices.answer(tryNext)
        }

        private suspend fun applyOnboardingInterfaceChanges(
            setup: InterfaceSetup,
            hasWarnings: Boolean,
        ) {
            var tcp = setup.tcp
            repeat(MAX_TCP_SERVER_ATTEMPTS) {
                val endpoint = tcp?.let { config -> "${config.targetHost}:${config.targetPort}" }
                _state.value = _state.value.copy(checkingEndpoint = endpoint)
                val applied = interfaceConfigManager.applyForOnboarding()
                if (applied.isFailure || hasWarnings) {
                    // A restart or snapshot failure says nothing about the remote endpoint.
                    choices.ask(ConnectionPrompt(null))
                    return
                }
                val current = tcp ?: return
                tcp = nextTcpAttempt(current, setup.createdTcpId) ?: return
            }
        }

        private suspend fun nextTcpAttempt(
            current: InterfaceConfig.TCPClient,
            createdId: Long?,
        ): InterfaceConfig.TCPClient? {
            if (transportAdmin.awaitOnline(current.name)) return null
            val next = createdId?.let { nextCommunityServer() }
            val prompt =
                ConnectionPrompt(
                    "${current.targetHost}:${current.targetPort}",
                    next?.let { "${it.host}:${it.port}" },
                )
            if (!choices.ask(prompt) || createdId == null || next == null) return null
            val replacement = next.asTcpConfig()
            return if (interfaceRepository.replaceOnboardingTcp(createdId, current, replacement)) {
                recordTcpServerAttempt(next.host)
                replacement
            } else {
                choices.ask(ConnectionPrompt(null))
                null
            }
        }

        private suspend fun createSelectedInterfaces(): InterfaceSetup {
            var tcp: InterfaceConfig.TCPClient? = null
            var createdTcpId: Long? = null
            var success = true
            val selectedInterfaces = _state.value.selectedInterfaces

            // Get existing interface entities (which include IDs)
            val existingEntities = interfaceRepository.allInterfaceEntities.first()

            // Map interface types to database type strings
            val typeMapping =
                mapOf(
                    OnboardingInterfaceType.AUTO to "AutoInterface",
                    OnboardingInterfaceType.BLE to "AndroidBLE",
                    OnboardingInterfaceType.TCP to "TCPClient",
                    OnboardingInterfaceType.RNODE to "RNode",
                )

            // Process each interface type
            for ((onboardingType, dbType) in typeMapping) {
                val isSelected = selectedInterfaces.contains(onboardingType)
                val existingEntity = existingEntities.find { it.type == dbType }

                when {
                    // RNode requires wizard setup, don't auto-create or modify
                    onboardingType == OnboardingInterfaceType.RNODE -> {
                        Log.d(TAG, "RNode requires wizard setup, skipping")
                    }

                    // Interface exists - update enabled state based on selection
                    onboardingType == OnboardingInterfaceType.TCP && !isSelected -> {
                        // The apply loads every enabled client. Keep addresses for later opt-in.
                        existingEntities.filter { it.type == dbType && it.enabled }.forEach {
                            interfaceRepository.toggleInterfaceEnabled(it.id, false)
                        }
                    }
                    existingEntity != null -> {
                        if (onboardingType == OnboardingInterfaceType.TCP) {
                            tcp = interfaceRepository.entityToConfig(existingEntity) as InterfaceConfig.TCPClient
                        }
                        interfaceRepository.toggleInterfaceEnabled(existingEntity.id, isSelected)
                        Log.d(TAG, "$dbType ${if (isSelected) "enabled" else "disabled"}")
                    }

                    // Interface doesn't exist and is selected - create it
                    isSelected -> {
                        val config = onboardingType.defaultConfig { nextCommunityServer() } ?: continue
                        val id = interfaceRepository.insertForOnboarding(config)
                        if (id == null) {
                            success = false
                        } else if (config is InterfaceConfig.TCPClient) {
                            tcp = config
                            createdTcpId = id
                            recordTcpServerAttempt(config.targetHost)
                        }
                    }

                    // Interface doesn't exist and is not selected - nothing to do
                    else -> {
                        Log.d(TAG, "$dbType not selected and doesn't exist, skipping")
                    }
                }
            }
            return InterfaceSetup(success, tcp, createdTcpId)
        }

        /**
         * Skip onboarding with default settings.
         * Creates only AutoInterface (local WiFi) with default display name.
         *
         * Navigates immediately after saving settings, then applies interface changes
         * in the background. User sees loading state on Chats screen while service starts.
         *
         * @param onComplete Callback invoked after skipping
         */
        fun skipOnboarding(onComplete: () -> Unit) {
            if (_state.value.isSaving || submitted) return
            _state.value = _state.value.copy(isSaving = true)
            viewModelScope.launch {
                try {
                    // Set default display name
                    val activeIdentity = identityRepository.getActiveIdentitySync()
                    if (activeIdentity != null) {
                        identityRepository
                            .updateDisplayName(activeIdentity.identityHash, DEFAULT_DISPLAY_NAME)
                            .onSuccess {
                                Log.d(TAG, "Display name set to default: $DEFAULT_DISPLAY_NAME")
                            }.onFailure { error ->
                                Log.e(TAG, "Failed to set default display name", error)
                            }
                    }

                    // Create only AutoInterface for skip (safe default)
                    val existingInterfaces = interfaceRepository.allInterfaces.first()
                    val hasAutoInterface = existingInterfaces.any { it is InterfaceConfig.AutoInterface }
                    if (!hasAutoInterface) {
                        interfaceRepository.insertInterface(
                            InterfaceConfig.AutoInterface(
                                name = "Local WiFi",
                                enabled = true,
                            ),
                        )
                        Log.d(TAG, "Created default AutoInterface for skip")
                    }

                    // Persist the message privacy choice. Skip is a reachable exit from the
                    // Permissions page, so the choice made there must not be discarded. Only
                    // write when the level is known: a failed read must not overwrite the
                    // stored choice with the revealing default.
                    if (privacyLevelLoaded) {
                        notificationHelper.setMessagePrivacyLevel(_state.value.notificationPrivacyLevel)
                    }

                    // Mark onboarding as completed
                    settingsRepository.markOnboardingCompleted()
                    submitted = true

                    // Navigate immediately - user sees loading state on Chats screen
                    _state.value =
                        _state.value.copy(
                            isSaving = false,
                            hasCompletedOnboarding = true,
                        )
                    Log.d(TAG, "Onboarding skipped, navigating to main screen")
                    onComplete()

                    // Apply interface changes in background (service restart takes 8-12 seconds)
                    // User sees "Loading conversations..." while this completes
                    Log.d(TAG, "Applying interface changes in background...")
                    interfaceConfigManager
                        .applyInterfaceChanges()
                        .onSuccess {
                            Log.d(TAG, "Service restarted with default settings")
                        }.onFailure { error ->
                            Log.w(
                                TAG,
                                "Failed to restart service (settings saved but may need manual restart)",
                                error,
                            )
                        }
                } catch (e: Exception) {
                    Log.e(TAG, "Error skipping onboarding", e)
                    _state.value =
                        _state.value.copy(
                            isSaving = false,
                            error = e.message?.let { UiMessage.Raw(it) },
                        )
                }
            }
        }
    }

// Python reconnects in the background after a failed initial connection.
// Allow a slow connection to come online before offering a different host.
private suspend fun RnsTransportAdmin.awaitOnline(name: String): Boolean =
    withTimeoutOrNull(10_000L) {
        repeat(5) { attempt ->
            if (attempt > 0) delay(1_500L)
            try {
                if (getInterfaceStats(name)?.get("online") == true) return@withTimeoutOrNull true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w("OnboardingViewModel", "Could not read TCP status", e)
            }
        }
        false
    } ?: false

private fun TcpCommunityServer.asTcpConfig() =
    InterfaceConfig.TCPClient(
        name = name,
        targetHost = host,
        targetPort = port,
        bootstrapOnly = isBootstrap,
    )

private fun OnboardingInterfaceType.defaultConfig(server: () -> TcpCommunityServer?): InterfaceConfig? =
    when (this) {
        OnboardingInterfaceType.AUTO -> InterfaceConfig.AutoInterface(name = "Local WiFi", enabled = true)
        OnboardingInterfaceType.BLE -> InterfaceConfig.AndroidBLE(name = "Bluetooth LE", enabled = true)
        OnboardingInterfaceType.TCP -> server()?.asTcpConfig()
        OnboardingInterfaceType.RNODE -> null
    }

private suspend fun InterfaceRepository.insertForOnboarding(config: InterfaceConfig): Long? =
    try {
        insertInterface(config)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Log.e("OnboardingViewModel", "Failed to create interface: ${config.name}", e)
        null
    }

private class ConnectionChoices(
    private val state: MutableStateFlow<OnboardingState>,
) {
    private var pending: CompletableDeferred<Boolean>? = null

    fun answer(tryNext: Boolean) {
        pending?.complete(tryNext)
    }

    suspend fun ask(prompt: ConnectionPrompt): Boolean {
        val choice = CompletableDeferred<Boolean>()
        pending = choice
        state.value = state.value.copy(connectionPrompt = prompt, checkingEndpoint = null)
        return try {
            choice.await()
        } finally {
            pending = null
            state.value = state.value.copy(connectionPrompt = null)
        }
    }
}
