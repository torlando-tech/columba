package network.columba.app.viewmodel

import androidx.compose.runtime.Immutable

import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.service.AppUpdateResult
import network.columba.app.service.SharingSession
import network.columba.app.navigation.NavTab
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.ui.model.ImageCompressionPreset
import network.columba.app.ui.theme.AppTheme
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode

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
    val notificationReceivedMessage: Boolean = true,
    val notificationReceivedMessageFavorite: Boolean = true,
    val notificationHeardAnnounce: Boolean = false,
    val notificationAnnounceDirectOnly: Boolean = true,
    val notificationAnnounceExcludeTcp: Boolean = true,
    val notificationBleConnected: Boolean = false,
    val notificationBleDisconnected: Boolean = false,
    val hasRequestedNotificationPermission: Boolean = false,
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

