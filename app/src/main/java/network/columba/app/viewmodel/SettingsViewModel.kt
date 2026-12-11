package network.columba.app.viewmodel

import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import network.columba.app.BuildConfig
import network.columba.app.R
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.model.ImageCompressionPreset
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.map.MapTileSourceManager
import network.columba.app.navigation.NavTab
import network.columba.app.notifications.NotificationHelper
import network.columba.app.repository.AppLockSettings
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.util.SharedInstanceProbe
import network.columba.app.rns.host.persistence.ReticulumConfigSnapshot
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.TelemetryCollectorManager
import network.columba.app.ui.theme.AppTheme
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
import network.columba.app.util.displayNameForAnnounce
import javax.inject.Inject

/**
 * Enum representing all collapsible cards in the Settings screen.
 * Used to track expansion state for each card.
 */
enum class SettingsCardId {
    NETWORK,
    IDENTITY,
    PRIVACY,
    NOTIFICATIONS,
    VOICE_CALL_PERMISSIONS,
    AUTO_ANNOUNCE,
    LOCATION_SHARING,
    MAP_SOURCES,
    MESSAGE_DELIVERY,
    IMAGE_COMPRESSION,
    BOTTOM_NAVIGATION,
    THEME,
    BATTERY,
    DATA_MIGRATION,
    RNODE_FLASHER,
    SHARE_COLUMBA,
    ADVANCED,
    ABOUT,
    SHARED_INSTANCE_BANNER,
}

/** Secret-bearing shared-instance access results, delivered once and never retained in state. */
sealed interface SharedInstanceAccessEvent {
    data class Copy(val configuration: String) : SharedInstanceAccessEvent

    data object Unavailable : SharedInstanceAccessEvent
}

/**
 * The seven persisted values that render into the RNS 1.6.0 `[filter]`
 * section. Mirrors `ReticulumConfig`'s announce-filter fields; used both
 * as the live UI snapshot and as the "applied" anchor the pending-restart
 * affordance compares against.
 */
data class AnnounceFilterConfig(
    val enabled: Boolean = true,
    val whileHosting: Boolean = false,
    val allowNodes: Boolean = true,
    val allowCalls: Boolean = true,
    val allowDiscovery: Boolean = true,
    val customAspects: List<String> = emptyList(),
    val maxHops: Int = 0,
) {
    /**
     * The filter as `RnsConfigFile.renderFilter` would actually render it
     * under the given hosting mode: nothing at all while the gate is off
     * (or while hosting without the while-hosting opt-in), and no custom
     * aspects unless we are the master. Pending-restart comparisons MUST
     * run both sides through this so dormant preference edits — values the
     * running daemon cannot see — never demand a connection-dropping
     * restart.
     */
    fun effective(hostShareInstance: Boolean): AnnounceFilterConfig =
        if (!enabled || (hostShareInstance && !whileHosting)) {
            INACTIVE
        } else {
            copy(customAspects = if (hostShareInstance) customAspects else emptyList())
        }

    companion object {
        /** Normalized form of "no `[filter]` section is rendered". */
        val INACTIVE = AnnounceFilterConfig(enabled = false)
    }
}

