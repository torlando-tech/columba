package network.columba.app.viewmodel

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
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
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.toJsonString
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.PropagationFailureReason
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.SyncResult
import network.columba.app.ui.screens.onboarding.ConnectionPrompt
import network.columba.app.ui.screens.onboarding.OnboardingConnectionStatus
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceStatus
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import network.columba.app.ui.screens.onboarding.OnboardingRetrievalStatus
import network.columba.app.ui.screens.onboarding.OnboardingState
import network.columba.app.util.BatteryOptimizationManager
import network.columba.app.util.getBlePermissions
import org.json.JSONArray
import javax.inject.Inject

/**
 * ViewModel for managing the multi-page onboarding flow.
 * Handles identity setup, interface selection, and permission requests.
 */
@HiltViewModel
// Onboarding orchestration keeps the existing UI action surface together.
@Suppress("TooManyFunctions")
class OnboardingViewModel
    @Inject
    @Suppress("LongParameterList") // Hilt DI requires each collaborator as a constructor parameter
    constructor(
        private val settingsRepository: SettingsRepository,
        private val identityRepository: IdentityRepository,
        private val interfaceRepository: InterfaceRepository,
        private val interfaceConfigManager: InterfaceConfigManager,
        private val notificationHelper: NotificationHelper,
        private val transportAdmin: RnsTransportAdmin,
        private val rnsCore: RnsCore,
        private val rnsLxmf: RnsLxmf,
        private val savedStateHandle: SavedStateHandle,
        private val propagationNodes: PropagationNodeManager,
    ) : ViewModel() {
        companion object {
            private val onboardingTypes =
                mapOf(
                    OnboardingInterfaceType.AUTO to "AutoInterface",
                    OnboardingInterfaceType.BLE to "AndroidBLE",
                    OnboardingInterfaceType.TCP to "TCPClient",
                )

            private const val TAG = "OnboardingViewModel"
            const val DEFAULT_DISPLAY_NAME = "Anonymous Peer"

            /** Bounded set of distinct community servers tried before giving up. */
            const val MAX_TCP_SERVER_ATTEMPTS = 3

            private const val STATUS_REFRESH_INTERVAL_MS = 5_000L
            private const val INTERFACE_STATS_TIMEOUT_MS = 5_000L
            private const val STATE_PAGE = "onboarding_page"
            private const val STATE_NAME = "onboarding_display_name"
            private const val STATE_INTERFACES = "onboarding_selected_interfaces"
            private const val STATE_PENDING = "onboarding_verification_pending"
            private const val STATE_CONFIGURED = "onboarding_verification_configured"
            private const val STATE_NOTIFICATION_PRIVACY = "onboarding_notification_privacy"
            private const val STATE_ATTEMPTED_HOSTS = "onboarding_tcp_attempted_hosts"
            private const val STATE_CREATED_TCP_ID = "onboarding_created_tcp_id"
            private const val STATE_CREATED_TCP_CONFIG = "onboarding_created_tcp_config"
            private const val STATE_OFFLINE_TCP_APPLY_PENDING = "onboarding_offline_tcp_apply_pending"
        }

        // Keep the preview and the actual connection identical across rotation and process death.
        private val communityServers by lazy {
            val key = "onboarding_server_order"
            val hosts =
                savedStateHandle.get<List<String>>(key)
                    ?: TcpCommunityServers.servers
                        .shuffled()
                        .map { it.host }
                        .also { savedStateHandle[key] = it }
            val servers = TcpCommunityServers.servers.associateBy { it.host }
            hosts.mapNotNull(servers::get)
        }

        private fun proposedEndpoint(tcp: InterfaceConfig.TCPClient?): String? =
            tcp?.let { "${it.targetHost}:${it.targetPort}" }
                ?: nextCommunityServer()?.let { "${it.host}:${it.port}" }

        /**
         * Record that a community TCP server was attempted, so a failed first
         * endpoint can be followed by the next distinct suitable server
         * instead of retrying the same one.
         */
        fun recordTcpServerAttempt(host: String) {
            updateProgress { it.copy(tcpAttemptedHosts = it.tcpAttemptedHosts + host) }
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
            return communityServers.firstOrNull { it.host !in attempted }
        }

        private val _state = MutableStateFlow(OnboardingState())
        val state: StateFlow<OnboardingState> = _state.asStateFlow()
        internal val presentation = PresentationLifetime()
        private val statusRefreshRequests = Channel<Unit>(Channel.CONFLATED)
        private var onboardingCreatedTcpId: Long? = savedStateHandle.get<Long>(STATE_CREATED_TCP_ID)
        private var onboardingCreatedTcpConfig: String? =
            savedStateHandle.get<String>(STATE_CREATED_TCP_CONFIG)
        private var offlineApplyPending: Boolean =
            savedStateHandle.get<Boolean>(STATE_OFFLINE_TCP_APPLY_PENDING) ?: false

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

        // Only replay an explicit choice restored from an older setup session.
        private var hasPendingPrivacyChoice = false

        init {
            restoreProgress()
            checkOnboardingStatus()
            observeConnectionEvidence()
        }

        private fun restoreProgress() {
            savedStateHandle
                .get<List<String>>(STATE_INTERFACES)
                ?.mapNotNull { onboardingValueOrNull { OnboardingInterfaceType.valueOf(it) } }
                ?.toSet()
                ?.let { _state.value = _state.value.copy(selectedInterfaces = it) }
            val savedPrivacy = savedNotificationPrivacy()
            _state.value =
                _state.value.copy(
                    currentPage = savedStateHandle.get<Int>(STATE_PAGE) ?: _state.value.currentPage,
                    displayName = savedStateHandle.get<String>(STATE_NAME) ?: _state.value.displayName,
                    notificationPrivacyLevel = savedPrivacy ?: _state.value.notificationPrivacyLevel,
                    verificationPending = savedStateHandle.get<Boolean>(STATE_PENDING) ?: false,
                    verification =
                        _state.value.verification.copy(
                            configured = savedStateHandle.get<Boolean>(STATE_CONFIGURED) ?: false,
                        ),
                    tcpAttemptedHosts =
                        savedStateHandle.get<List<String>>(STATE_ATTEMPTED_HOSTS).orEmpty().toSet(),
                )
        }

        private fun savedNotificationPrivacy(): NotificationPrivacyLevel? =
            savedStateHandle
                .get<String>(STATE_NOTIFICATION_PRIVACY)
                ?.let { onboardingValueOrNull { NotificationPrivacyLevel.valueOf(it) } }

        private fun savedVerificationConfigured(): Boolean? = savedStateHandle.get<Boolean>(STATE_CONFIGURED)

        private fun persistProgress() {
            val state = _state.value
            savedStateHandle[STATE_PAGE] = state.currentPage
            savedStateHandle[STATE_NAME] = state.displayName
            savedStateHandle[STATE_INTERFACES] = state.selectedInterfaces.map { it.name }
            savedStateHandle[STATE_PENDING] = state.verificationPending
            savedStateHandle[STATE_CONFIGURED] = state.verification.configured
            savedStateHandle[STATE_ATTEMPTED_HOSTS] = state.tcpAttemptedHosts.toList()
            savedStateHandle[STATE_CREATED_TCP_ID] = onboardingCreatedTcpId
            savedStateHandle[STATE_CREATED_TCP_CONFIG] = onboardingCreatedTcpConfig
        }

        private fun updateProgress(block: (OnboardingState) -> OnboardingState) {
            _state.value = block(_state.value)
            persistProgress()
        }

        private inline fun <T> onboardingValueOrNull(block: () -> T): T? =
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Onboarding backend call failed", e)
                null
            }

        private var retrievalCheck: Job? = null

        private fun showRetrieval(status: OnboardingRetrievalStatus) {
            _state.value = _state.value.copy(verification = _state.value.verification.copy(retrieval = status))
        }

        // Use the normal single-flight retrieval policy. A fresh installation may need to
        // hear its first relay announce before the scheduled discovery worker can sync.
        private fun checkOfflineMessages() {
            retrievalCheck?.cancel()
            if (_state.value.selectedInterfaces.isEmpty()) {
                showRetrieval(OnboardingRetrievalStatus.UNKNOWN)
                return
            }
            retrievalCheck =
                viewModelScope.launch {
                    try {
                        if (!settingsRepository.getAutoRetrieveEnabled()) {
                            if (_state.value.verification.retrieval == OnboardingRetrievalStatus.CHECKING) {
                                showRetrieval(OnboardingRetrievalStatus.UNKNOWN)
                            }
                            return@launch
                        }
                        showRetrieval(OnboardingRetrievalStatus.CHECKING)
                        val success = withTimeoutOrNull(60_000L) { awaitOfflineMessages() }
                        if (success == true) {
                            showRetrieval(OnboardingRetrievalStatus.VERIFIED)
                        } else if (_state.value.verification.retrieval == OnboardingRetrievalStatus.CHECKING) {
                            showRetrieval(OnboardingRetrievalStatus.UNAVAILABLE)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not check offline messages", e)
                        showRetrieval(OnboardingRetrievalStatus.UNAVAILABLE)
                    }
                }
        }

        private suspend fun awaitOfflineMessages(): Boolean {
            rnsCore.networkStatus.first { it == NetworkStatus.READY }
            val identity = identityRepository.getActiveIdentitySync()?.identityHash ?: return false
            val updates = propagationNodes.syncAttemptUpdates
            val previous =
                updates.value
                    ?.takeIf { it.result != null }
                    ?.attempt
                    ?.id
            if (!settingsRepository.getAutoRetrieveEnabled()) return false
            propagationNodes.syncWithPropagationNode()
            val update =
                updates.first {
                    it != null &&
                        it.attempt.identity == identity &&
                        it.attempt.id != previous &&
                        it.result != null &&
                        it.result != SyncResult.NoRelay
                }
            return update?.result is SyncResult.Success
        }

        private fun observeRetrievalEvidence() {
            viewModelScope.launch {
                onboardingValueOrNull { rnsLxmf.propagationStateFlow }?.collect { propagation ->
                    // During verification the manager supplies identity-scoped, final results.
                    if (retrievalCheck?.isActive == true) return@collect
                    val retrieval =
                        when {
                            PropagationFailureReason.isUnreachable(propagation) ||
                                propagation.stateName.contains("fail", ignoreCase = true) ->
                                OnboardingRetrievalStatus.UNAVAILABLE
                            propagation.state == PropagationState.STATE_COMPLETE ->
                                OnboardingRetrievalStatus.VERIFIED
                            propagation.state == PropagationState.STATE_IDLE ->
                                return@collect
                            else -> OnboardingRetrievalStatus.CHECKING
                        }
                    showRetrieval(retrieval)
                }
            }
        }

        private fun observeConnectionEvidence() {
            viewModelScope.launch {
                onboardingValueOrNull { rnsCore.networkStatus }?.collect { status ->
                    _state.value =
                        _state.value.copy(
                            verification = _state.value.verification.copy(serviceReady = status == NetworkStatus.READY),
                        )
                    if (status == NetworkStatus.READY && _state.value.verificationPending) {
                        refreshInterfaceStatuses()
                    }
                }
            }
            observeRetrievalEvidence()
            viewModelScope.launch {
                onboardingValueOrNull { transportAdmin.rnodeAvailableFlow }?.collect { available ->
                    _state.value =
                        _state.value.copy(
                            verification =
                                _state.value.verification.copy(
                                    interfaces =
                                        _state.value.verification.interfaces.map { interfaceStatus ->
                                            if (interfaceStatus.type == OnboardingInterfaceType.RNODE) {
                                                interfaceStatus.copy(hardwareAttached = available)
                                            } else {
                                                interfaceStatus
                                            }
                                        },
                                ),
                        )
                }
            }
            viewModelScope.launch {
                onboardingValueOrNull { rnsCore.observeAnnounces() }?.collect {
                    _state.value =
                        _state.value.copy(
                            verification = _state.value.verification.copy(peerObserved = true),
                        )
                    refreshInterfaceStatuses()
                }
            }
            viewModelScope.launch {
                onboardingValueOrNull { transportAdmin.interfaceStatusChanged }?.collect {
                    refreshInterfaceStatuses()
                }
            }
            viewModelScope.launch {
                statusRefreshRequests.receiveAsFlow().collect {
                    refreshInterfaceStatuses()
                }
            }
            viewModelScope.launch {
                presentation.repeatWhileVisible {
                    while (isActive) {
                        delay(STATUS_REFRESH_INTERVAL_MS)
                        if (_state.value.verificationPending) statusRefreshRequests.trySend(Unit)
                    }
                }
            }
            viewModelScope.launch {
                refreshSharedInstanceState()
                if (_state.value.verificationPending) refreshInterfaceStatuses()
            }
        }

        @Suppress("CyclomaticComplexMethod") // One status branch per interface/evidence combination
        private suspend fun refreshInterfaceStatuses() {
            val state = _state.value
            if (!state.verificationPending) return
            val entities = interfaceRepository.allInterfaceEntities.first()
            val blePeerObserved = hasBlePeers()
            val peerObserved = state.verification.peerObserved || blePeerObserved
            val interfaces =
                state.selectedInterfaces.map { type ->
                    val dbType =
                        when (type) {
                            OnboardingInterfaceType.AUTO -> "AutoInterface"
                            OnboardingInterfaceType.BLE -> "AndroidBLE"
                            OnboardingInterfaceType.TCP -> "TCPClient"
                            OnboardingInterfaceType.RNODE -> "RNode"
                        }
                    val entity = entities.firstOrNull { it.type == dbType }
                    val config =
                        entity?.let {
                            onboardingValueOrNull { interfaceRepository.entityToConfig(it) }
                        }
                    var statsFailed = false
                    val stats =
                        config?.let {
                            try {
                                withTimeoutOrNull(INTERFACE_STATS_TIMEOUT_MS) {
                                    transportAdmin.getInterfaceStats(it.name)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (e: Exception) {
                                statsFailed = true
                                Log.w(TAG, "Could not read stats for ${it.name}", e)
                                null
                            }
                        }
                    val online = stats?.get("online") as? Boolean
                    val status =
                        when {
                            statsFailed -> OnboardingConnectionStatus.ERROR
                            online == true && type == OnboardingInterfaceType.AUTO ->
                                OnboardingConnectionStatus.LISTENING
                            online == true -> OnboardingConnectionStatus.CONNECTED
                            online == false && state.verification.serviceReady == true ->
                                OnboardingConnectionStatus.UNAVAILABLE
                            online == false -> OnboardingConnectionStatus.WAITING
                            else -> OnboardingConnectionStatus.UNKNOWN
                        }
                    OnboardingInterfaceStatus(
                        type = type,
                        name = config?.name ?: type.name,
                        endpoint =
                            (config as? InterfaceConfig.TCPClient)?.let {
                                "${it.targetHost}:${it.targetPort}"
                            },
                        status = status,
                        hardwareAttached =
                            if (type == OnboardingInterfaceType.RNODE) {
                                onboardingValueOrNull { transportAdmin.rnodeAvailableFlow.value }
                            } else {
                                null
                            },
                        peerObserved = type == OnboardingInterfaceType.BLE && blePeerObserved,
                    )
                }
            _state.value =
                _state.value.copy(
                    verification = _state.value.verification.copy(interfaces = interfaces, peerObserved = peerObserved),
                )
        }

        private fun hasBlePeers(): Boolean =
            onboardingValueOrNull { transportAdmin.getBleConnectionDetails() }
                ?.let { onboardingValueOrNull { JSONArray(it).length() > 0 } }
                ?: false

        private suspend fun refreshSharedInstanceState() {
            try {
                val available = transportAdmin.isSharedInstanceAvailable()
                val hosting = transportAdmin.isHostingSharedInstance()
                _state.value =
                    _state.value.copy(
                        interfacesReadOnly = available && !hosting,
                        sharedInstanceOwnershipResolved = true,
                    )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Could not read shared-instance ownership", e)
            }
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
        @Suppress("CyclomaticComplexMethod") // Restores persisted choices and endpoint evidence
        private fun checkOnboardingStatus() {
            viewModelScope.launch {
                try {
                    val hasCompleted = settingsRepository.hasCompletedOnboardingFlow.first()
                    // Prefer an explicit saved choice over the repository default after recreation.
                    val privacyLevel = settingsRepository.notificationPrivacyLevelFlow.first()
                    val pending = _state.value.verificationPending
                    val savedPrivacy = savedNotificationPrivacy()
                    if (!hasCompleted || pending) {
                        val entities = interfaceRepository.allInterfaceEntities.first()
                        val savedSelection = savedStateHandle.get<List<String>>(STATE_INTERFACES)
                        val selected =
                            savedSelection
                                ?.mapNotNull { onboardingValueOrNull { OnboardingInterfaceType.valueOf(it) } }
                                ?.toSet()
                                ?: if (pending) {
                                    entities
                                        .filter { it.enabled }
                                        .mapNotNull { entity ->
                                            when (entity.type) {
                                                "AutoInterface" -> OnboardingInterfaceType.AUTO
                                                "AndroidBLE" -> OnboardingInterfaceType.BLE
                                                "TCPClient" -> OnboardingInterfaceType.TCP
                                                "RNode" -> OnboardingInterfaceType.RNODE
                                                else -> null
                                            }
                                        }.toSet()
                                        .ifEmpty { setOf(OnboardingInterfaceType.AUTO) }
                                } else {
                                    setOf(OnboardingInterfaceType.AUTO)
                                }
                        val tcpEntity = entities.firstOrNull { it.type == "TCPClient" }
                        val tcp =
                            tcpEntity?.let { entity ->
                                onboardingValueOrNull { interfaceRepository.entityToConfig(entity) }
                                    as? InterfaceConfig.TCPClient
                            }
                        _state.value =
                            _state.value.copy(
                                displayName = savedStateHandle.get<String>(STATE_NAME) ?: _state.value.displayName,
                                selectedInterfaces = selected,
                                tcpEndpoint = proposedEndpoint(tcp),
                                tcpInterfaceId = tcpEntity?.id,
                                isSaving = false,
                                connectionPrompt = null,
                                checkingEndpoint = null,
                                verification =
                                    _state.value.verification.copy(
                                        configured = pending && (savedVerificationConfigured() ?: hasCompleted),
                                        warning =
                                            if (pending && !hasCompleted) {
                                                UiMessage.Text(network.columba.app.ui.R.string.onboarding_setup_interrupted)
                                            } else {
                                                _state.value.verification.warning
                                            },
                                    ),
                            )
                    }
                    _state.value =
                        _state.value.copy(
                            isLoading = false,
                            hasCompletedOnboarding = hasCompleted,
                            notificationPrivacyLevel = savedPrivacy ?: privacyLevel,
                        )
                    hasPendingPrivacyChoice = savedPrivacy != null || hasPendingPrivacyChoice
                    persistProgress()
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
            updateProgress { it.copy(currentPage = page) }
        }

        /**
         * Update the display name as the user types.
         */
        fun updateDisplayName(name: String) {
            updateProgress { it.copy(displayName = name, error = null) }
        }

        /**
         * Update the message privacy choice. Persisted when onboarding completes
         * (see [completeOnboarding]).
         */
        fun setNotificationPrivacyLevel(level: NotificationPrivacyLevel) {
            savedStateHandle[STATE_NOTIFICATION_PRIVACY] = level.name
            _state.value = _state.value.copy(notificationPrivacyLevel = level)
            hasPendingPrivacyChoice = true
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
            updateProgress {
                it.copy(
                    selectedInterfaces = currentSelection,
                    connectionPrompt = null,
                    verification = it.verification.copy(configured = false, warning = null),
                )
            }
        }

        /** Return to connection choices without losing the saved verification attempt. */
        fun editConnections() {
            if (_state.value.isSaving) return
            retrievalCheck?.cancel()
            submitted = false
            updateProgress {
                it.copy(
                    verificationPending = true,
                    verification = it.verification.copy(configured = false, warning = null),
                    connectionPrompt = null,
                )
            }
        }

        /** Retry an interrupted or unconfirmed setup explicitly; never on recreation. */
        fun retryConnectionVerification() {
            if (_state.value.isSaving) return
            retrievalCheck?.cancel()
            submitted = false
            updateProgress {
                it.copy(
                    verification = it.verification.copy(configured = false, warning = null),
                    connectionPrompt = null,
                    isSaving = false,
                )
            }
            completeOnboarding { }
        }

        /** Announce only after the user explicitly asks for a same-network check. */
        fun announceNow() {
            val displayName =
                _state.value.displayName
                    .trim()
                    .ifEmpty { DEFAULT_DISPLAY_NAME }
            viewModelScope.launch {
                try {
                    rnsCore.triggerAutoAnnounce(displayName)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w(TAG, "Could not announce from onboarding", e)
                }
            }
        }

        /** Enter Chats once the user has seen the verification results. */
        fun finishOnboarding(onComplete: () -> Unit) {
            val state = _state.value
            if (state.isSaving || (state.hasCompletedOnboarding && !state.verificationPending)) return
            updateProgress { it.copy(isSaving = true) }
            viewModelScope.launch {
                try {
                    persistDisplayName()
                    persistPrivacyChoices()
                    disableUnselectedInterfaces()
                    if (!_state.value.hasCompletedOnboarding) {
                        settingsRepository.markOnboardingCompleted()
                    }
                    updateProgress {
                        it.copy(
                            isSaving = false,
                            verificationPending = false,
                            hasCompletedOnboarding = true,
                            connectionPrompt = null,
                        )
                    }
                    onComplete()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    updateProgress {
                        it.copy(
                            isSaving = false,
                            error = e.toUiMessage(R.string.onboarding_save_failed),
                        )
                    }
                }
            }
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
                updateProgress {
                    it.copy(selectedInterfaces = it.selectedInterfaces - OnboardingInterfaceType.BLE)
                }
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

        /** Re-read saved endpoints when returning from an existing setup flow. */
        fun refreshInterfaceChoices() {
            viewModelScope.launch {
                try {
                    val tcpEntity =
                        interfaceRepository
                            .allInterfaceEntities
                            .first()
                            .firstOrNull { it.type == "TCPClient" }
                    val tcp =
                        tcpEntity?.let { entity ->
                            onboardingValueOrNull { interfaceRepository.entityToConfig(entity) }
                                as? InterfaceConfig.TCPClient
                        }
                    _state.value =
                        _state.value.copy(
                            tcpEndpoint = proposedEndpoint(tcp),
                            tcpInterfaceId = tcpEntity?.id,
                        )
                    refreshInterfaceStatuses()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w(TAG, "Could not refresh interface choices", e)
                }
            }
        }

        private suspend fun persistDisplayName(): Boolean {
            var hasWarnings = false
            val nameToSave =
                _state.value.displayName.trim().ifEmpty {
                    DEFAULT_DISPLAY_NAME
                }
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
            return hasWarnings
        }

        private suspend fun disableUnselectedInterfaces() {
            val selected = _state.value.selectedInterfaces
            val unchecked = onboardingTypes.filterKeys { it !in selected }.values
            val enabledUnchecked =
                interfaceRepository.allInterfaceEntities
                    .first()
                    .filter { it.type in unchecked && it.enabled }
            if (enabledUnchecked.isEmpty() && !offlineApplyPending) return
            // A read-only shared client can still exit offline without changing its interfaces.
            if (_state.value.interfacesReadOnly && !offlineApplyPending) return
            if (!interfacesWritable) {
                error("Cannot disable interfaces without confirmed interface write access")
            }
            if (enabledUnchecked.isNotEmpty()) {
                // Keep the apply pending across failures and recreation. The rows may already be
                // disabled when the service restart fails, so the next attempt must not skip it.
                setOfflineApplyPending(true)
                enabledUnchecked.forEach { interfaceRepository.toggleInterfaceEnabled(it.id, false) }
            }
            // Apply the persisted disablement to the live backend as well as the database.
            val applied = interfaceConfigManager.applyForOnboarding()
            if (applied.isFailure) {
                error("Failed to apply offline interface changes: ${applied.exceptionOrNull()}")
            }
            setOfflineApplyPending(false)
        }

        private suspend fun persistPrivacyChoices() {
            // Skip the write when the stored level never loaded: the default in state
            // would silently re-enable message previews the user had turned off.
            if (hasPendingPrivacyChoice) {
                notificationHelper.setMessagePrivacyLevel(_state.value.notificationPrivacyLevel)
            }
        }

        /**
         * Complete onboarding with all selected settings.
         * Creates interfaces and saves display name.
         *
         * @param onComplete Callback invoked after successful completion
         */
        fun completeOnboarding(onComplete: () -> Unit) {
            val state = _state.value
            if (state.isSaving || submitted) return
            if (state.verificationPending && state.verification.configured) return
            updateProgress {
                it.copy(
                    isSaving = true,
                    error = null,
                    tcpAttemptedHosts =
                        if (state.verificationPending) state.tcpAttemptedHosts else emptySet(),
                    verificationPending = true,
                    verification = it.verification.copy(configured = false, warning = null),
                )
            }
            viewModelScope.launch {
                try {
                    var hasWarnings = persistDisplayName()

                    // Create selected interfaces
                    val setup = createSelectedInterfaces()
                    if (!setup.success) hasWarnings = true

                    persistPrivacyChoices()

                    if (!applyOnboardingInterfaceChanges(setup, hasWarnings)) {
                        updateProgress {
                            it.copy(
                                isSaving = false,
                                checkingEndpoint = null,
                                verificationPending = true,
                                verification =
                                    it.verification.copy(
                                        configured = false,
                                        warning = UiMessage.Text(network.columba.app.ui.R.string.onboarding_setup_interrupted),
                                    ),
                            )
                        }
                        return@launch
                    }
                    refreshInterfaceStatuses()
                    settingsRepository.markOnboardingCompleted()
                    submitted = true
                    updateProgress {
                        it.copy(
                            isSaving = false,
                            checkingEndpoint = null,
                            hasCompletedOnboarding = true,
                            verificationPending = true,
                            verification = it.verification.copy(configured = true),
                        )
                    }
                    checkOfflineMessages()
                    onComplete()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.e(TAG, "Error completing onboarding", e)
                    updateProgress {
                        it.copy(
                            isSaving = false,
                            checkingEndpoint = null,
                            error = e.toUiMessage(R.string.onboarding_save_failed),
                            verification =
                                it.verification.copy(
                                    warning = UiMessage.Text(network.columba.app.ui.R.string.onboarding_setup_interrupted),
                                ),
                        )
                    }
                }
            }
        }

        private data class InterfaceSetup(
            val success: Boolean,
            val tcp: InterfaceConfig.TCPClient?,
            // Only a row inserted by this submission can be replaced.
            val createdTcpId: Long?,
            // Captured before writes so later ownership changes cannot authorize skipped setup.
            val canModifyInterfaces: Boolean,
        )

        // A prompt can outlive the activity that started setup. Deliver completion
        // to the current binding even when the screen was recreated mid-check.
        private var submitted = false
        internal val completed = Channel<Boolean>(Channel.BUFFERED)
        private val choices = ConnectionChoices(_state)

        private val interfacesWritable: Boolean
            get() = _state.value.sharedInstanceOwnershipResolved && !_state.value.interfacesReadOnly

        private fun setOfflineApplyPending(pending: Boolean) {
            if (offlineApplyPending == pending) return
            offlineApplyPending = pending
            savedStateHandle[STATE_OFFLINE_TCP_APPLY_PENDING] = pending
        }

        fun answerConnectionPrompt(tryNext: Boolean) {
            choices.answer(tryNext)
        }

        @Suppress("ReturnCount") // Each early exit preserves a distinct setup outcome
        private suspend fun applyOnboardingInterfaceChanges(
            setup: InterfaceSetup,
            hasWarnings: Boolean,
        ): Boolean {
            if (!setup.canModifyInterfaces || !interfacesWritable) return false
            var tcp = setup.tcp
            repeat(MAX_TCP_SERVER_ATTEMPTS) {
                val endpoint = tcp?.let { config -> "${config.targetHost}:${config.targetPort}" }
                _state.value = _state.value.copy(checkingEndpoint = endpoint, tcpEndpoint = endpoint ?: _state.value.tcpEndpoint)
                val applied = interfaceConfigManager.applyForOnboarding()
                if (applied.isSuccess) setOfflineApplyPending(false)
                if (applied.isFailure || hasWarnings) {
                    // A restart or snapshot failure says nothing about the remote endpoint.
                    choices.ask(ConnectionPrompt(null))
                    return false
                }
                val current = tcp ?: return true
                tcp = nextTcpAttempt(current, setup.createdTcpId) ?: return true
            }
            return true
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
            val id = requireNotNull(createdId)
            return if (interfaceRepository.replaceOnboardingTcp(id, current, replacement)) {
                onboardingCreatedTcpId = id
                onboardingCreatedTcpConfig = replacement.toJsonString()
                recordTcpServerAttempt(next.host)
                persistProgress()
                replacement
            } else {
                choices.ask(ConnectionPrompt(null))
                null
            }
        }

        @Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
        private suspend fun createSelectedInterfaces(): InterfaceSetup {
            var tcp: InterfaceConfig.TCPClient? = null
            var success = true
            val state = _state.value
            val canModifyInterfaces = interfacesWritable
            val selectedInterfaces = state.selectedInterfaces
            val existingEntities = interfaceRepository.allInterfaceEntities.first()
            var createdTcpId =
                onboardingCreatedTcpId?.takeIf { id ->
                    existingEntities.any {
                        it.id == id && it.type == "TCPClient" && it.configJson == onboardingCreatedTcpConfig
                    }
                }
            if (!canModifyInterfaces) createdTcpId = null

            for ((onboardingType, dbType) in onboardingTypes) {
                val isSelected = selectedInterfaces.contains(onboardingType)
                val existingEntity = existingEntities.find { it.type == dbType }

                if (!canModifyInterfaces) {
                    if (onboardingType == OnboardingInterfaceType.TCP && isSelected) {
                        tcp =
                            existingEntity?.let {
                                interfaceRepository.entityToConfig(it) as InterfaceConfig.TCPClient
                            }
                    }
                    continue
                }

                when {
                    // Interface exists - update enabled state based on selection
                    !isSelected -> {
                        // The apply loads every enabled row. Preserve settings for later opt-in.
                        val disabled = existingEntities.filter { it.type == dbType && it.enabled }
                        if (disabled.isNotEmpty()) setOfflineApplyPending(true)
                        disabled.forEach {
                            interfaceRepository.toggleInterfaceEnabled(it.id, false)
                        }
                        if (onboardingType == OnboardingInterfaceType.TCP) createdTcpId = null
                    }
                    existingEntity != null -> {
                        if (onboardingType == OnboardingInterfaceType.TCP) {
                            tcp = interfaceRepository.entityToConfig(existingEntity) as InterfaceConfig.TCPClient
                        }
                        interfaceRepository.toggleInterfaceEnabled(existingEntity.id, true)
                    }

                    else -> {
                        val config = onboardingType.defaultConfig { nextCommunityServer() } ?: continue
                        val id = interfaceRepository.insertForOnboarding(config)
                        if (id == null) {
                            success = false
                        } else if (config is InterfaceConfig.TCPClient) {
                            tcp = config
                            createdTcpId = id
                            onboardingCreatedTcpId = id
                            onboardingCreatedTcpConfig = config.toJsonString()
                            _state.value = _state.value.copy(tcpInterfaceId = id)
                            recordTcpServerAttempt(config.targetHost)
                        }
                    }
                }
            }
            if (createdTcpId == null) {
                onboardingCreatedTcpId = null
                onboardingCreatedTcpConfig = null
            }
            persistProgress()
            return InterfaceSetup(success, tcp, createdTcpId, canModifyInterfaces)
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
            updateProgress { it.copy(isSaving = true, verificationPending = false) }
            viewModelScope.launch {
                try {
                    val canModifyInterfaces = interfacesWritable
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

                    // Create only AutoInterface for skip (safe default), unless another app owns it.
                    // Unresolved ownership is also non-writable; Skip remains a safe exit.
                    if (canModifyInterfaces) {
                        val existingInterfaces = interfaceRepository.allInterfaces.first()
                        val hasAutoInterface = existingInterfaces.any { it is InterfaceConfig.AutoInterface }
                        val auto = interfaceRepository.allInterfaceEntities.first().firstOrNull { it.type == "AutoInterface" }
                        if (auto != null && !auto.enabled) {
                            interfaceRepository.toggleInterfaceEnabled(auto.id, true)
                        } else if (!hasAutoInterface && auto == null) {
                            interfaceRepository.insertInterface(
                                InterfaceConfig.AutoInterface(
                                    name = "Local WiFi",
                                    enabled = true,
                                ),
                            )
                            Log.d(TAG, "Created default AutoInterface for skip")
                        }
                    }

                    persistPrivacyChoices()

                    // Mark onboarding as completed
                    settingsRepository.markOnboardingCompleted()
                    submitted = true

                    // Navigate immediately - user sees loading state on Chats screen
                    _state.value =
                        _state.value.copy(
                            isSaving = false,
                            hasCompletedOnboarding = true,
                            verificationPending = false,
                        )
                    persistProgress()
                    Log.d(TAG, "Onboarding skipped, navigating to main screen")
                    onComplete()

                    // Apply interface changes in background (service restart takes 8-12 seconds)
                    // User sees "Loading conversations..." while this completes
                    if (canModifyInterfaces) {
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