@androidx.compose.runtime.Immutable
data class SettingsState(
    val displayName: String = "",
    val defaultDisplayName: String = "",
    val isLoading: Boolean = true,
    val showSaveSuccess: Boolean = false,
    val autoAnnounceEnabled: Boolean = true,
    val autoAnnounceIntervalHours: Int = 3,
    val lastAutoAnnounceTime: Long? = null,
    val nextAutoAnnounceTime: Long? = null,
    val isManualAnnouncing: Boolean = false,
    val showManualAnnounceSuccess: Boolean = false,
    val manualAnnounceError: AnnounceError? = null,
    val identityHash: String? = null,
    val destinationHash: String? = null,
    val showQrDialog: Boolean = false,
    // Profile icon settings
    val iconName: String? = null,
    // Hex RGB e.g., "FFFFFF"
    val iconForegroundColor: String? = null,
    // Hex RGB e.g., "1E88E5"
    val iconBackgroundColor: String? = null,
    val selectedTheme: AppTheme = PresetTheme.VIBRANT,
    val customThemes: List<AppTheme> = emptyList(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val isRestarting: Boolean = false,
    val networkStatus: NetworkStatus = NetworkStatus.CONNECTING,
    // Shared instance state
    val isSharedInstance: Boolean = false,
    val preferOwnInstance: Boolean = false,
    val isSharedInstanceBannerExpanded: Boolean = false,
    val rpcKey: String? = null,
    // True if we were using shared but it went offline
    val wasUsingSharedInstance: Boolean = false,
    // True when shared instance becomes newly available (notification)
    val sharedInstanceAvailable: Boolean = false,
    // True if shared instance is currently reachable (from service query)
    val sharedInstanceOnline: Boolean = false,
    // Message delivery state
    // "direct" or "propagated"
    val defaultDeliveryMethod: String = "direct",
    val tryPropagationOnFail: Boolean = true,
    val autoSelectPropagationNode: Boolean = true,
    val currentRelayName: String? = null,
    val currentRelayHops: Int? = null,
    // Message retrieval state
    val autoRetrieveEnabled: Boolean = true,
    val retrievalIntervalSeconds: Int = 3600,
    val lastSyncTimestamp: Long? = null,
    val isSyncing: Boolean = false,
    // Transport node + battery profile state
    val transportNodeEnabled: Boolean = true,
    val batteryProfile: BatteryProfile = BatteryProfile.BALANCED,

    /** Start the Reticulum service after a reboot (issue #617). Default on. */
    val autoStartOnBoot: Boolean = true,
    // Anonymous crash reporting opt-in (sentry flavor only). Defaults to off.
    val crashReportingEnabled: Boolean = false,
    // RNS shared-instance HOSTING (python backend only; capability-gated in UI).
    //
    // - `shareInstanceHostingEnabled` mirrors the persisted preference — what
    //   the toggle reflects.
    // - `appliedShareInstanceHosting` is the value that's in the live RNS
    //   config; differs from the persisted preference when there's a pending
    //   change awaiting Apply & Restart.
    // - `isHostingSharedInstance` is the runtime fact polled from the
    //   daemon's `is_shared_instance` Python attribute (we ARE the master).
    // - `isHostingShareInstanceConflict` is derived: user enabled hosting,
    //   but another app already holds TCP 37428 (we became client instead).
    val shareInstanceHostingEnabled: Boolean = false,
    val appliedShareInstanceHosting: Boolean = false,
    val isHostingSharedInstance: Boolean = false,
    val isHostingShareInstanceConflict: Boolean = false,
    // RNS 1.6.0 announce ingress filter (python backend only; capability-
    // gated in UI). Same persisted-vs-applied pattern as shareInstance-
    // Hosting: the values mirror DataStore, `appliedAnnounceFilter` is the
    // snapshot the running daemon was constructed with, and any divergence
    // drives the "Restart required to apply" affordance.
    val announceFilterEnabled: Boolean = true,
    val announceFilterWhileHosting: Boolean = false,
    val announceFilterAllowNodes: Boolean = true,
    val announceFilterAllowCalls: Boolean = true,
    val announceFilterAllowDiscovery: Boolean = true,
    val announceFilterCustomAspects: List<String> = emptyList(),
    val announceFilterMaxHops: Int = 0,
    val appliedAnnounceFilter: AnnounceFilterConfig = AnnounceFilterConfig(),
    // Auto Discovery setting. While true the discovery-aspect toggle is
    // forced on: dropping rnstransport.discovery.interface breaks
    // AutoInterface peering (probe-confirmed on the pinned RNS).
    val discoverInterfacesEnabled: Boolean = false,
    // Location sharing state
    val locationSharingEnabled: Boolean = true,
    val activeSharingSessions: List<network.columba.app.service.SharingSession> = emptyList(),
    val defaultSharingDuration: String = "ONE_HOUR",
    val locationPrecisionRadius: Int = 0,
    val preciseLocationPromptDismissed: Boolean = false,
    // Notifications state
    val notificationsEnabled: Boolean = true,
    // Privacy state
    val blockUnknownSenders: Boolean = false,
    val allowCallsFromContactsOnly: Boolean = false,
    val allowVoiceCalls: Boolean = true,
    val notificationPrivacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.DEFAULT,
    // Incoming message size limit (default 1MB)
    val incomingMessageSizeLimitKb: Int = 1024,
    // Image compression state
    val imageCompressionPreset: ImageCompressionPreset = ImageCompressionPreset.AUTO,
    /** Optimal preset based on interfaces */
    val detectedCompressionPreset: ImageCompressionPreset? = null,
    // Map source state
    val mapSourceHttpEnabled: Boolean = true,
    val mapSourceRmspEnabled: Boolean = false,
    val mapMarkerDeclutterEnabled: Boolean = true,
    val rmspServerCount: Int = 0,
    val hasOfflineMaps: Boolean = false,
    // Telemetry collector state
    val telemetryCollectorEnabled: Boolean = false,
    val telemetryCollectorAddress: String? = null,
    val telemetrySendIntervalSeconds: Int = 300,
    val lastTelemetrySendTime: Long? = null,
    val isSendingTelemetry: Boolean = false,
    // Telemetry request state
    val telemetryRequestEnabled: Boolean = false,
    val telemetryRequestIntervalSeconds: Int = 900,
    val lastTelemetryRequestTime: Long? = null,
    val isRequestingTelemetry: Boolean = false,
    // Telemetry host mode (acting as collector for others)
    val telemetryHostModeEnabled: Boolean = false,
    // Allowed requesters for host mode (empty = allow all)
    val telemetryAllowedRequesters: Set<String> = emptySet(),
    // Contacts (for allowed requesters picker)
    val contacts: List<EnrichedContact> = emptyList(),
    // Protocol versions (for About screen)
    val reticulumVersion: String? = null,
    val lxmfVersion: String? = null,
    val bleReticulumVersion: String? = null,
    val lxstVersion: String? = null,
    // Card expansion states (all collapsed by default)
    val cardExpansionStates: Map<String, Boolean> =
        SettingsCardId.entries.associate { it.name to false },
    // Update checker state
    val updateCheckResult: network.columba.app.service.AppUpdateResult = network.columba.app.service.AppUpdateResult.Idle,
    val includePrereleaseUpdates: Boolean = false,
    // Message sort order: false = received time (default), true = sent time
    val sortMessagesBySentTime: Boolean = false,
    // User-configured bottom navigation tabs (normalized: Settings pinned last,
    // max NavTab.MAX_TABS entries). Matches the persisted value via sanitize().
    val bottomNavTabs: List<network.columba.app.navigation.NavTab> = network.columba.app.navigation.NavTab.DEFAULT,
    // Destination hash of the last-browsed NomadNet node, or null when none.
    val nomadNetLastNodeHash: String? = null,
    // Path of the last-browsed NomadNet page (deep page), or null when none.
    val nomadNetLastViewPath: String? = null,
) {
    /**
     * True when the EFFECTIVELY rendered filter diverges from the config
     * the running daemon was constructed with — drives the "Restart
     * required to apply" affordance on the Advanced card and the filter
     * screen. Both sides go through [AnnounceFilterConfig.effective] so
     * dormant edits (custom aspects while not hosting, optional aspects
     * while the gate is off) never demand a connection-dropping restart,
     * and the discovery aspect compares forced-through, matching what the
     * config builders render.
     */
    val announceFilterPending: Boolean
        get() =
            AnnounceFilterConfig(
                enabled = announceFilterEnabled,
                whileHosting = announceFilterWhileHosting,
                allowNodes = announceFilterAllowNodes,
                allowCalls = announceFilterAllowCalls,
                allowDiscovery = announceFilterAllowDiscovery || discoverInterfacesEnabled,
                customAspects = announceFilterCustomAspects,
                maxHops = announceFilterMaxHops,
            ).effective(shareInstanceHostingEnabled) !=
                appliedAnnounceFilter.effective(shareInstanceHostingEnabled)
}

@Suppress("TooManyFunctions", "LargeClass") // ViewModel with many user interaction methods is expected
@HiltViewModel
class SettingsViewModel
    @Suppress("LongParameterList") // ViewModel with many DI dependencies is expected
    @Inject
    constructor(
        @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
        private val settingsRepository: SettingsRepository,
        private val identityRepository: IdentityRepository,
        private val rnsBackend: RnsBackend,
        private val rnsCore: RnsCore,
        private val rnsLxmf: RnsLxmf,
        private val rnsTransportAdmin: RnsTransportAdmin,
        private val rnsTelephony: network.columba.app.rns.api.RnsTelephony,
        private val interfaceConfigManager: network.columba.app.service.InterfaceConfigManager,
        private val propagationNodeManager: PropagationNodeManager,
        private val locationSharingManager: network.columba.app.service.LocationSharingManager,
        private val interfaceRepository: InterfaceRepository,
        private val mapTileSourceManager: MapTileSourceManager,
        private val telemetryCollectorManager: TelemetryCollectorManager,
        private val contactRepository: ContactRepository,
        private val updateChecker: network.columba.app.service.UpdateChecker,
        private val crashReportManager: network.columba.app.util.CrashReportManager,
        private val notificationHelper: NotificationHelper,
    ) : ViewModel() {
        companion object {
            private const val TAG = "SettingsViewModel"
            private const val INIT_DELAY_MS = 500L // Allow Reticulum service to initialize
            private const val MAX_RETRIES = 3
            private const val RETRY_DELAY_MS = 1000L
            private const val SHARED_INSTANCE_MONITOR_INTERVAL_MS = 5_000L // Check every 5 seconds
            private const val SHARED_INSTANCE_PORT = 37428 // Default RNS shared instance port (for logging)

            /**
             * Controls whether shared instance monitors are started in init.
             * Set to false for unit testing to avoid infinite loops.
             * @suppress VisibleForTesting
             */
            internal var enableMonitors = true

            /**
             * TCP reachability check used by [sharedInstanceAvailability] to
             * detect a co-hosted shared master while Columba is in own-mode.
             * Defaults to the real [SharedInstanceProbe.isAvailable]; swapped
             * for a stub in unit tests so no real socket connect runs on the
             * JVM test host.
             * @suppress VisibleForTesting
             */
            internal var sharedInstanceProbe: suspend (
                host: String,
                port: Int,
                timeoutMs: Int,
            ) -> Boolean = { host, port, timeoutMs ->
                SharedInstanceProbe.isAvailable(host, port, timeoutMs)
            }
        }

        private val _state =
            MutableStateFlow(
                SettingsState(
                    // Start with default theme - actual theme loads asynchronously in loadSettings()
                    selectedTheme = PresetTheme.VIBRANT,
                ),
            )
        val state: StateFlow<SettingsState> = _state.asStateFlow()

        // The filter the RUNNING daemon was actually built with, read from
        // the config snapshot the :reticulum process writes at both config-
        // build sites (cold start in ColumbaApplication, Apply & Restart in
        // InterfaceConfigManager). Deriving "applied" from the snapshot —
        // not from current preferences — keeps the pending-restart hint
        // truthful across activity re-creation (a saved-but-unrestarted
        // change must stay pending) and edits racing a restart (values
        // saved after the config builder read DataStore are NOT what the
        // daemon got). Missing/unreadable snapshot falls back to shipped
        // defaults, which is exactly what a fresh-install daemon runs.
        private val _appliedAnnounceFilter = MutableStateFlow(AnnounceFilterConfig())

        /** Re-reads the daemon's build-time filter from the config snapshot. */
        private fun refreshAppliedAnnounceFilter() {
            viewModelScope.launch(Dispatchers.IO) {
                val applied =
                    runCatching {
                        ReticulumConfigSnapshot.read(context)?.configWithoutKey
                    }.getOrNull()?.let {
                        AnnounceFilterConfig(
                            enabled = it.announceFilterEnabled,
                            whileHosting = it.announceFilterWhileHosting,
                            allowNodes = it.announceFilterAllowNodes,
                            allowCalls = it.announceFilterAllowCalls,
                            allowDiscovery = it.announceFilterAllowDiscovery,
                            customAspects = it.announceFilterCustomAspects,
                            maxHops = it.announceFilterMaxHops,
                        )
                    } ?: AnnounceFilterConfig()
                _appliedAnnounceFilter.value = applied
            }
        }

        private val _sharedInstanceAccessEvents = MutableSharedFlow<SharedInstanceAccessEvent>(extraBufferCapacity = 1)
        val sharedInstanceAccessEvents: SharedFlow<SharedInstanceAccessEvent> =
            _sharedInstanceAccessEvents.asSharedFlow()

        /**
         * The active RNS backend's capabilities — forwards [RnsBackend.capabilities].
         * `ColumbaNavigation` provides this into `LocalCapabilities` above the
         * NavHost so any screen can capability-gate its UI (Phase D).
         */
        val capabilities: StateFlow<network.columba.app.rns.api.BackendCapabilities> =
            rnsBackend.capabilities

        // Track when we first noticed shared instance disconnected
        private var sharedInstanceDisconnectedTime: Long? = null
        private var sharedInstanceMonitorJob: Job? = null
        private var sharedInstanceAvailabilityJob: Job? = null

        init {
            // Anchor the pending-restart hint to the filter the running
            // daemon was actually built with (config snapshot), not to
            // current preferences.
            refreshAppliedAnnounceFilter()
            loadSettings()
            // Always load location sharing settings (not dependent on monitors)
            loadLocationSharingSettings()
            loadImageCompressionSettings()
            // Load map source settings
            loadMapSourceSettings()
            // Load notifications enabled setting
            loadNotificationsSettings()
            // Load start-on-boot preference (boot receiver reads the mirrored copy)
            loadAutoStartOnBoot()
            // Load user-configured bottom navigation tabs
            loadBottomNavTabs()
            // Load privacy settings
            loadPrivacySettings()
            // Load protocol versions for About screen
            fetchProtocolVersions()
            loadTelemetryCollectorSettings()
            // Load contacts for allowed requesters picker
            loadContacts()
            // Load update checker settings and maybe check on startup
            loadUpdateSettings()
            // Always start sync state monitoring (no infinite loops, needed for UI)
            startSyncStateMonitor()
            if (enableMonitors) {
                startSharedInstanceMonitor()
                // Phase D wiring: gate the availability monitor on the
                // backend capability rather than the legacy hard-false.
                // capabilities is a StateFlow seeded with UNKNOWN before
                // the backend service binds, so we COLLECT instead of
                // reading .value once — the guard is permanently false at
                // init-time but becomes true the moment the real per-
                // flavor snapshot arrives. The monitor drives the
                // hosting/conflict flags for the Share-Instance toggle on
                // python; on kotlin both flags stay false (capability
                // gate skips the poll), so the collector is cheap there.
                viewModelScope.launch {
                    capabilities.collect { caps ->
                        val wants = caps.performance.sharedInstanceAvailabilityChecks ||
                            caps.performance.shareInstanceHosting
                        if (wants && sharedInstanceAvailabilityJob?.isActive != true) {
                            // One-shot prime so the "Change pending" hint
                            // appears immediately when the daemon's running
                            // config disagrees with the persisted toggle
                            // (e.g., snapshot-driven FGS self-init came up
                            // with stale config). The periodic monitor below
                            // would otherwise wait ~12s (INIT_DELAY_MS * 4)
                            // for its first poll, leaving the user staring
                            // at a toggle that looks honoured but isn't.
                            //
                            // Wait for loadSettings() to populate DataStore-
                            // backed state before priming. applySettingsUpdate's
                            // init anchor (~line 502) sets `applied = persisted`
                            // on every combine emission while isLoading=true, so
                            // a prime that fires earlier is silently overwritten
                            // — and reading isHostingShareInstanceConflict before
                            // shareInstanceHostingEnabled has loaded also forces
                            // conflict=false, hiding genuine conflicts.
                            viewModelScope.launch {
                                _state.first { !it.isLoading }
                                runCatching {
                                    updateHostingShareInstanceState(
                                        isOnline = sharedInstanceAvailability(),
                                        currentState = _state.value,
                                    )
                                }.onFailure { e ->
                                    Log.d(TAG, "One-shot prime skipped (${e::class.simpleName}): ${e.message}")
                                }
                            }
                            startSharedInstanceAvailabilityMonitor()
                        }
                    }
                }
                startRelayMonitor()
                startLocationSharingMonitor()
                startTelemetryCollectorMonitor()
            }
        }

        @Suppress("LongMethod") // Complex flow combination logic is best kept together for readability
        private fun loadSettings() {
            viewModelScope.launch {
                // Add initial delay to allow Reticulum service and DataStore to fully initialize
                // This prevents race conditions during app startup
                delay(INIT_DELAY_MS)

                // Get active identity from database for display name
                val activeIdentity = identityRepository.getActiveIdentitySync()
                val defaultName = activeIdentity?.displayName ?: "Unknown Peer"

                // Seed identity fields immediately from DB to keep host picker stable
                // on cold starts before Reticulum identity APIs are ready.
                if (activeIdentity != null) {
                    _state.update {
                        it.copy(
                            identityHash = it.identityHash ?: activeIdentity.identityHash,
                            destinationHash = it.destinationHash ?: activeIdentity.destinationHash,
                        )
                    }
                }

                // Load identity information from Reticulum
                val identityInfo = loadIdentityInfo()

                Log.d(TAG, "Loaded active identity: ${activeIdentity?.displayName} (${activeIdentity?.identityHash?.take(8)})")
                Log.d(TAG, "Loaded identity hash from Reticulum: ${identityInfo.first?.take(8)}")

                // Collect all settings flows and update state
                try {
                    // Load custom themes and convert to AppTheme list
                    val customThemesFlow =
                        settingsRepository
                            .getAllCustomThemes()
                            .map { themeDataList ->
                                themeDataList.map { themeData ->
                                    settingsRepository.customThemeDataToAppTheme(themeData)
                                }
                            }

                    combine(
                        identityRepository.activeIdentity,
                        settingsRepository.autoAnnounceEnabledFlow,
                        settingsRepository.autoAnnounceIntervalHoursFlow,
                        settingsRepository.lastAutoAnnounceTimeFlow,
                        settingsRepository.nextAutoAnnounceTimeFlow,
                        settingsRepository.themePreferenceFlow,
                        customThemesFlow,
                        settingsRepository.preferOwnInstanceFlow,
                        settingsRepository.isSharedInstanceFlow,
                        settingsRepository.rpcKeyFlow,
                        settingsRepository.transportNodeEnabledFlow,
                        settingsRepository.batteryProfileFlow,
                        settingsRepository.defaultDeliveryMethodFlow,
                        // Sync state flows - included here to avoid race conditions with separate collectors
                        // Note: isSyncing is excluded because it changes rapidly (true→false in ms)
                        // and would cause excessive recomposition. It's handled separately.
                        propagationNodeManager.lastSyncTimestamp,
                        settingsRepository.autoRetrieveEnabledFlow,
                        settingsRepository.retrievalIntervalSecondsFlow,
                        settingsRepository.shareInstanceHostingEnabledFlow,
                        settingsRepository.crashReportingConsentFlow,
                        settingsRepository.themeModeFlow,
                        settingsRepository.announceFilterEnabledFlow,
                        settingsRepository.announceFilterWhileHostingFlow,
                        settingsRepository.announceFilterAllowNodesFlow,
                        settingsRepository.announceFilterAllowCallsFlow,
                        settingsRepository.announceFilterAllowDiscoveryFlow,
                        settingsRepository.announceFilterCustomAspectsFlow,
                        settingsRepository.announceFilterMaxHopsFlow,
                        settingsRepository.discoverInterfacesEnabledFlow,
                        _appliedAnnounceFilter,
                    ) { flows ->
                        @Suppress("UNCHECKED_CAST")
                        val activeIdentity = flows[0] as network.columba.app.data.db.entity.LocalIdentityEntity?

                        @Suppress("UNCHECKED_CAST")
                        val autoAnnounceEnabled = flows[1] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val intervalHours = flows[2] as Int

                        @Suppress("UNCHECKED_CAST")
                        val lastAnnounceTime = flows[3] as Long?

                        @Suppress("UNCHECKED_CAST")
                        val nextAnnounceTime = flows[4] as Long?

                        @Suppress("UNCHECKED_CAST")
                        val selectedTheme = flows[5] as AppTheme

                        @Suppress("UNCHECKED_CAST")
                        val customThemes = flows[6] as List<AppTheme>

                        @Suppress("UNCHECKED_CAST")
                        val preferOwnInstance = flows[7] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val isSharedInstance = flows[8] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val rpcKey = flows[9] as String?

                        @Suppress("UNCHECKED_CAST")
                        val transportNodeEnabled = flows[10] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val batteryProfile = flows[11] as BatteryProfile

                        @Suppress("UNCHECKED_CAST")
                        val defaultDeliveryMethod = flows[12] as String

                        // Sync state from flows (not preserved from _state.value to avoid races)
                        // Note: isSyncing is handled separately to avoid rapid recomposition
                        @Suppress("UNCHECKED_CAST")
                        val lastSyncTimestamp = flows[13] as Long?

                        @Suppress("UNCHECKED_CAST")
                        val autoRetrieveEnabled = flows[14] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val retrievalIntervalSeconds = flows[15] as Int

                        @Suppress("UNCHECKED_CAST")
                        val shareInstanceHostingEnabled = flows[16] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val crashReportingEnabled = flows[17] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val themeMode = flows[18] as ThemeMode

                        @Suppress("UNCHECKED_CAST")
                        val announceFilterEnabled = flows[19] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val announceFilterWhileHosting = flows[20] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val announceFilterAllowNodes = flows[21] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val announceFilterAllowCalls = flows[22] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val announceFilterAllowDiscovery = flows[23] as Boolean

                        @Suppress("UNCHECKED_CAST")
                        val announceFilterCustomAspects = flows[24] as List<String>

                        @Suppress("UNCHECKED_CAST")
                        val announceFilterMaxHops = flows[25] as Int

                        @Suppress("UNCHECKED_CAST")
                        val discoverInterfacesEnabled = flows[26] as Boolean

                        val appliedFilter = flows[27] as AnnounceFilterConfig

                        val displayName = activeIdentity?.displayName ?: defaultName
                        val resolvedIdentityHash = identityInfo.first ?: activeIdentity?.identityHash ?: _state.value.identityHash
                        val resolvedDestinationHash = identityInfo.second ?: activeIdentity?.destinationHash ?: _state.value.destinationHash

                        SettingsState(
                            displayName = displayName,
                            defaultDisplayName = defaultName,
                            isLoading = false,
                            showSaveSuccess = _state.value.showSaveSuccess,
                            autoAnnounceEnabled = autoAnnounceEnabled,
                            autoAnnounceIntervalHours = intervalHours,
                            lastAutoAnnounceTime = lastAnnounceTime,
                            nextAutoAnnounceTime = nextAnnounceTime,
                            isManualAnnouncing = _state.value.isManualAnnouncing,
                            showManualAnnounceSuccess = _state.value.showManualAnnounceSuccess,
                            manualAnnounceError = _state.value.manualAnnounceError,
                            identityHash = resolvedIdentityHash,
                            destinationHash = resolvedDestinationHash,
                            showQrDialog = _state.value.showQrDialog,
                            // Profile icon from active identity
                            iconName = activeIdentity?.iconName,
                            iconForegroundColor = activeIdentity?.iconForegroundColor,
                            iconBackgroundColor = activeIdentity?.iconBackgroundColor,
                            selectedTheme = selectedTheme,
                            customThemes = customThemes,
                            themeMode = themeMode,
                            isRestarting = _state.value.isRestarting,
                            networkStatus = _state.value.networkStatus,
                            // Shared instance state from repository (set by service)
                            isSharedInstance = isSharedInstance,
                            preferOwnInstance = preferOwnInstance,
                            isSharedInstanceBannerExpanded = _state.value.isSharedInstanceBannerExpanded,
                            rpcKey = rpcKey,
                            // Preserve state from availability monitor
                            sharedInstanceOnline = _state.value.sharedInstanceOnline,
                            sharedInstanceAvailable = _state.value.sharedInstanceAvailable,
                            wasUsingSharedInstance = _state.value.wasUsingSharedInstance,
                            // Preserve relay state from startRelayMonitor()
                            currentRelayName = _state.value.currentRelayName,
                            currentRelayHops = _state.value.currentRelayHops,
                            autoSelectPropagationNode = _state.value.autoSelectPropagationNode,
                            // Transport node + battery profile state
                            transportNodeEnabled = transportNodeEnabled,
                            batteryProfile = batteryProfile,
                            // Collected separately (loadAutoStartOnBoot); preserve it
                            // instead of letting the default clobber the user's choice.
                            autoStartOnBoot = _state.value.autoStartOnBoot,
                            crashReportingEnabled = crashReportingEnabled,
                            // Share-instance hosting: persisted preference reflected
                            // immediately. `applied` anchors to the persisted value
                            // on the first emission (isLoading flips false in the
                            // same applySettingsUpdate that processes this state) —
                            // at VM-creation time the daemon is running with whatever
                            // is in DataStore now, so applied == persisted at t=0.
                            // Subsequent emissions preserve _state.value.applied so
                            // toggles produce the divergence that drives the "Change
                            // pending" hint until restartService completes.
                            shareInstanceHostingEnabled = shareInstanceHostingEnabled,
                            appliedShareInstanceHosting =
                                if (_state.value.isLoading) {
                                    shareInstanceHostingEnabled
                                } else {
                                    _state.value.appliedShareInstanceHosting
                                },
                            isHostingSharedInstance = _state.value.isHostingSharedInstance,
                            isHostingShareInstanceConflict = _state.value.isHostingShareInstanceConflict,
                            // Announce filter: persisted values reflected
                            // immediately; `applied` is the snapshot the
                            // running daemon was built with (written by the
                            // :reticulum process at both config-build sites),
                            // re-read on init and after every restart — so a
                            // saved-but-unrestarted change keeps the hint
                            // even across activity re-creation.
                            announceFilterEnabled = announceFilterEnabled,
                            announceFilterWhileHosting = announceFilterWhileHosting,
                            announceFilterAllowNodes = announceFilterAllowNodes,
                            announceFilterAllowCalls = announceFilterAllowCalls,
                            announceFilterAllowDiscovery = announceFilterAllowDiscovery,
                            announceFilterCustomAspects = announceFilterCustomAspects,
                            announceFilterMaxHops = announceFilterMaxHops,
                            appliedAnnounceFilter = appliedFilter,
                            discoverInterfacesEnabled = discoverInterfacesEnabled,
                            // Message delivery state
                            defaultDeliveryMethod = defaultDeliveryMethod,
                            tryPropagationOnFail = _state.value.tryPropagationOnFail,
                            // Sync state from flows (included in combine to avoid race conditions)
                            autoRetrieveEnabled = autoRetrieveEnabled,
                            retrievalIntervalSeconds = retrievalIntervalSeconds,
                            lastSyncTimestamp = lastSyncTimestamp,
                            // isSyncing handled separately to avoid rapid recomposition
                            isSyncing = _state.value.isSyncing,
                            // Preserve location sharing state from loadLocationSharingSettings()
                            locationSharingEnabled = _state.value.locationSharingEnabled,
                            activeSharingSessions = _state.value.activeSharingSessions,
                            defaultSharingDuration = _state.value.defaultSharingDuration,
                            locationPrecisionRadius = _state.value.locationPrecisionRadius,
                            preciseLocationPromptDismissed = _state.value.preciseLocationPromptDismissed,
                            // Preserve map source state from loadMapSourceSettings()
                            mapSourceHttpEnabled = _state.value.mapSourceHttpEnabled,
                            mapSourceRmspEnabled = _state.value.mapSourceRmspEnabled,
                            mapMarkerDeclutterEnabled = _state.value.mapMarkerDeclutterEnabled,
                            rmspServerCount = _state.value.rmspServerCount,
                            hasOfflineMaps = _state.value.hasOfflineMaps,
                            // Preserve telemetry collector state from loadTelemetryCollectorSettings()
                            telemetryCollectorEnabled = _state.value.telemetryCollectorEnabled,
                            telemetryCollectorAddress = _state.value.telemetryCollectorAddress,
                            telemetrySendIntervalSeconds = _state.value.telemetrySendIntervalSeconds,
                            lastTelemetrySendTime = _state.value.lastTelemetrySendTime,
                            isSendingTelemetry = _state.value.isSendingTelemetry,
                            // Preserve telemetry request state from loadTelemetryCollectorSettings()
                            telemetryRequestEnabled = _state.value.telemetryRequestEnabled,
                            telemetryRequestIntervalSeconds = _state.value.telemetryRequestIntervalSeconds,
                            lastTelemetryRequestTime = _state.value.lastTelemetryRequestTime,
                            isRequestingTelemetry = _state.value.isRequestingTelemetry,
                            // Preserve telemetry host mode state from loadTelemetryCollectorSettings()
                            telemetryHostModeEnabled = _state.value.telemetryHostModeEnabled,
                            // Preserve allowed requesters and contacts from loadTelemetryCollectorSettings()
                            telemetryAllowedRequesters = _state.value.telemetryAllowedRequesters,
                            contacts = _state.value.contacts,
                            // Preserve notifications state from loadNotificationsSettings()
                            notificationsEnabled = _state.value.notificationsEnabled,
                            // Preserve privacy state from loadPrivacySettings()
                            blockUnknownSenders = _state.value.blockUnknownSenders,
                            allowCallsFromContactsOnly = _state.value.allowCallsFromContactsOnly,
                            allowVoiceCalls = _state.value.allowVoiceCalls,
                            // Set by loadPrivacySettings() from DataStore; the combine above
                            // rebuilds this snapshot on any flow change, so carry it over or
                            // the chooser snaps back to FULL.
                            notificationPrivacyLevel = _state.value.notificationPrivacyLevel,
                            // Preserve message size limit from loadLocationSharingSettings()
                            incomingMessageSizeLimitKb = _state.value.incomingMessageSizeLimitKb,
                            // Preserve message sorting from loadLocationSharingSettings()
                            sortMessagesBySentTime = _state.value.sortMessagesBySentTime,
                            // Preserve bottom nav tabs + last-browsed NomadNet node
                            // from loadBottomNavTabs()
                            bottomNavTabs = _state.value.bottomNavTabs,
                            nomadNetLastNodeHash = _state.value.nomadNetLastNodeHash,
                            nomadNetLastViewPath = _state.value.nomadNetLastViewPath,
                            // Preserve protocol versions from fetchProtocolVersions()
                            reticulumVersion = _state.value.reticulumVersion,
                            lxmfVersion = _state.value.lxmfVersion,
                            bleReticulumVersion = _state.value.bleReticulumVersion,
                            lxstVersion = _state.value.lxstVersion,
                            // Preserve card expansion states
                            cardExpansionStates = _state.value.cardExpansionStates,
                            // Preserve update checker state from loadUpdateSettings()
                            updateCheckResult = _state.value.updateCheckResult,
                            includePrereleaseUpdates = _state.value.includePrereleaseUpdates,
                        )
                    }.distinctUntilChanged().collect { newState ->
                        applySettingsUpdate(newState)
                    }
                } catch (e: CancellationException) {
                    Log.d(TAG, "Settings flow collection cancelled")
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error collecting settings flows", e)
                    val preservedIdentityHash = identityInfo.first ?: _state.value.identityHash
                    val preservedDestinationHash = identityInfo.second ?: _state.value.destinationHash
                    // Still set loading to false so UI doesn't hang
                    _state.value =
                        _state.value.copy(
                            displayName = defaultName,
                            defaultDisplayName = defaultName,
                            isLoading = false,
                            identityHash = preservedIdentityHash,
                            destinationHash = preservedDestinationHash,
                            selectedTheme = PresetTheme.VIBRANT,
                        )
                }
            }
        }

        /**
         * Apply a new settings state snapshot, handling shared-instance transitions.
         */
        private fun applySettingsUpdate(newState: SettingsState) {
            val previousState = _state.value

            // Initialize sharedInstanceOnline on first load:
            // If isSharedInstance is true at startup, the shared instance was online when we connected
            val isFirstLoadWithSharedInstance =
                previousState.isLoading && !newState.isLoading && newState.isSharedInstance
            val needsOnlineInit = isFirstLoadWithSharedInstance && !newState.sharedInstanceOnline
            val initializedOnline =
                if (needsOnlineInit) {
                    Log.d(
                        TAG,
                        "Initializing sharedInstanceOnline=true since isSharedInstance=true at startup",
                    )
                    true
                } else {
                    newState.sharedInstanceOnline
                }

            // Log state for debugging
            if (previousState.isSharedInstance != newState.isSharedInstance) {
                Log.i(
                    TAG,
                    "isSharedInstance changed: ${previousState.isSharedInstance} -> ${newState.isSharedInstance}, " +
                        "preferOwnInstance=${newState.preferOwnInstance}",
                )
            }

            // Detect transition: was using shared instance, now not, and user didn't choose this
            // This indicates the shared instance went offline and RNS auto-switched
            val wasUsingShared =
                if (previousState.isSharedInstance &&
                    !newState.isSharedInstance &&
                    !newState.preferOwnInstance // User didn't actively choose own instance
                ) {
                    Log.i(
                        TAG,
                        "Detected shared instance went offline - " +
                            "Columba auto-switched to own instance",
                    )
                    true
                } else {
                    // Keep current value unless shared comes back online
                    previousState.wasUsingSharedInstance
                }

            // Preserve protocol versions — they're populated asynchronously by
            // fetchProtocolVersions() and aren't part of the settings flow's shape,
            // so they'd revert to null on every settings emission without this.
            _state.value =
                newState.copy(
                    sharedInstanceOnline = initializedOnline,
                    wasUsingSharedInstance = wasUsingShared,
                    reticulumVersion = previousState.reticulumVersion,
                    lxmfVersion = previousState.lxmfVersion,
                    bleReticulumVersion = previousState.bleReticulumVersion,
                    lxstVersion = previousState.lxstVersion,
                )
            Log.d(
                TAG,
                "Settings updated: displayName=${newState.displayName}, " +
                    "autoAnnounce=${newState.autoAnnounceEnabled}, " +
                    "interval=${newState.autoAnnounceIntervalHours}h, " +
                    "theme=${newState.selectedTheme}, " +
                    "customThemes=${newState.customThemes.size}",
            )
        }

        /**
         * Load identity and destination hashes.
         * Returns Pair(identityHashHex, destinationHashHex), both nullable.
         */
        private suspend fun loadIdentityInfo(): Pair<String?, String?> {
            var attemptCount = 0
            var lastException: Exception? = null

            while (attemptCount < MAX_RETRIES) {
                try {
                    // Get identity
                    val identityResult = rnsLxmf.getLxmfIdentity()
                    if (!identityResult.isSuccess) {
                        Log.w(TAG, "Identity result was not successful on attempt ${attemptCount + 1}")
                        attemptCount++
                        if (attemptCount < MAX_RETRIES) {
                            delay(RETRY_DELAY_MS)
                        }
                        continue
                    }

                    val identity = identityResult.getOrNull()
                    if (identity == null) {
                        Log.w(TAG, "Identity is null on attempt ${attemptCount + 1}")
                        attemptCount++
                        if (attemptCount < MAX_RETRIES) {
                            delay(RETRY_DELAY_MS)
                        }
                        continue
                    }

                    // Get destination
                    val destinationResult = rnsLxmf.getLxmfDestination()
                    if (!destinationResult.isSuccess) {
                        Log.w(TAG, "Destination result was not successful on attempt ${attemptCount + 1}")
                        attemptCount++
                        if (attemptCount < MAX_RETRIES) {
                            delay(RETRY_DELAY_MS)
                        }
                        continue
                    }

                    val destination = destinationResult.getOrNull()
                    if (destination == null) {
                        Log.w(TAG, "Destination is null on attempt ${attemptCount + 1}")
                        attemptCount++
                        if (attemptCount < MAX_RETRIES) {
                            delay(RETRY_DELAY_MS)
                        }
                        continue
                    }

                    // Convert to hex strings
                    val identityHashHex = identity.hash.joinToString("") { "%02x".format(it) }
                    val destinationHashHex = destination.hexHash

                    Log.d(TAG, "Successfully loaded identity info on attempt ${attemptCount + 1}")
                    return Pair(identityHashHex, destinationHashHex)
                } catch (e: Exception) {
                    lastException = e
                    Log.w(TAG, "Attempt ${attemptCount + 1} failed to get identity info: ${e.message}")
                }

                attemptCount++
                if (attemptCount < MAX_RETRIES) {
                    delay(RETRY_DELAY_MS)
                }
            }

            Log.e(TAG, "Failed to get identity info after $MAX_RETRIES attempts", lastException)
            return Pair(null, null)
        }

        private fun fetchProtocolVersions() {
            viewModelScope.launch {
                try {
                    // Add initial delay to allow Reticulum service to fully initialize
                    delay(INIT_DELAY_MS * 4)

                    var rnsVersion: String? = null
                    var lxmfVer: String? = null
                    var bleVer: String? = null
                    var lxstVer: String? = null

                    // Retry up to 3 times if versions are null (service might not be bound yet).
                    // BackendCapabilities.versions is the seam contract — reads the StateFlow's
                    // current value each retry so a late-bound backend's version snapshot lands.
                    repeat(3) { attempt ->
                        val versions = rnsBackend.capabilities.value.versions
                        rnsVersion = versions.reticulum
                        lxmfVer = versions.lxmf
                        bleVer = versions.bleReticulum
                        lxstVer = versions.lxst

                        val hasAnyVersion =
                            rnsVersion != null ||
                                lxmfVer != null ||
                                bleVer != null ||
                                lxstVer != null
                        if (hasAnyVersion) {
                            return@repeat
                        }

                        if (attempt < 2) {
                            delay(1000)
                        }
                    }

                    _state.update {
                        it.copy(
                            reticulumVersion = rnsVersion,
                            lxmfVersion = lxmfVer,
                            bleReticulumVersion = bleVer,
                            lxstVersion = lxstVer,
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to fetch protocol versions", e)
                }
            }
        }

        fun updateDisplayName(newDisplayName: String) {
            viewModelScope.launch {
                try {
                    // Get active identity
                    val activeIdentity = identityRepository.getActiveIdentitySync()

                    if (activeIdentity != null) {
                        // Update the display name in the database
                        val nameToSave = newDisplayName.trim()
                        identityRepository
                            .updateDisplayName(activeIdentity.identityHash, nameToSave)
                            .onSuccess {
                                Log.d(TAG, "Display name updated successfully to: $nameToSave")
                                // Show success message
                                _state.value = _state.value.copy(showSaveSuccess = true)
                            }.onFailure { error ->
                                Log.e(TAG, "Failed to update display name", error)
                            }
                    } else {
                        Log.w(TAG, "Cannot update display name - no active identity")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error updating display name", e)
                }
            }
        }

        fun clearSaveSuccess() {
            _state.value = _state.value.copy(showSaveSuccess = false)
        }

        /**
         * Update the icon appearance (icon, foreground color, background color) for the active identity.
         *
         * @param iconName Material Design Icon name (e.g., "account", "star"), or null to clear
         * @param foregroundColor Hex RGB color for icon foreground (e.g., "FFFFFF"), or null to clear
         * @param backgroundColor Hex RGB color for icon background (e.g., "1E88E5"), or null to clear
         */
        fun updateIconAppearance(
            iconName: String?,
            foregroundColor: String?,
            backgroundColor: String?,
        ) {
            viewModelScope.launch {
                try {
                    val activeIdentity = identityRepository.getActiveIdentitySync()

                    if (activeIdentity != null) {
                        identityRepository
                            .updateIconAppearance(
                                activeIdentity.identityHash,
                                iconName,
                                foregroundColor,
                                backgroundColor,
                            ).onSuccess {
                                Log.d(TAG, "Icon appearance updated successfully")
                                _state.value = _state.value.copy(showSaveSuccess = true)
                            }.onFailure { error ->
                                Log.e(TAG, "Failed to update icon appearance", error)
                            }
                    } else {
                        Log.w(TAG, "Cannot update icon appearance - no active identity")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error updating icon appearance", e)
                }
            }
        }

        /**
         * Get the effective display name (custom or default) to be used in announces and messages.
         */
        fun getEffectiveDisplayName(): String = state.value.displayName

        /**
         * Toggle the QR code dialog visibility.
         */
        fun toggleQrDialog(show: Boolean) {
            _state.value = _state.value.copy(showQrDialog = show)
        }

        // Auto-announce methods

        /**
         * Toggle auto-announce enabled state.
         */
        fun toggleAutoAnnounce(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAutoAnnounceEnabled(enabled)
                Log.d(TAG, "Auto-announce ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Update the auto-announce interval in hours.
         */
        fun setAnnounceInterval(hours: Int) {
            viewModelScope.launch {
                settingsRepository.saveAutoAnnounceIntervalHours(hours)
                Log.d(TAG, "Auto-announce interval set to $hours hours")
            }
        }

        /**
         * Trigger a manual announce immediately.
         */
        fun triggerManualAnnounce() {
            viewModelScope.launch {
                try {
                    _state.value =
                        _state.value.copy(
                            isManualAnnouncing = true,
                            showManualAnnounceSuccess = false,
                            manualAnnounceError = null,
                        )
                    Log.d(TAG, "Triggering manual announce...")

                    // Get display name. A cleared (blank) name is announced as
                    // the canonical "Anonymous Peer" (displayNameForAnnounce) so
                    // the peer's visible name matches the automatic-announce
                    // path and the app's own UI, rather than degrading to a
                    // hash-based "Peer XXXX" fallback on the receiver.
                    val displayName = displayNameForAnnounce(state.value.displayName)

                    val result = rnsCore.triggerAutoAnnounce(displayName)

                    if (result.isSuccess) {
                        // Update last announce timestamp
                        val timestamp = System.currentTimeMillis()
                        settingsRepository.saveLastAutoAnnounceTime(timestamp)

                        _state.value =
                            _state.value.copy(
                                isManualAnnouncing = false,
                                showManualAnnounceSuccess = true,
                            )
                        Log.d(TAG, "Manual announce successful")

                        // Auto-dismiss success message after 3 seconds
                        delay(3000)
                        clearManualAnnounceStatus()
                    } else {
                        val error =
                            AnnounceError(
                                AnnounceErrorReason.UNKNOWN,
                                result.exceptionOrNull()?.message,
                            )
                        _state.value =
                            _state.value.copy(
                                isManualAnnouncing = false,
                                manualAnnounceError = error,
                            )
                        Log.e(TAG, "Manual announce failed: ${error.detail}")

                        // Auto-dismiss error message after 5 seconds
                        delay(5000)
                        clearManualAnnounceStatus()
                    }
                } catch (e: Exception) {
                    _state.value =
                        _state.value.copy(
                            isManualAnnouncing = false,
                            manualAnnounceError = AnnounceError(AnnounceErrorReason.TRIGGER_FAILED, e.message),
                        )
                    Log.e(TAG, "Error triggering manual announce", e)

                    // Auto-dismiss error message after 5 seconds
                    delay(5000)
                    clearManualAnnounceStatus()
                }
            }
        }

        /**
         * Clear manual announce status messages.
         */
        fun clearManualAnnounceStatus() {
            _state.value =
                _state.value.copy(
                    showManualAnnounceSuccess = false,
                    manualAnnounceError = null,
                )
        }

        // Theme methods

        /**
         * Set the app theme.
         * The theme will be applied immediately and persisted across app restarts.
         *
         * @param theme The theme to apply
         */
        fun setTheme(theme: AppTheme) {
            viewModelScope.launch {
                settingsRepository.saveThemePreference(theme)
                Log.d(TAG, "Theme changed to: ${theme.getIdentifier()}")
            }
        }

        /**
         * Set the theme mode (System/Light/Dark).
         * The mode is applied immediately and persisted across app restarts.
         *
         * @param mode The theme mode to apply
         */
        fun setThemeMode(mode: ThemeMode) {
            viewModelScope.launch {
                settingsRepository.saveThemeModePreference(mode)
                Log.d(TAG, "Theme mode changed to: ${mode.name}")
            }
        }

        /**
         * Apply a custom theme by its ID
         */
        fun applyCustomTheme(themeId: Long) {
            viewModelScope.launch {
                try {
                    val themeData = settingsRepository.getCustomThemeById(themeId)
                    if (themeData != null) {
                        val appTheme = settingsRepository.customThemeDataToAppTheme(themeData)
                        settingsRepository.saveThemePreference(appTheme)
                        Log.d(TAG, "Applied custom theme: ${appTheme.displayName}")
                    } else {
                        Log.e(TAG, "Failed to apply custom theme: Theme ID $themeId not found")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error applying custom theme", e)
                }
            }
        }

        fun shutdownService() {
            viewModelScope.launch {
                try {
                    Log.i(TAG, "User requested service shutdown")

                    // Set shutdown flag so restart mechanisms (onDestroy, START_STICKY) stay stopped
                    // Use commit() to ensure flag is on disk before service process reads it
                    context
                        .getSharedPreferences(SettingsRepository.PREFS_NAME_LOCAL, android.content.Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(SettingsRepository.KEY_IS_USER_SHUTDOWN, true)
                        .commit()

                    // Unbind FIRST to prevent auto-rebind if the service process crashes.
                    // Do NOT call rnsCore.shutdown() — its async cleanup can crash the
                    // service process before ACTION_STOP is delivered, triggering auto-rebind
                    // which restarts the service. ACTION_STOP handles shutdown internally
                    // in the service process. unbindService() was a legacy no-op.

                    // Send ACTION_STOP to actually stop the foreground service and remove notification
                    val stopIntent =
                        android.content.Intent(context, network.columba.app.rns.host.ReticulumService::class.java).apply {
                            action = network.columba.app.rns.host.ReticulumService.ACTION_STOP
                        }
                    androidx.core.content.ContextCompat
                        .startForegroundService(context, stopIntent)

                    Log.i(TAG, "Service shutdown complete")
                } catch (e: Exception) {
                    Log.e(TAG, "Error shutting down service", e)
                }
            }
        }

        fun restartService() {
            viewModelScope.launch {
                try {
                    Log.i(TAG, "User requested service restart")
                    _state.value = _state.value.copy(isRestarting = true)

                    // Use InterfaceConfigManager which handles the full restart lifecycle:
                    // 1. Shutdown current service
                    // 2. Restart the service process
                    // 3. Re-initialize with config from database
                    interfaceConfigManager
                        .applyInterfaceChanges(
                            onServiceReady = {
                                // Restart completed: the daemon now reflects the
                                // persisted shareInstanceHosting preference, so
                                // sync the "applied" mirror used by the pending-
                                // changes affordance. Reading via viewModelScope
                                // because onServiceReady runs on the IPC thread.
                                viewModelScope.launch {
                                    val applied = settingsRepository.getShareInstanceHostingEnabled()
                                    _state.value = _state.value.copy(
                                        isRestarting = false,
                                        appliedShareInstanceHosting = applied,
                                    )
                                }
                            },
                        ).onSuccess {
                            Log.i(TAG, "Service restart completed successfully")
                            // The daemon rebuilt from the snapshot
                            // InterfaceConfigManager just wrote — read
                            // "applied" from that snapshot, NOT from
                            // current prefs (an edit saved after the
                            // config builder read DataStore is not what
                            // the daemon got). Read after the full apply:
                            // onServiceReady now fires before the snapshot
                            // write, so a read there races the writer and
                            // can pin the old filter as "applied".
                            refreshAppliedAnnounceFilter()
                        }.onFailure { error ->
                            Log.e(TAG, "Service restart failed: ${error.message}", error)
                        }.getOrThrow() // Convert failure to exception for catch block
                } catch (e: Exception) {
                    Log.e(TAG, "Error restarting service", e)
                    _state.value = _state.value.copy(isRestarting = false)
                }
            }
        }

        /**
         * Restart service after shared instance went offline.
         * Called automatically when we detect shared instance is no longer available.
         * After restart, Python will detect no shared instance and use Columba's own interfaces.
         * Keeps wasUsingSharedInstance = true to show informational banner after restart.
         */
        private fun restartServiceAfterSharedInstanceLost() {
            viewModelScope.launch {
                try {
                    Log.i(TAG, "Auto-restarting service after shared instance went offline")

                    // Set preferOwnInstance = true since we're now using own instance
                    // This ensures the toggle shows the correct state after restart
                    settingsRepository.savePreferOwnInstance(true)

                    // Use InterfaceConfigManager which handles the full restart lifecycle
                    // Python will check for shared instance, find it offline, and use own interfaces
                    interfaceConfigManager
                        .applyInterfaceChanges(
                            onServiceReady = { _state.value = _state.value.copy(isRestarting = false) },
                        ).onSuccess {
                            Log.i(TAG, "Service restart completed - now using Columba's own instance")
                        }.onFailure { error ->
                            Log.e(TAG, "Service restart failed: ${error.message}", error)
                        }.getOrThrow()

                    // Keep wasUsingSharedInstance = true to show informational banner
                    _state.value =
                        _state.value.copy(
                            wasUsingSharedInstance = true,
                        )
                } catch (e: Exception) {
                    Log.e(TAG, "Error restarting service after shared instance lost", e)
                    _state.value =
                        _state.value.copy(
                            isRestarting = false,
                            wasUsingSharedInstance = true,
                        )
                }
            }
        }

        // Shared instance methods

        /**
         * Toggle the prefer own instance setting.
         * When enabled, Columba will use its own RNS instance even if a shared one is available.
         */
        fun togglePreferOwnInstance(preferOwn: Boolean) {
            viewModelScope.launch {
                settingsRepository.savePreferOwnInstance(preferOwn)
                Log.d(TAG, "Prefer own instance set to: $preferOwn")
                // Restart service to apply the change
                if (!_state.value.isRestarting) {
                    restartService()
                }
            }
        }

        /**
         * Toggle the shared instance banner expansion state.
         */
        fun toggleSharedInstanceBannerExpanded(expanded: Boolean) {
            _state.value = _state.value.copy(isSharedInstanceBannerExpanded = expanded)
        }

        /**
         * Toggle the expansion state of a settings card.
         *
         * @param cardId The card to toggle
         * @param expanded Whether the card should be expanded
         */
        fun toggleCardExpanded(
            cardId: SettingsCardId,
            expanded: Boolean,
        ) {
            _state.update {
                it.copy(
                    cardExpansionStates = it.cardExpansionStates + (cardId.name to expanded),
                )
            }
        }

        /**
         * Save the RPC key for shared instance authentication.
         * When the key changes, restart the service to apply it.
         *
         * Handles multiple input formats:
         * - Raw hex key: "e17abc123..."
         * - Sideband config format: "shared_instance_type = tcp\nrpc_key = e17abc123..."
         */
        fun saveRpcKey(rpcKey: String?) {
            viewModelScope.launch {
                val parsedKey = parseRpcKey(rpcKey)
                settingsRepository.saveRpcKey(parsedKey)
                Log.d(TAG, "RPC key ${if (parsedKey != null) "updated" else "cleared"}")
                // Restart service to apply the change
                if (!_state.value.isRestarting && _state.value.isSharedInstance) {
                    restartService()
                }
            }
        }

        /**
         * Parse RPC key from various input formats.
         * Extracts the hex key value from Sideband's config export format.
         */
        internal fun parseRpcKey(input: String?): String? {
            if (input.isNullOrBlank()) return null

            // Check if it's the Sideband config format (contains "rpc_key")
            val rpcKeyPattern = Regex("""rpc_key\s*=\s*([a-fA-F0-9]+)""")
            val match = rpcKeyPattern.find(input)

            val result =
                when {
                    match != null -> {
                        val key = match.groupValues[1]
                        Log.d(TAG, "Parsed RPC key from config format (${key.length} chars)")
                        key
                    }
                    input.trim().matches(Regex("^[a-fA-F0-9]+$")) -> {
                        val trimmed = input.trim()
                        Log.d(TAG, "Using raw hex RPC key (${trimmed.length} chars)")
                        trimmed
                    }
                    else -> {
                        Log.w(TAG, "Invalid RPC key format, ignoring")
                        null
                    }
                }
            return result
        }

        /**
         * Start monitoring shared instance connection status.
         * Tracks network status changes for logging purposes.
         *
         * Note: The actual detection of shared instance going offline is now handled
         * in loadSettings() combine flow, which detects when isSharedInstance transitions
         * from true to false while sharedInstanceOnline is false.
         */
        private fun startSharedInstanceMonitor() {
            sharedInstanceMonitorJob?.cancel()
            sharedInstanceMonitorJob =
                viewModelScope.launch {
                    // Wait for initial setup
                    delay(INIT_DELAY_MS * 2)

                    // Monitor the service's network status for logging
                    rnsCore.networkStatus.collect { status ->
                        _state.update { it.copy(networkStatus = status) }
                        val currentState = _state.value

                        // Only log when we're using a shared instance
                        if (currentState.isSharedInstance && !currentState.preferOwnInstance) {
                            val isConnected = status is NetworkStatus.READY

                            if (!isConnected) {
                                if (sharedInstanceDisconnectedTime == null) {
                                    sharedInstanceDisconnectedTime = System.currentTimeMillis()
                                    Log.d(TAG, "Shared instance network status: $status")
                                }
                            } else {
                                // Connection restored
                                if (sharedInstanceDisconnectedTime != null) {
                                    Log.d(TAG, "Shared instance connection restored")
                                    sharedInstanceDisconnectedTime = null
                                }
                            }
                        } else {
                            // Not in shared instance mode, reset tracking
                            sharedInstanceDisconnectedTime = null
                        }
                    }
                }
        }

        /**
         * Dismiss the shared instance lost warning without taking action.
         */
        fun dismissSharedInstanceLostWarning() {
            _state.value = _state.value.copy(wasUsingSharedInstance = false)
            // Reset timer so warning doesn't immediately reappear
            sharedInstanceDisconnectedTime = System.currentTimeMillis()
        }

        /**
         * Handle shared instance loss by switching to own instance.
         */
        fun switchToOwnInstanceAfterLoss() {
            viewModelScope.launch {
                Log.i(TAG, "User chose to switch to own instance after shared instance loss")
                _state.value = _state.value.copy(wasUsingSharedInstance = false)
                settingsRepository.savePreferOwnInstance(true)
                if (!_state.value.isRestarting) {
                    restartService()
                }
            }
        }

        /**
         * Poll the daemon for "are we the master?" and compute the
         * hosting-conflict flag, then write both to `_state` only when
         * something changed. Lives next to [startSharedInstanceAvailabilityMonitor]
         * but is `suspend` because the IPC call is suspend; pulled out so
         * the monitor body stays inside detekt's cyclomatic-complexity
         * threshold (the monitor already has 5 nested if-branches for the
         * existing client/auto-restart logic).
         *
         * Conflict semantics: `isOnline && !isHosting` means "a shared
         * instance exists on this device and it is not us." When the user
         * also has hosting enabled, that's a conflict — Sideband (or
         * similar) is the master and we yielded.
         */
        private suspend fun updateHostingShareInstanceState(
            isOnline: Boolean,
            currentState: SettingsState,
        ) {
            val isHosting = rnsTransportAdmin.isHostingSharedInstance()
            val isConflict =
                currentState.shareInstanceHostingEnabled && isOnline && !isHosting
            // `appliedShareInstanceHosting` reflects what the running daemon
            // is doing, not what's in DataStore. The previous init-time
            // anchor assumed daemon == persisted at startup, which doesn't
            // hold when the FGS self-init path (BackendInitializer +
            // ReticulumConfigSnapshot) brings the daemon up with stale
            // config before UI's `rnsCore.initialize(newConfig)` runs —
            // and that call no-ops because `PythonRnsRuntime.start()`
            // early-returns when `running.get()` is true. Without this
            // sync, the user can see persisted=ON but daemon=OFF with no
            // "Change pending" hint, exactly the reported symptom.
            //
            // `isHosting || isConflict` because a hosting conflict (user
            // wants host but Sideband already holds 37428) still means the
            // daemon honoured the toggle in the only way it could —
            // tapping Restart wouldn't help there.
            val newApplied = isHosting || isConflict
            val changed =
                isHosting != currentState.isHostingSharedInstance ||
                    isConflict != currentState.isHostingShareInstanceConflict ||
                    newApplied != currentState.appliedShareInstanceHosting
            if (changed) {
                _state.value = _state.value.copy(
                    isHostingSharedInstance = isHosting,
                    isHostingShareInstanceConflict = isConflict,
                    appliedShareInstanceHosting = newApplied,
                )
            }
        }

        /**
         * React to a shared-instance availability poll result: update
         * `sharedInstanceOnline`, auto-restart onto Columba's own instance if a
         * shared instance we were using went offline, clear the informational
         * "was using shared" flag when it returns, and toggle the "newly
         * available" banner. Extracted from [startSharedInstanceAvailabilityMonitor]
         * to keep that loop under detekt's cyclomatic-complexity threshold (the
         * monitor already carries the network/restart guard + the BackendNotReady
         * skip).
         */
        private suspend fun applySharedInstanceOnlineState(
            isOnline: Boolean,
            currentState: SettingsState,
        ) {
            // Update sharedInstanceOnline if changed
            if (isOnline != currentState.sharedInstanceOnline) {
                Log.d(TAG, "Shared instance online status changed: $isOnline")

                // Detect shared instance going offline while we were using it
                val wasUsingShared = currentState.sharedInstanceOnline && currentState.isSharedInstance
                val shouldAutoRestart = !isOnline && wasUsingShared && !currentState.preferOwnInstance
                if (shouldAutoRestart) {
                    Log.i(
                        TAG,
                        "Shared instance went offline while we were using it - " +
                            "restarting with Columba's own instance",
                    )
                    // Copy from _state.value, NOT currentState: the
                    // updateHostingShareInstanceState() call earlier
                    // in this iteration may have already written
                    // fresh isHostingSharedInstance / Conflict values
                    // that the stale currentState snapshot would
                    // silently revert. Same reasoning at the else
                    // branch below.
                    _state.value =
                        _state.value.copy(
                            sharedInstanceOnline = isOnline,
                            wasUsingSharedInstance = true,
                            isRestarting = true,
                        )
                    // Restart service - Python will detect no shared instance
                    // and initialize with Columba's own interfaces
                    restartServiceAfterSharedInstanceLost()
                } else {
                    _state.value = _state.value.copy(sharedInstanceOnline = isOnline)
                }
            }

            // Clear wasUsingSharedInstance when shared instance comes back online
            if (isOnline && currentState.wasUsingSharedInstance) {
                Log.i(TAG, "Shared instance is back online - clearing informational state")
                _state.value = _state.value.copy(wasUsingSharedInstance = false)
            }

            // Trigger "newly available" notification if applicable
            // (only when not currently using shared and notification not already shown)
            if (isOnline &&
                !currentState.isSharedInstance &&
                !currentState.sharedInstanceAvailable
            ) {
                Log.i(TAG, "Shared instance became available on port $SHARED_INSTANCE_PORT")
                _state.value = _state.value.copy(sharedInstanceAvailable = true)
            } else if (!isOnline && currentState.sharedInstanceAvailable) {
                // Shared instance went away, clear notification
                Log.d(TAG, "Shared instance no longer available")
                _state.value = _state.value.copy(sharedInstanceAvailable = false)
            }
        }

        /**
         * Determines whether a shared Reticulum instance is available on this
         * host for the Settings UI to offer (or return to).
         *
         * ORs two independent signals:
         *
         * - [RnsTransportAdmin.isSharedInstanceAvailable] - the live daemon's
         *   own mode: true when Columba is connected to another app's shared
         *   master (shared-client) or is itself the master (hosting).
         * - [SharedInstanceProbe.isAvailable] - a direct TCP connect to
         *   127.0.0.1:37428, the same reachability check
         *   [network.columba.app.rns.api.util.SharedInstanceProbe.shouldShareInstance]
         *   uses to decide whether the daemon can join a shared master.
         *
         * The daemon flag alone is a *current-mode* signal, not an
         * *availability* signal: in steady own-instance mode it is false even
         * while Sideband (or another RNS app) still hosts the shared master.
         * The UI's card visibility, the toggle's enable logic, and the
         * "No shared instance available" hint are all designed around
         * availability, so without the probe the card vanishes and the
         * switch-back-to-shared toggle becomes unreachable after any restart
         * that lands Columba in own-mode - the user is trapped in that mode.
         *
         * Best-effort: probe/IPC failures are logged and yield whichever
         * signal did succeed (false if both fail), never crashing the caller.
         * The probe runs on [Dispatchers.IO] (blocking socket connect with a
         * 1s timeout per attempt, bounded retries, worst case ~3.6s) so the
         * main thread is never blocked; it only runs inside the monitor's
         * coroutine, where a slower probe delays the next availability
         * update rather than the UI.
         *
         * Cancellation is rethrown: if this monitor job is cancelled while
         * the IO probe is in flight, treating that as `false` would be read
         * as a real "shared instance lost" transition and could trigger an
         * unnecessary service restart during monitor replacement / teardown.
         *
         * [sharedInstanceProbe] is the seam used for the TCP reachability
         * check; it defaults to [SharedInstanceProbe.isAvailable] and can be
         * swapped in unit tests (which have no real RNS master to connect to).
         */
        private suspend fun sharedInstanceAvailability(): Boolean {
            // Daemon-mode check first. This is a plain passthrough on purpose:
            // an IPC failure (e.g. BackendNotReady from a dead binder) must
            // propagate to the caller's try/catch so the monitor skips the
            // tick and retries - swallowing it here would turn a dead binder
            // into a false "not available" and hide the banner.
            if (rnsTransportAdmin.isSharedInstanceAvailable()) return true
            // We are in own-mode: a shared instance is still "available" if
            // another app's master is reachable, so the banner stays visible
            // and the toggle can switch back to shared. The probe is
            // best-effort (a failed connect simply means "not probed").
            // CancellationException is rethrown so a cancelled monitor job is
            // never misread as a real "shared instance lost" transition (see
            // the method docs); only genuine probe/IPC failures yield false.
            return try {
                withContext(Dispatchers.IO) {
                    sharedInstanceProbe(
                        "127.0.0.1",
                        SHARED_INSTANCE_PORT,
                        SharedInstanceProbe.DEFAULT_TIMEOUT_MS,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "shared instance probe failed; yielding not-available: ${e.message}",
                    e,
                )
                false
            }
        }

        /**
         * Start monitoring for shared instance availability.
         * This periodically queries the service to check if a shared instance is reachable.
         * Updates sharedInstanceOnline for toggle enable logic and sharedInstanceAvailable
         * for "newly available" notifications.
         *
         * Also clears wasUsingSharedInstance when the shared instance comes back online.
         */
        private fun startSharedInstanceAvailabilityMonitor() {
            sharedInstanceAvailabilityJob?.cancel()
            sharedInstanceAvailabilityJob =
                viewModelScope.launch {
                    // Wait for initial setup
                    delay(INIT_DELAY_MS * 4) // Give more time for service to fully start

                    while (true) {
                        val currentState = _state.value

                        // Only monitor when not restarting and network is ready
                        val networkReady = rnsCore.networkStatus.value is NetworkStatus.READY
                        if (!currentState.isRestarting && networkReady) {
                            // Every call in this block reaches the RNS service over
                            // AIDL (isSharedInstanceAvailable + isHostingSharedInstance
                            // inside updateHostingShareInstanceState, plus the restart
                            // path). The bound service binder can be dead while the
                            // app is backgrounded, so any of them may throw
                            // RnsException(BackendNotReady) (COLUMBA-AX). A best-effort
                            // poll must not crash the app: skip the whole tick on any
                            // RnsException and retry next interval, rather than letting
                            // it escape viewModelScope.
                            try {
                                // Availability = "a shared instance is present on
                                // this host", not "are we in shared mode" - the
                                // method also TCP-probes 37428 so the banner
                                // stays visible (and the toggle reachable) in
                                // steady own-mode while a master is hosted.
                                val isOnline = sharedInstanceAvailability()
                                // Hosting/conflict polling runs on the same cadence so
                                // the UI can't see a torn state between the two flags.
                                updateHostingShareInstanceState(isOnline, currentState)
                                applySharedInstanceOnlineState(isOnline, currentState)
                            } catch (e: RnsException) {
                                Log.d(TAG, "Shared-instance poll skipped (${e.error::class.simpleName}): ${e.message}")
                            }
                        }

                        // Wait before next poll
                        delay(SHARED_INSTANCE_MONITOR_INTERVAL_MS)
                    }
                }
        }

        /**
         * Dismiss the shared instance available notification without switching.
         * The sharedInstanceAvailable flag will be set again by monitoring if still available,
         * but the banner won't show again since preferOwnInstance will be true.
         */
        fun dismissSharedInstanceAvailable() {
            viewModelScope.launch {
                Log.d(TAG, "User dismissed shared instance available notification, preferring own")
                // Set preference first - this hides the "available" banner
                settingsRepository.savePreferOwnInstance(true)
                // Note: sharedInstanceAvailable will continue to be updated by monitoring
                // so the toggle knows if switching to shared is possible
            }
        }

        /**
         * Switch to the newly available shared instance.
         */
        fun switchToSharedInstance() {
            viewModelScope.launch {
                Log.i(TAG, "User chose to switch to shared instance")
                _state.value = _state.value.copy(sharedInstanceAvailable = false)
                // Ensure preference is cleared and restart
                settingsRepository.savePreferOwnInstance(false)
                if (!_state.value.isRestarting) {
                    restartService()
                }
            }
        }

        // Message delivery methods

        /**
         * Set the default delivery method for messages.
         * @param method "direct" or "propagated"
         */
        fun setDefaultDeliveryMethod(method: String) {
            viewModelScope.launch {
                settingsRepository.saveDefaultDeliveryMethod(method)
                _state.value = _state.value.copy(defaultDeliveryMethod = method)
                Log.d(TAG, "Default delivery method set to: $method")
            }
        }

        /**
         * Toggle the try propagation on fail setting.
         */
        fun setTryPropagationOnFail(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveTryPropagationOnFail(enabled)
                _state.value = _state.value.copy(tryPropagationOnFail = enabled)
                Log.d(TAG, "Try propagation on fail set to: $enabled")
            }
        }

        /**
         * Toggle auto-select propagation node setting.
         */
        fun setAutoSelectPropagationNode(autoSelect: Boolean) {
            viewModelScope.launch {
                if (autoSelect) {
                    propagationNodeManager.enableAutoSelect()
                }
                settingsRepository.saveAutoSelectPropagationNode(autoSelect)
                _state.value = _state.value.copy(autoSelectPropagationNode = autoSelect)
                Log.d(TAG, "Auto-select propagation node set to: $autoSelect")
            }
        }

        /**
         * Manually add a propagation node by destination hash.
         * Used when user enters a relay hash directly.
         *
         * @param destinationHash 32-character hex destination hash (already validated)
         * @param nickname Optional display name for this relay
         */
        fun addManualPropagationNode(
            destinationHash: String,
            nickname: String?,
        ) {
            viewModelScope.launch {
                propagationNodeManager.addPreferredRelay(destinationHash, nickname)
                Log.d(TAG, "Manual propagation node added: $destinationHash")
            }
        }

        /**
         * Start observing current relay info from PropagationNodeManager.
         * Call this after init to update state with relay information.
         *
         * Uses combine to observe both the relay state AND the auto-select setting.
         * This fixes a bug where when relayInfo was null, the auto-select state
         * would incorrectly default to true instead of reading from the actual setting.
         */
        @OptIn(FlowPreview::class)
        private fun startRelayMonitor() {
            viewModelScope.launch {
                // Combine relay info with the actual auto-select setting from DataStore
                // This ensures UI state is correct even when no relay is selected
                combine(
                    propagationNodeManager.currentRelay,
                    settingsRepository.autoSelectPropagationNodeFlow,
                ) { relayInfo, isAutoSelect ->
                    relayInfo to isAutoSelect
                }
                    // Add debouncing to prevent feedback loops from rapid relay state changes
                    // This ensures the UI doesn't trigger cascading updates during auto-selection
                    .debounce(300) // 300ms debounce - enough to break loops without affecting UX
                    .distinctUntilChanged { old, new ->
                        // Filter out emissions when relay info hasn't changed
                        val (oldRelay, oldAutoSelect) = old
                        val (newRelay, newAutoSelect) = new

                        oldAutoSelect == newAutoSelect &&
                            oldRelay?.destinationHash == newRelay?.destinationHash &&
                            oldRelay?.displayName == newRelay?.displayName &&
                            oldRelay?.hops == newRelay?.hops
                    }.collect { (relayInfo, isAutoSelect) ->
                        _state.value =
                            _state.value.copy(
                                currentRelayName = relayInfo?.displayName,
                                // -1 means unknown hops (relay restored without announce data)
                                currentRelayHops = relayInfo?.hops?.takeIf { it >= 0 },
                                // Use the actual setting from DataStore, not a default
                                autoSelectPropagationNode = isAutoSelect,
                            )
                        if (relayInfo != null) {
                            Log.d(TAG, "Current relay updated: ${relayInfo.displayName} (${relayInfo.hops} hops, autoSelect=$isAutoSelect)")
                        } else {
                            Log.d(TAG, "No relay selected (autoSelect=$isAutoSelect)")
                        }
                    }
            }
        }

        /**
         * Start monitoring isSyncing state.
         * Note: lastSyncTimestamp, autoRetrieveEnabled, and retrievalIntervalSeconds
         * are included in the main loadSettings() combine to avoid race conditions.
         * isSyncing is kept separate because it changes rapidly (true→false in ms).
         */
        private fun startSyncStateMonitor() {
            // Monitor isSyncing separately - it changes rapidly and shouldn't trigger
            // full state recomposition via the main combine
            viewModelScope.launch {
                propagationNodeManager.isSyncing.collect { syncing ->
                    _state.update { it.copy(isSyncing = syncing) }
                }
            }
        }

        // Message retrieval methods

        /**
         * Toggle auto-retrieve enabled state.
         */
        fun setAutoRetrieveEnabled(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAutoRetrieveEnabled(enabled)
                Log.d(TAG, "Auto-retrieve ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Set the retrieval interval in seconds.
         * @param seconds Interval in seconds (30, 60, 120, or 300)
         */
        fun setRetrievalIntervalSeconds(seconds: Int) {
            viewModelScope.launch {
                settingsRepository.saveRetrievalIntervalSeconds(seconds)
                Log.d(TAG, "Retrieval interval set to $seconds seconds")
            }
        }

        /**
         * Trigger a manual sync with the propagation node.
         */
        fun syncNow() {
            viewModelScope.launch {
                Log.d(TAG, "User triggered manual sync")
                propagationNodeManager.triggerSync()
            }
        }

        // Notifications methods

        /**
         * Load notifications settings from the repository.
         * Subscribes to flow updates so the card stays synced with the Notifications page.
         */
        private fun loadNotificationsSettings() {
            viewModelScope.launch {
                settingsRepository.notificationsEnabledFlow.collect { enabled ->
                    _state.update { it.copy(notificationsEnabled = enabled) }
                }
            }
        }

        /**
         * Load the start-on-boot preference. Subscribes so the switch reflects
         * externally-written values (import, debug actions) as well as its own taps.
         */
        private fun loadAutoStartOnBoot() {
            viewModelScope.launch {
                settingsRepository.autoStartOnBootFlow.collect { enabled ->
                    _state.update { it.copy(autoStartOnBoot = enabled) }
                }
            }
        }

        /**
         * Load the user-configured bottom navigation tabs. Subscribes to the
         * persisted value so the bar updates live when the settings card changes.
         * Values pass through [NavTab.sanitize] so a corrupt or stale layout can
         * never render an empty or over-full bar.
         */
        private fun loadBottomNavTabs() {
            viewModelScope.launch {
                settingsRepository.bottomNavTabsFlow.collect { csv ->
                    val tabs = NavTab.sanitize(csv)
                    _state.update { current ->
                        if (current.bottomNavTabs == tabs) current else current.copy(bottomNavTabs = tabs)
                    }
                }
            }
            viewModelScope.launch {
                settingsRepository.nomadNetLastPageFlow.collect { page ->
                    _state.update { current ->
                        if (current.nomadNetLastNodeHash == page.nodeHash &&
                            current.nomadNetLastViewPath == page.viewPath
                        ) current
                        else current.copy(
                            nomadNetLastNodeHash = page.nodeHash,
                            nomadNetLastViewPath = page.viewPath,
                        )
                    }
                }
            }
        }

        /**
         * Persist a new bottom navigation tab layout. The list is sanitized before
         * saving (Settings pinned last, capped at [NavTab.MAX_TABS]), so callers
         * cannot store an invalid layout.
         */
        fun setBottomNavTabs(tabs: List<NavTab>) {
            val sanitized = NavTab.sanitize(tabs.joinToString(",") { it.id })
            viewModelScope.launch {
                settingsRepository.saveBottomNavTabs(sanitized.joinToString(",") { it.id })
                _state.update { it.copy(bottomNavTabs = sanitized) }
                Log.d(TAG, "Bottom navigation tabs updated: ${sanitized.map { it.id }}")
            }
        }

        /**
         * Set the notifications enabled setting.
         * When disabled, all notifications are suppressed.
         */
        fun setNotificationsEnabled(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveNotificationsEnabled(enabled)
                _state.update { it.copy(notificationsEnabled = enabled) }
                Log.d(TAG, "Notifications ${if (enabled) "enabled" else "disabled"}")
            }
        }

        // Privacy methods

        /**
         * Load privacy settings from the repository.
         * Subscribes to flow updates so the card stays synced.
         */
        private fun loadPrivacySettings() {
            viewModelScope.launch {
                settingsRepository.blockUnknownSendersFlow.collect { enabled ->
                    _state.update { it.copy(blockUnknownSenders = enabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.allowCallsFromContactsOnlyFlow.collect { enabled ->
                    _state.update { it.copy(allowCallsFromContactsOnly = enabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.allowVoiceCallsFlow.collect { enabled ->
                    _state.update { it.copy(allowVoiceCalls = enabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.notificationPrivacyLevelFlow.collect { level ->
                    _state.update { it.copy(notificationPrivacyLevel = level) }
                }
            }
        }

        /**
         * Set the block unknown senders setting.
         * When enabled, messages from senders not in contacts are silently discarded.
         */
        fun setBlockUnknownSenders(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveBlockUnknownSenders(enabled)
                _state.update { it.copy(blockUnknownSenders = enabled) }
                Log.d(TAG, "Block unknown senders ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Set the calls-from-contacts-only setting.
         * When enabled, only contacts can establish incoming voice calls; non-contact
         * callers' link attempts are silently dropped in `:reticulum` after caller
         * identification. No runtime AIDL signal needed — the gate reads the cross-process
         * SharedPreferences value per-call.
         */
        fun setAllowCallsFromContactsOnly(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAllowCallsFromContactsOnly(enabled)
                _state.update { it.copy(allowCallsFromContactsOnly = enabled) }
                Log.d(TAG, "Calls-from-contacts-only ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Set how much a received-message notification reveals. Delegates to
         * [NotificationHelper.setMessagePrivacyLevel] so the save runs under the same lock
         * as notification posting, and tightening drops message notifications already shown.
         */
        fun setNotificationPrivacyLevel(level: NotificationPrivacyLevel) {
            viewModelScope.launch {
                try {
                    notificationHelper.setMessagePrivacyLevel(level)
                    Log.d(TAG, "Message privacy level: ${level.name}")
                } catch (e: Exception) {
                    Log.e(TAG, "Error saving message privacy level", e)
                }
            }
        }

        /**
         * Set the master allow-voice-calls setting.
         * When disabled, the inbound LXST telephony destination is deregistered in
         * `:reticulum` and no announces are sent; peers see this device as unreachable
         * for calls. Outbound calls are unaffected.
         *
         * Runtime delivery rides the new `RnsTelephony.setIncomingEnabled` AIDL call —
         * the SharedPreferences write done by `saveAllowVoiceCalls` exists only for the
         * cold-start path (`:reticulum` reads it after restart). If the AIDL call fails
         * the cold-start path eventually applies the desired state, so failures are logged
         * rather than surfaced.
         */
        fun setAllowVoiceCalls(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAllowVoiceCalls(enabled)
                _state.update { it.copy(allowVoiceCalls = enabled) }
                runCatching { rnsTelephony.setIncomingEnabled(enabled) }
                    .onFailure { Log.w(TAG, "setIncomingEnabled($enabled) AIDL call failed", it) }
                Log.d(TAG, "Allow voice calls ${if (enabled) "enabled" else "disabled"}")
            }
        }

        // Transport node methods

        /**
         * Set the transport node enabled setting.
         * When enabled, this device forwards traffic for the mesh network.
         * When disabled, only handles its own traffic.
         * Requires service restart to apply.
         */
        fun setTransportNodeEnabled(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveTransportNodeEnabled(enabled)
                Log.d(TAG, "Transport node ${if (enabled) "enabled" else "disabled"}")
                // Restart service to apply the change
                if (!_state.value.isRestarting) {
                    restartService()
                }
            }
        }

        /**
         * Set the opt-in crash reporting choice (sentry flavor only).
         * Persists the DataStore source of truth + the synchronous startup mirror, and
         * activates/deactivates reporting immediately (no restart required).
         */
        fun setCrashReportingEnabled(enabled: Boolean) {
            viewModelScope.launch {
                crashReportManager.updateCrashReportingConsent(enabled) { granted ->
                    settingsRepository.setCrashReportingConsent(granted)
                }
                Log.d(TAG, "Crash reporting ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Threads P2 feature flag (`threads_enabled`, default off). Exposed as a
         * separate flow rather than through the big combined UiState so toggling
         * it does not recompose the whole settings screen.
         */
        val threadsEnabled: StateFlow<Boolean> =
            settingsRepository
                .threadsEnabledFlow
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = false,
                )

        /** Persist the Threads P2 feature flag. */
        fun setThreadsEnabled(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveThreadsEnabled(enabled)
                Log.d(TAG, "Threads ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * App lock settings. Exposed as a separate flow rather than through the
         * big combined UiState (same rationale as threadsEnabled): toggling it
         * must not recompose the whole settings screen.
         */
        val appLockSettings: StateFlow<AppLockSettings> =
            settingsRepository
                .appLockSettings()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = AppLockSettings(enabled = false, relockIntervalMinutes = 0),
                )

        /** Persist the App lock toggle. */
        fun setAppLockEnabled(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.setAppLockEnabled(enabled)
                Log.d(TAG, "App lock ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /** Persist the App lock re-lock interval (`0` = immediately, `-1` = never). */
        fun setAppLockRelockInterval(minutes: Int) {
            viewModelScope.launch {
                settingsRepository.setAppLockRelockInterval(minutes)
                Log.d(TAG, "App lock re-lock interval: $minutes min")
            }
        }

        /**
         * Whether to show the one-time crash-reporting opt-in dialog. True only for an
         * existing user (onboarding complete) on the sentry flavor who has neither seen the
         * prompt nor already opted in. New users make this choice during onboarding.
         */
        val shouldShowCrashReportingPrompt: StateFlow<Boolean> =
            combine(
                settingsRepository.hasCompletedOnboardingFlow,
                settingsRepository.hasSeenCrashReportingPromptFlow,
                settingsRepository.crashReportingConsentFlow,
            ) { completed, seen, consent ->
                BuildConfig.CRASH_REPORTING_AVAILABLE && completed && !seen && !consent
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = false,
            )

        /** Opt in from the one-time prompt and mark it seen so it never reappears. */
        fun enableCrashReportingFromPrompt() {
            setCrashReportingEnabled(true)
            markCrashReportingPromptSeen()
        }

        /** Decline the one-time prompt; mark it seen so it never reappears. */
        fun dismissCrashReportingPrompt() {
            markCrashReportingPromptSeen()
        }

        private fun markCrashReportingPromptSeen() {
            viewModelScope.launch {
                settingsRepository.markCrashReportingPromptSeen()
            }
        }

        /**
         * Save the RNS shared-instance hosting preference.
         *
         * Deliberately does NOT trigger an immediate service restart: hosting
         * a shared instance flips RNS into master mode and other apps on the
         * device may already be RPCing — a silent restart could drop their
         * sessions mid-call. The UI shows an "Apply & Restart" affordance
         * when `shareInstanceHostingEnabled != appliedShareInstanceHosting`
         * so the user explicitly approves the outage window.
         */
        fun setShareInstanceHostingEnabled(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveShareInstanceHostingEnabled(enabled)
                Log.d(TAG, "Share-instance hosting preference set to $enabled (pending restart to apply)")
            }
        }

        // ---- RNS 1.6.0 announce ingress filter ------------------------------
        //
        // Persist-only, like setShareInstanceHostingEnabled: [filter] is read
        // at Reticulum() construction, so every change surfaces through the
        // "Restart required to apply" affordance (state.announceFilterPending)
        // instead of a silent live flip.

        /** Toggle the master `required_only` gate. */
        fun setAnnounceFilterEnabled(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAnnounceFilterEnabled(enabled)
                Log.d(TAG, "Announce filter enabled set to $enabled (pending restart to apply)")
            }
        }

        /** Toggle filtering while hosting a shared instance. */
        fun setAnnounceFilterWhileHosting(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAnnounceFilterWhileHosting(enabled)
                Log.d(TAG, "Announce filter while-hosting set to $enabled (pending restart to apply)")
            }
        }

        /** Toggle `nomadnetwork.node` through the filter. */
        fun setAnnounceFilterAllowNodes(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAnnounceFilterAllowNodes(enabled)
            }
        }

        /** Toggle `lxst.telephony` through the filter. */
        fun setAnnounceFilterAllowCalls(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAnnounceFilterAllowCalls(enabled)
            }
        }

        /**
         * Toggle `rnstransport.discovery.interface` through the filter.
         * The UI disables this while Auto Discovery is on; the config
         * builders force it true there regardless of the stored value.
         */
        fun setAnnounceFilterAllowDiscovery(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveAnnounceFilterAllowDiscovery(enabled)
            }
        }

        /** `hop_limiter`: 0 = unlimited. */
        fun setAnnounceFilterMaxHops(hops: Int) {
            viewModelScope.launch {
                // Mirrors Reticulum's clamp: 0 = unlimited (line omitted),
                // otherwise the emitted hop_limiter tops out at 128.
                settingsRepository.saveAnnounceFilterMaxHops(hops.coerceIn(0, 128))
            }
        }

        /**
         * Add a custom aspect to the hosting-scoped allow list.
         *
         * @param onResult receives true when stored, false when the string
         *   fails the RNS aspect charset or already exists — the dialog
         *   shows a validation error rather than storing a typo that would
         *   silently block that app's traffic.
         */
        fun addAnnounceFilterAspect(
            aspect: String,
            onResult: (Boolean) -> Unit = {},
        ) {
            viewModelScope.launch {
                val added = settingsRepository.addAnnounceFilterCustomAspect(aspect)
                Log.d(TAG, "Announce filter custom aspect '$aspect' added=$added (pending restart to apply)")
                onResult(added)
            }
        }

        /** Drop a custom aspect from the hosting-scoped allow list. */
        fun removeAnnounceFilterAspect(aspect: String) {
            viewModelScope.launch {
                settingsRepository.removeAnnounceFilterCustomAspect(aspect)
            }
        }

        /** Fetch the live host secret only on demand and hand it directly to the UI. */
        fun copySharedInstanceAccessConfig() {
            viewModelScope.launch {
                val configuration = runCatching {
                    rnsTransportAdmin.getSharedInstanceAccessConfig()
                }.getOrNull()
                _sharedInstanceAccessEvents.emit(
                    configuration?.let(SharedInstanceAccessEvent::Copy)
                        ?: SharedInstanceAccessEvent.Unavailable,
                )
            }
        }

        fun setBatteryProfile(profile: BatteryProfile) {
            viewModelScope.launch {
                try {
                    // Apply the change to the running stack first; only persist and update the
                    // displayed state after it succeeds. If setBatteryProfile throws we don't want
                    // DataStore and the UI to disagree with the actual runtime behaviour.
                    rnsTransportAdmin.setBatteryProfile(profile)
                    settingsRepository.saveBatteryProfile(profile)
                    _state.update { it.copy(batteryProfile = profile) }
                    Log.d(TAG, "Battery profile set to $profile")
                } catch (e: Exception) {
                    // viewModelScope's SupervisorJob would otherwise swallow this — the tap
                    // visibly did nothing, no toast, no revert. Log at least, and leave the
                    // displayed profile unchanged so it still matches the running stack.
                    Log.e(TAG, "Failed to apply battery profile $profile", e)
                }
            }
        }

        // Location sharing methods
        /**
         * Persist the start-on-boot preference.
         *
         * Takes effect on the next boot only (there is nothing to start or stop
         * now); the switch therefore reflects the persisted value immediately
         * instead of showing a "pending" state.
         */
        fun setAutoStartOnBoot(enabled: Boolean) {
            viewModelScope.launch {
                try {
                    settingsRepository.saveAutoStartOnBoot(enabled)
                    _state.update { it.copy(autoStartOnBoot = enabled) }
                    Log.d(TAG, "Start on boot set to $enabled")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to persist start-on-boot preference", e)
                }
            }
        }

        /**
         * Load location sharing settings from the repository.
         * Called unconditionally to ensure settings persist across navigation.
         */
        private fun loadLocationSharingSettings() {
            // Master gate: this toggle is a hard kill-switch for ANY outbound
            // location data — per-conversation sharing AND group-telemetry
            // sends. The toggle's display state mirrors the persisted user
            // preference (`locationSharingEnabledFlow`) directly, NOT a
            // computed status of "is something currently sharing". Per-call
            // sharing actions consult this flag at start-time and refuse when
            // it's off (see LocationSharingManager.startSharing). Active
            // sessions are surfaced separately via the "Currently sharing
            // with" section under the toggle.
            viewModelScope.launch {
                settingsRepository.locationSharingEnabledFlow.collect { enabled ->
                    _state.update { it.copy(locationSharingEnabled = enabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.defaultSharingDurationFlow.collect { duration ->
                    _state.update { it.copy(defaultSharingDuration = duration) }
                }
            }
            viewModelScope.launch {
                settingsRepository.locationPrecisionRadiusFlow.collect { radiusMeters ->
                    _state.update { it.copy(locationPrecisionRadius = radiusMeters) }
                }
            }
            viewModelScope.launch {
                settingsRepository.preciseLocationPromptDismissedFlow.collect { dismissed ->
                    _state.update { it.copy(preciseLocationPromptDismissed = dismissed) }
                }
            }
            viewModelScope.launch {
                settingsRepository.incomingMessageSizeLimitKbFlow.collect { limitKb ->
                    _state.update { it.copy(incomingMessageSizeLimitKb = limitKb) }
                }
            }
            viewModelScope.launch {
                settingsRepository.sortMessagesBySentTime.collect { sortBySent ->
                    _state.update { it.copy(sortMessagesBySentTime = sortBySent) }
                }
            }
            viewModelScope.launch {
                settingsRepository.tryPropagationOnFailFlow.collect { enabled ->
                    _state.update { it.copy(tryPropagationOnFail = enabled) }
                }
            }
        }

        /**
         * Start monitoring active location sharing sessions from the LocationSharingManager.
         * Only called when monitors are enabled.
         */
        private fun startLocationSharingMonitor() {
            viewModelScope.launch {
                locationSharingManager.activeSessions.collect { sessions ->
                    _state.update { it.copy(activeSharingSessions = sessions) }
                }
            }
        }

        /**
         * Set the location sharing enabled setting.
         * When disabled, stops all active sharing sessions.
         */
        fun setLocationSharingEnabled(enabled: Boolean) {
            viewModelScope.launch {
                if (!enabled) {
                    // Hard kill-switch: stop everything currently sharing.
                    // Per-conversation sessions get cease messages + removed,
                    // group telemetry sends pause. Re-enabling later does NOT
                    // auto-resume — under master-gate semantics the toggle is
                    // a gate, not a status mirror. The user has to explicitly
                    // re-start any sharing they want.
                    stopAllSharing()
                    telemetryCollectorManager.setEnabled(false)
                }
                settingsRepository.saveLocationSharingEnabled(enabled)
                Log.d(TAG, "Location sharing ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Stop sharing with a specific contact.
         *
         * @param destinationHash The contact to stop sharing with
         */
        fun stopSharingWith(destinationHash: String) {
            locationSharingManager.stopSharing(destinationHash)
            Log.d(TAG, "Stopped location sharing with $destinationHash")
        }

        /**
         * Stop all active location sharing sessions.
         */
        fun stopAllSharing() {
            locationSharingManager.stopSharing(null)
            Log.d(TAG, "Stopped all location sharing sessions")
        }

        /**
         * Set the default sharing duration.
         *
         * @param duration The SharingDuration enum name (e.g., "ONE_HOUR", "FOUR_HOURS")
         */
        fun setDefaultSharingDuration(duration: String) {
            viewModelScope.launch {
                settingsRepository.saveDefaultSharingDuration(duration)
                Log.d(TAG, "Default sharing duration set to: $duration")
            }
        }

        /**
         * Set the location precision radius.
         *
         * @param radiusMeters 0 for precise, or coarsening radius in meters (100, 1000, 10000, etc.)
         */
        fun setLocationPrecisionRadius(radiusMeters: Int) {
            viewModelScope.launch {
                settingsRepository.saveLocationPrecisionRadius(radiusMeters)
                Log.d(TAG, "Location precision radius set to: ${radiusMeters}m")
                // Send immediate update to all active sharing recipients with new precision
                locationSharingManager.sendImmediateUpdate()
            }
        }

        /** Persist that the user dismissed the precise-location prompt ("Not Now"). */
        fun dismissPreciseLocationPrompt() {
            viewModelScope.launch {
                settingsRepository.savePreciseLocationPromptDismissed(true)
            }
        }

        // Incoming message size limit methods

        /**
         * Set the incoming message size limit.
         * This controls the maximum size of LXMF messages that can be received.
         * Messages exceeding this limit will be rejected by the LXMF router.
         *
         * @param limitKb Size limit in KB (512 to 131072, representing 0.5MB to 128MB)
         */
        fun setIncomingMessageSizeLimit(limitKb: Int) {
            viewModelScope.launch {
                settingsRepository.saveIncomingMessageSizeLimitKb(limitKb)
                Log.d(TAG, "Incoming message size limit set to: ${limitKb}KB")

                // Apply the change at runtime via the protocol
                rnsLxmf.setIncomingMessageSizeLimit(limitKb)

                // Keep the on-disk restart snapshot in sync: a :reticulum-only
                // recovery (UI process dead) reads it, so without this it would
                // resurrect the previous delivery gate (columba#1106)
                ReticulumConfigSnapshot.updateIncomingMessageSizeLimitKb(
                    context,
                    limitKb.toLong(),
                )
            }
        }

        fun setSortMessagesBySentTime(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.setSortMessagesBySentTime(enabled)
                Log.d(TAG, "Sort messages by sent time: $enabled")
            }
        }

        // Image compression methods

        /**
         * Load image compression settings and start monitoring for changes.
         */
        private fun loadImageCompressionSettings() {
            viewModelScope.launch {
                // Load saved preset
                settingsRepository.imageCompressionPresetFlow.collect { preset ->
                    _state.value = _state.value.copy(imageCompressionPreset = preset)
                    Log.d(TAG, "Image compression preset loaded: ${preset.name}")

                    // Update detected preset when AUTO is selected
                    if (preset == ImageCompressionPreset.AUTO) {
                        updateDetectedPreset()
                    }
                }
            }

            // Also monitor interface changes to update detected preset
            viewModelScope.launch {
                interfaceRepository.enabledInterfaces.collect {
                    if (_state.value.imageCompressionPreset == ImageCompressionPreset.AUTO) {
                        updateDetectedPreset()
                    }
                }
            }
        }

        /**
         * Update the detected optimal preset.
         * Since link speed probing now determines the preset at send time,
         * we use MEDIUM as a reasonable default for display purposes.
         */
        private fun updateDetectedPreset() {
            val detected = ImageCompressionPreset.MEDIUM
            _state.value = _state.value.copy(detectedCompressionPreset = detected)
            Log.d(TAG, "Default compression preset: ${detected.name}")
        }

        /**
         * Set the image compression preset.
         *
         * @param preset The compression preset to use
         */
        fun setImageCompressionPreset(preset: ImageCompressionPreset) {
            viewModelScope.launch {
                settingsRepository.saveImageCompressionPreset(preset)
                Log.d(TAG, "Image compression preset set to: ${preset.name}")

                // Update detected preset if AUTO is selected
                if (preset == ImageCompressionPreset.AUTO) {
                    updateDetectedPreset()
                } else {
                    _state.value = _state.value.copy(detectedCompressionPreset = null)
                }
            }
        }

        /**
         * Get the effective compression preset (resolves AUTO to detected).
         */
        fun getEffectiveCompressionPreset(): ImageCompressionPreset {
            val current = _state.value.imageCompressionPreset
            return if (current == ImageCompressionPreset.AUTO) {
                _state.value.detectedCompressionPreset ?: ImageCompressionPreset.HIGH
            } else {
                current
            }
        }

        // Map source methods

        /**
         * Load map source settings from the repository.
         */
        private fun loadMapSourceSettings() {
            viewModelScope.launch {
                settingsRepository.mapSourceHttpEnabledFlow.collect { enabled ->
                    _state.update { it.copy(mapSourceHttpEnabled = enabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.mapSourceRmspEnabledFlow.collect { enabled ->
                    _state.update { it.copy(mapSourceRmspEnabled = enabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.mapMarkerDeclutterEnabledFlow.collect { enabled ->
                    _state.update { it.copy(mapMarkerDeclutterEnabled = enabled) }
                }
            }
            // Collect RMSP server count from MapTileSourceManager
            viewModelScope.launch {
                mapTileSourceManager.observeRmspServerCount().collect { count ->
                    Log.d(TAG, "RMSP server count updated: $count")
                    _state.update { it.copy(rmspServerCount = count) }
                }
            }
            // Collect offline maps availability
            viewModelScope.launch {
                mapTileSourceManager.hasOfflineMaps().collect { hasOffline ->
                    Log.d(TAG, "Has offline maps updated: $hasOffline")
                    _state.update { it.copy(hasOfflineMaps = hasOffline) }
                }
            }
        }

        /**
         * Set the HTTP map source enabled setting.
         *
         * @param enabled Whether HTTP map source is enabled
         */
        fun setMapSourceHttpEnabled(enabled: Boolean) {
            // Allow disabling HTTP - MapScreen now shows a helpful overlay when no sources enabled
            viewModelScope.launch {
                settingsRepository.saveMapSourceHttpEnabled(enabled)
                Log.d(TAG, "HTTP map source ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Set the RMSP map source enabled setting.
         *
         * @param enabled Whether RMSP map source is enabled
         */
        fun setMapSourceRmspEnabled(enabled: Boolean) {
            // Prevent disabling both sources (unless offline maps are available)
            if (!enabled && !_state.value.mapSourceHttpEnabled && !_state.value.hasOfflineMaps) {
                Log.w(TAG, "Cannot disable RMSP when HTTP is also disabled and no offline maps")
                return
            }
            viewModelScope.launch {
                settingsRepository.saveMapSourceRmspEnabled(enabled)
                Log.d(TAG, "RMSP map source ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Set whether map marker decluttering is enabled.
         */
        fun setMapMarkerDeclutterEnabled(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.saveMapMarkerDeclutterEnabled(enabled)
                Log.d(TAG, "Map marker declutter ${if (enabled) "enabled" else "disabled"}")
            }
        }

        // Telemetry collector methods

        /**
         * Load telemetry collector settings from the repository.
         */
        private fun loadTelemetryCollectorSettings() {
            viewModelScope.launch {
                settingsRepository.telemetryCollectorEnabledFlow.collect { enabled ->
                    _state.update { it.copy(telemetryCollectorEnabled = enabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.telemetryCollectorAddressFlow.collect { address ->
                    _state.update { it.copy(telemetryCollectorAddress = address) }
                }
            }
            viewModelScope.launch {
                settingsRepository.telemetrySendIntervalSecondsFlow.collect { interval ->
                    _state.update { it.copy(telemetrySendIntervalSeconds = interval) }
                }
            }
            viewModelScope.launch {
                settingsRepository.lastTelemetrySendTimeFlow.collect { timestamp ->
                    _state.update { it.copy(lastTelemetrySendTime = timestamp) }
                }
            }
            // Request settings
            viewModelScope.launch {
                settingsRepository.telemetryRequestEnabledFlow.collect { enabled ->
                    _state.update { it.copy(telemetryRequestEnabled = enabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.telemetryRequestIntervalSecondsFlow.collect { interval ->
                    _state.update { it.copy(telemetryRequestIntervalSeconds = interval) }
                }
            }
            viewModelScope.launch {
                settingsRepository.lastTelemetryRequestTimeFlow.collect { timestamp ->
                    _state.update { it.copy(lastTelemetryRequestTime = timestamp) }
                }
            }

            // Host mode
            viewModelScope.launch {
                settingsRepository.telemetryHostModeEnabledFlow.collect { enabled ->
                    _state.update { it.copy(telemetryHostModeEnabled = enabled) }
                }
            }

            // Allowed requesters for host mode
            viewModelScope.launch {
                settingsRepository.telemetryAllowedRequestersFlow.collect { allowedHashes ->
                    _state.update { it.copy(telemetryAllowedRequesters = allowedHashes) }
                }
            }
        }

        /**
         * Load contacts for the allowed requesters picker.
         */
        private fun loadContacts() {
            viewModelScope.launch {
                contactRepository.getEnrichedContacts().collect { contacts ->
                    _state.update { it.copy(contacts = contacts) }
                }
            }
        }

        /**
         * Start monitoring telemetry collector state from the manager.
         */
        private fun startTelemetryCollectorMonitor() {
            viewModelScope.launch {
                telemetryCollectorManager.isSending.collect { sending ->
                    _state.update { it.copy(isSendingTelemetry = sending) }
                }
            }
            viewModelScope.launch {
                telemetryCollectorManager.isRequesting.collect { requesting ->
                    _state.update { it.copy(isRequestingTelemetry = requesting) }
                }
            }
            // Mirror master-gate refusals from TelemetryCollectorManager
            // into a user-facing message flow. SettingsScreen renders Toast.
            viewModelScope.launch {
                telemetryCollectorManager.setEnabledRefused.collect {
                    _telemetryCollectorMessage.emit(
                        UiMessage.Text(R.string.location_sharing_off_group_hint),
                    )
                }
            }
        }

        // User-facing feedback for telemetry-collector actions blocked by
        // the master `Settings → Location Sharing` toggle. SettingsScreen
        // subscribes and renders a Toast. Belt-and-suspenders alongside
        // the preemptive UI disable in LocationSharingCard's
        // TelemetryCollectorSection.
        private val _telemetryCollectorMessage = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
        val telemetryCollectorMessage: SharedFlow<UiMessage> = _telemetryCollectorMessage.asSharedFlow()

        /**
         * Set the telemetry collector enabled state.
         * When enabled, location telemetry is automatically sent to the collector.
         */
        fun setTelemetryCollectorEnabled(enabled: Boolean) {
            viewModelScope.launch {
                telemetryCollectorManager.setEnabled(enabled)
                Log.d(TAG, "Telemetry collector ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Set the telemetry collector address.
         *
         * @param address 32-character hex destination hash, or null to clear
         */
        fun setTelemetryCollectorAddress(address: String?) {
            viewModelScope.launch {
                telemetryCollectorManager.setCollectorAddress(address)
                Log.d(TAG, "Telemetry collector address set to: ${address?.take(16) ?: "none"}")
            }
        }

        /**
         * Set the telemetry send interval.
         *
         * @param seconds Interval in seconds (minimum 60, maximum 86400)
         */
        fun setTelemetrySendInterval(seconds: Int) {
            viewModelScope.launch {
                telemetryCollectorManager.setSendIntervalSeconds(seconds)
                Log.d(TAG, "Telemetry send interval set to: ${seconds}s")
            }
        }

        /**
         * Manually trigger a telemetry send to the collector.
         */
        fun sendTelemetryNow() {
            viewModelScope.launch {
                Log.d(TAG, "User triggered manual telemetry send")
                telemetryCollectorManager.sendTelemetryNow()
            }
        }

        /**
         * Set the telemetry request enabled state.
         * When enabled, location telemetry is automatically requested from the collector.
         */
        fun setTelemetryRequestEnabled(enabled: Boolean) {
            viewModelScope.launch {
                telemetryCollectorManager.setRequestEnabled(enabled)
                Log.d(TAG, "Telemetry request ${if (enabled) "enabled" else "disabled"}")
            }
        }

        /**
         * Set the telemetry request interval.
         *
         * @param seconds Interval in seconds (minimum 60, maximum 86400)
         */
        fun setTelemetryRequestInterval(seconds: Int) {
            viewModelScope.launch {
                telemetryCollectorManager.setRequestIntervalSeconds(seconds)
                Log.d(TAG, "Telemetry request interval set to: ${seconds}s")
            }
        }

        /**
         * Manually trigger a telemetry request from the collector.
         */
        fun requestTelemetryNow() {
            viewModelScope.launch {
                Log.d(TAG, "User triggered manual telemetry request")
                telemetryCollectorManager.requestTelemetryNow()
            }
        }

        /**
         * Set the telemetry host mode enabled state.
         * When enabled, this device acts as a collector for others.
         */
        fun setTelemetryHostModeEnabled(enabled: Boolean) {
            viewModelScope.launch {
                telemetryCollectorManager.setHostModeEnabled(enabled)
                Log.d(TAG, "Telemetry host mode set to: $enabled")
            }
        }

        /**
         * Set the allowed requesters for telemetry host mode.
         * Only requesters in the set will receive responses; others will be blocked.
         * If the set is empty, all requests will be blocked.
         *
         * @param allowedHashes Set of 32-character hex identity hash strings
         */
        fun setTelemetryAllowedRequesters(allowedHashes: Set<String>) {
            Log.d(TAG, "setTelemetryAllowedRequesters called with ${allowedHashes.size} hashes: $allowedHashes")
            viewModelScope.launch {
                telemetryCollectorManager.setAllowedRequesters(allowedHashes)
                Log.d(TAG, "Telemetry allowed requesters saved: ${allowedHashes.size}")
            }
        }

        private fun loadUpdateSettings() {
            viewModelScope.launch {
                // Eagerly read the persisted value so the state holds the correct
                // endpoint choice (not the default false) before the user acts.
                val initial = settingsRepository.includePrereleaseUpdates.first()
                _state.update { it.copy(includePrereleaseUpdates = initial) }

                // Continue observing subsequent changes
                settingsRepository.includePrereleaseUpdates.drop(1).collect { include ->
                    _state.update { it.copy(includePrereleaseUpdates = include) }
                }
            }
        }

        fun checkForUpdates(includePrerelease: Boolean = _state.value.includePrereleaseUpdates) {
            _state.update { it.copy(updateCheckResult = network.columba.app.service.AppUpdateResult.Checking) }
            viewModelScope.launch {
                val result = updateChecker.check(includePrerelease)
                _state.update { it.copy(updateCheckResult = result) }
            }
        }

        fun setIncludePrereleaseUpdates(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.setIncludePrereleaseUpdates(enabled)
                // Pass enabled directly to avoid reading potentially stale state
                checkForUpdates(includePrerelease = enabled)
            }
        }
    }
