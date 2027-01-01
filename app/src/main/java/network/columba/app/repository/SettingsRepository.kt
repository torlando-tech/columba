package network.columba.app.repository

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import network.columba.app.ui.model.ImageCompressionPreset
import network.columba.app.data.model.MapStylePreference
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.data.repository.CustomThemeRepository
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.nomadnet.NomadNetSavedSites
import network.columba.app.notifications.AnnouncementNotificationPolicy
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.notify.MessageNotificationBridge
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor
import network.columba.app.ui.theme.AppTheme
import network.columba.app.ui.theme.CustomTheme
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Set by [ReplaceFileCorruptionHandler], so a reader can tell "never chosen" apart from
 * "lost when DataStore replaced a corrupt file". Privacy-sensitive settings fail closed
 * on the latter instead of reverting to their revealing default.
 */
private val SETTINGS_CORRUPTION_RECOVERED = booleanPreferencesKey("settings_corruption_recovered")

// Excluded from both cloud backup and device transfers in backup_rules and backup_descriptor.
private val Context.permissionHistory: DataStore<Preferences> by preferencesDataStore(
    name = "device_permissions",
    corruptionHandler = ReplaceFileCorruptionHandler { mutablePreferencesOf() },
)

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler =
        ReplaceFileCorruptionHandler {
            mutablePreferencesOf(SETTINGS_CORRUPTION_RECOVERED to true)
        },
)

/**
 * RNS aspect charset: dot-separated lowercase tokens (`lxmf.delivery`, a
 * joined app's `myapp.data`). Enforced on add so a typo can't silently
 * block that app's traffic; RnsConfigFile re-validates at render time.
 */
private val ANNOUNCE_ASPECT_REGEX = Regex("^[a-z0-9][a-z0-9_-]*(\\.[a-z0-9_-]+)+$")

/**
 * The (node, path) pair of the last NomadNet page the user loaded, published as
 * ONE consistent value so a reader can never see a node without its matching
 * path. Both null on a fresh install (no page browsed yet).
 */
data class NomadNetLastPage(
    val nodeHash: String?,
    val viewPath: String?,
)

/**
 * App lock settings: whether the UI requires a device-credential unlock when
 * returning from the background, and how long it stays unlocked.
 *
 * [relockIntervalMinutes] semantics: `0` = lock immediately on background,
 * `-1` = never re-lock while the process is alive (cold-start-only lock),
 * otherwise the interval in minutes.
 */
data class AppLockSettings(
    val enabled: Boolean,
    val relockIntervalMinutes: Int,
)

/**
 * Repository for managing user settings using DataStore.
 * Currently handles display name persistence.
 */
@Suppress("LargeClass") // Repository managing many user preferences
@Singleton
class SettingsRepository
    internal constructor(
        private val context: Context,
        private val customThemeRepository: CustomThemeRepository,
        private val settingsStore: DataStore<Preferences>,
        private val devicePermissions: DataStore<Preferences> = context.permissionHistory,
    ) {
        @Inject
        constructor(
            @ApplicationContext context: Context,
            customThemeRepository: CustomThemeRepository,
        ) : this(context, customThemeRepository, context.settingsDataStore)

        // All preference flows and edits share the same store, including in tests.
        private val Context.dataStore: DataStore<Preferences> get() = settingsStore

        // The preferred list is shared. Deleting a contact only excludes that specific
        // row for its owner. Removing and re-adding the node gives it a new row ID.
        private fun deletedRelayKey(identity: String) = stringSetPreferencesKey("deleted_preferred_relays_v1_$identity")

        internal suspend fun deletedPreferredRelays(identity: String): Set<String> =
            settingsStore.data.first()[deletedRelayKey(identity)].orEmpty()

        internal suspend fun setPreferredRelayDeleted(identity: String, hash: String, rowId: Long?) {
            val key = deletedRelayKey(identity)
            settingsStore.edit { prefs ->
                val remaining = prefs[key].orEmpty().filterNot { it.endsWith(":$hash") }.toMutableSet()
                if (rowId != null) remaining.add("$rowId:$hash")
                if (remaining.isEmpty()) prefs.remove(key) else prefs[key] = remaining
            }
        }

        private val relayHistoryKey = stringSetPreferencesKey("automatic_relay_health_v1")

        internal suspend fun automaticRelayHistory(identity: String): Map<String, AutomaticRelayHealth> =
            settingsStore.data.first()[relayHistoryKey].orEmpty()
                .mapNotNull(AutomaticRelayHealth::decode)
                .filter { it.identity == identity }
                .associateBy { it.relay }

        internal fun automaticRelayHistoryFlow(identity: String): Flow<Map<String, AutomaticRelayHealth>> =
            settingsStore.data
                .map { preferences ->
                    preferences[relayHistoryKey].orEmpty()
                        .mapNotNull(AutomaticRelayHealth::decode)
                        .filter { it.identity == identity }
                        .associateBy { it.relay }
                }
                .distinctUntilChanged()

        internal suspend fun saveAutomaticRelayHealth(record: AutomaticRelayHealth) {
            settingsStore.edit { prefs ->
                val others = prefs[relayHistoryKey].orEmpty()
                    .mapNotNull(AutomaticRelayHealth::decode)
                    .filterNot { it.identity == record.identity && it.relay == record.relay }
                    .sortedByDescending { it.attempted }
                    .take(AutomaticRelayHealth.MAX_RECORDS - 1)
                prefs[relayHistoryKey] = others.mapTo(mutableSetOf(record.encode())) { it.encode() }
            }
        }

        private object PreferencesKeys {
            val REPLY_OFFER_DISMISSED = booleanPreferencesKey("reply_offer_dismissed")
            val BATTERY_OFFER_DISMISSED = booleanPreferencesKey("battery_offer_dismissed")

            // Notification preferences
            val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
            val NOTIFICATION_RECEIVED_MESSAGE = booleanPreferencesKey("notification_received_message")
            val NOTIFICATION_RECEIVED_MESSAGE_FAVORITE = booleanPreferencesKey("notification_received_message_favorite")
            val NOTIFICATION_HEARD_ANNOUNCE = booleanPreferencesKey("notification_heard_announce")
            val NOTIFICATION_ANNOUNCE_DIRECT_ONLY = booleanPreferencesKey("notification_announce_direct_only")
            val NOTIFICATION_ANNOUNCE_EXCLUDE_TCP = booleanPreferencesKey("notification_announce_exclude_tcp")
            val NOTIFICATION_BLE_CONNECTED = booleanPreferencesKey("notification_ble_connected")
            val NOTIFICATION_BLE_DISCONNECTED = booleanPreferencesKey("notification_ble_disconnected")
            val NOTIFICATION_PRIVACY_LEVEL = stringPreferencesKey("notification_privacy_level")
            val HAS_REQUESTED_NOTIFICATION_PERMISSION = booleanPreferencesKey("has_requested_notification_permission")

            // Location permission preferences
            val HAS_DISMISSED_LOCATION_PERMISSION_SHEET = booleanPreferencesKey("has_dismissed_location_permission_sheet")

            // Onboarding preferences
            val HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")
            val NEEDS_IDENTITY_UNLOCK = booleanPreferencesKey("needs_identity_unlock")

            // One-time "import your current relay" affordance on the preferred-nodes screen.
            val PREFERRED_NODES_IMPORT_OFFERED = booleanPreferencesKey("preferred_nodes_import_offered")

            // Auto-announce preferences
            val AUTO_ANNOUNCE_ENABLED = booleanPreferencesKey("auto_announce_enabled")
            val AUTO_ANNOUNCE_INTERVAL_MINUTES = intPreferencesKey("auto_announce_interval_minutes") // Legacy, for migration
            val AUTO_ANNOUNCE_INTERVAL_HOURS = intPreferencesKey("auto_announce_interval_hours")
            val LAST_AUTO_ANNOUNCE_TIME = longPreferencesKey("last_auto_announce_time")
            val NEXT_AUTO_ANNOUNCE_TIME = longPreferencesKey("next_auto_announce_time") // Scheduled time for next announce
            val NETWORK_CHANGE_ANNOUNCE_TIME = longPreferencesKey("network_change_announce_time") // Cross-process signal for timer reset

            // Service status persistence
            val LAST_SERVICE_STATUS = stringPreferencesKey("last_service_status")

            // Theme preference
            val THEME_PREFERENCE = stringPreferencesKey("app_theme")
            val THEME_MODE_PREFERENCE = stringPreferencesKey("theme_mode")

            // Shared instance preferences
            val PREFER_OWN_INSTANCE = booleanPreferencesKey("prefer_own_instance")
            val IS_SHARED_INSTANCE = booleanPreferencesKey("is_shared_instance")
            val RPC_KEY = stringPreferencesKey("rpc_key")

            // Message delivery preferences
            val DEFAULT_DELIVERY_METHOD = stringPreferencesKey("default_delivery_method")
            val TRY_PROPAGATION_ON_FAIL = booleanPreferencesKey("try_propagation_on_fail")
            val MANUAL_PROPAGATION_NODE = stringPreferencesKey("manual_propagation_node")
            val LAST_PROPAGATION_NODE = stringPreferencesKey("last_propagation_node")
            val AUTO_SELECT_PROPAGATION_NODE = booleanPreferencesKey("auto_select_propagation_node")

            // Message retrieval preferences
            val AUTO_RETRIEVE_ENABLED = booleanPreferencesKey("auto_retrieve_enabled")
            val RETRIEVAL_INTERVAL_SECONDS = intPreferencesKey("retrieval_interval_seconds")
            val LAST_SYNC_TIMESTAMP = longPreferencesKey("last_sync_timestamp")

            // Transport node preferences
            val TRANSPORT_NODE_ENABLED = booleanPreferencesKey("transport_node_enabled")
            val BATTERY_PROFILE = stringPreferencesKey("battery_profile")

            // Start the Reticulum service after a reboot (mirrored to columba_prefs
            // for BootAutostartPolicy, which runs before this DataStore is usable).
            val AUTO_START_ON_BOOT = booleanPreferencesKey("auto_start_on_boot")

            // RNS shared-instance HOSTING (Python backend only — kotlin backend
            // has no SharedInstanceServer). When enabled, the rendered RNS
            // config gets `share_instance = yes` + `shared_instance_type = tcp`
            // and the daemon publishes itself on TCP 37428 so other RNS apps
            // on the device can join it.
            val SHARE_INSTANCE_HOSTING_ENABLED = booleanPreferencesKey("share_instance_hosting_enabled")

            // RNS 1.6.0 announce ingress filter (python backend only —
            // reticulum-kt has no [filter] port). required_only drops
            // untracked announce types before any crypto; the allow-list
            // entries below mirror the UI's locked/optional toggles. All
            // read at Reticulum() construction — changes need a restart.
            val ANNOUNCE_FILTER_ENABLED = booleanPreferencesKey("announce_filter_enabled")
            val ANNOUNCE_FILTER_WHILE_HOSTING = booleanPreferencesKey("announce_filter_while_hosting")
            val ANNOUNCE_FILTER_ALLOW_NODES = booleanPreferencesKey("announce_filter_allow_nodes")
            val ANNOUNCE_FILTER_ALLOW_CALLS = booleanPreferencesKey("announce_filter_allow_calls")
            val ANNOUNCE_FILTER_ALLOW_DISCOVERY = booleanPreferencesKey("announce_filter_allow_discovery")
            val ANNOUNCE_FILTER_CUSTOM_ASPECTS = stringSetPreferencesKey("announce_filter_custom_aspects")
            val ANNOUNCE_FILTER_MAX_HOPS = intPreferencesKey("announce_filter_max_hops")

            // RNS 1.1.x Interface Discovery preferences
            val DISCOVER_INTERFACES_ENABLED = booleanPreferencesKey("discover_interfaces_enabled")
            val AUTOCONNECT_DISCOVERED_COUNT = intPreferencesKey("autoconnect_discovered_count")
            val AUTOCONNECT_IFAC_ONLY = booleanPreferencesKey("autoconnect_ifac_only")
            val AUTOCONNECT_INTERFACE_MODE = stringPreferencesKey("autoconnect_interface_mode")
            // True while a discovery setting (autoconnect count and/or interface
            // mode) changed on the restart-only (Python) backend has been persisted
            // to DataStore but not yet applied via a Reticulum restart. Persisted so
            // the Apply action survives ViewModel recreation; cleared on the next
            // successful restart (which rebuilds the config from DataStore).
            val PENDING_DISCOVERY_RESTART = booleanPreferencesKey("pending_discovery_restart")

            // Location sharing preferences
            val LOCATION_SHARING_ENABLED = booleanPreferencesKey("location_sharing_enabled")
            val DEFAULT_SHARING_DURATION = stringPreferencesKey("default_sharing_duration")
            val LOCATION_PRECISION_RADIUS = intPreferencesKey("location_precision_radius")
            val PRECISE_LOCATION_PROMPT_DISMISSED = booleanPreferencesKey("precise_location_prompt_dismissed")

            // Incoming message size limit
            val INCOMING_MESSAGE_SIZE_LIMIT_KB = intPreferencesKey("incoming_message_size_limit_kb")

            // Image compression preferences
            val IMAGE_COMPRESSION_PRESET = stringPreferencesKey("image_compression_preset")

            // Map source preferences
            val MAP_SOURCE_HTTP_ENABLED = booleanPreferencesKey("map_source_http_enabled")
            val MAP_SOURCE_RMSP_ENABLED = booleanPreferencesKey("map_source_rmsp_enabled")
            val MAP_MARKER_DECLUTTER_ENABLED = booleanPreferencesKey("map_marker_declutter_enabled")
            val MAP_STYLE_PREFERENCE = stringPreferencesKey("map_style_preference")
            val NOMADNET_RENDERING_MODE = stringPreferencesKey("nomadnet_rendering_mode")
            val NOMADNET_IMAGE_LOADING_MODE = stringPreferencesKey("nomadnet_image_loading_mode")
            val NOMADNET_LAST_NODE = stringPreferencesKey("nomadnet_last_node")
            val NOMADNET_LAST_PATH = stringPreferencesKey("nomadnet_last_path")
            val NOMADNET_AUTO_IDENTIFY_NODES = stringSetPreferencesKey("nomadnet_auto_identify_nodes")
            val NOMADNET_SAVED_SITES = stringPreferencesKey("nomadnet_saved_sites")
            val BOTTOM_NAV_TABS = stringPreferencesKey("bottom_nav_tabs")
            val HTTP_ENABLED_FOR_DOWNLOAD = booleanPreferencesKey("http_enabled_for_download")

            // Privacy preferences
            val BLOCK_UNKNOWN_SENDERS = booleanPreferencesKey("block_unknown_senders")
            val ALLOW_CALLS_FROM_CONTACTS_ONLY = booleanPreferencesKey("allow_calls_from_contacts_only")
            val ALLOW_VOICE_CALLS = booleanPreferencesKey("allow_voice_calls")

            // Threads feature flag (threads-spec rollout): default OFF through
            // one beta cycle. The v4→v5 DB migration is additive and ships
            // ahead of this flag on purpose; the flag gates the P2 UI, not
            // persistence.
            val THREADS_ENABLED = booleanPreferencesKey("threads_enabled")

            // Per-card expansion state in the chat list (threads-spec §6.1:
            // "expansion state is per-card local preference"). Set of expanded
            // peer hashes.
            val EXPANDED_CHAT_CARDS = stringSetPreferencesKey("expanded_chat_cards")

            // Telemetry collector preferences
            val TELEMETRY_COLLECTOR_ADDRESS = stringPreferencesKey("telemetry_collector_address")
            val TELEMETRY_COLLECTOR_ENABLED = booleanPreferencesKey("telemetry_collector_enabled")
            val TELEMETRY_SEND_INTERVAL_SECONDS = intPreferencesKey("telemetry_send_interval_seconds")
            val TELEMETRY_REQUEST_ENABLED = booleanPreferencesKey("telemetry_request_enabled")
            val TELEMETRY_REQUEST_INTERVAL_SECONDS = intPreferencesKey("telemetry_request_interval_seconds")
            val LAST_TELEMETRY_SEND_TIME = longPreferencesKey("last_telemetry_send_time")
            val LAST_TELEMETRY_REQUEST_TIME = longPreferencesKey("last_telemetry_request_time")

            // Telemetry host mode (acting as collector for others)
            val TELEMETRY_HOST_MODE_ENABLED = booleanPreferencesKey("telemetry_host_mode_enabled")
            val TELEMETRY_ALLOWED_REQUESTERS = stringSetPreferencesKey("telemetry_allowed_requesters")

            // Message font scale (text size dialog in conversation view)
            val MESSAGE_FONT_SCALE = floatPreferencesKey("message_font_scale")

            // Update checker preferences
            val INCLUDE_PRERELEASE_UPDATES = booleanPreferencesKey("include_prerelease_updates")

            // Message sort order: false = received time (default), true = sent time
            val SORT_MESSAGES_BY_SENT_TIME = booleanPreferencesKey("sort_messages_by_sent_time")

            // Anonymous crash reporting (sentry flavor only). Opt-in: defaults to false.
            val CRASH_REPORTING_CONSENT = booleanPreferencesKey("crash_reporting_consent")

            // Whether the one-time crash-reporting opt-in prompt has been shown to an
            // existing user (who completed onboarding before the feature existed).
            val HAS_SEEN_CRASH_REPORTING_PROMPT = booleanPreferencesKey("has_seen_crash_reporting_prompt")

            // App lock (screen-level re-lock via device credential).
            val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
            // Minutes of background time before re-locking. 0 = immediately,
            // -1 = never re-lock while the process is alive (cold-start-only lock).
            val APP_LOCK_RELOCK_INTERVAL_MINUTES = intPreferencesKey("app_lock_relock_interval_minutes")
        }

        // Cross-process SharedPreferences for service communication
        // with MODE_MULTI_PROCESS for values written by the service process.
        @Suppress("DEPRECATION") // MODE_MULTI_PROCESS is deprecated but necessary for cross-process
        private fun getCrossProcessPrefs(): SharedPreferences =
            context.getSharedPreferences(
                ServiceSettingsAccessor.CROSS_PROCESS_PREFS_NAME,
                Context.MODE_MULTI_PROCESS,
            )

        /**
         * Creates a Flow that observes a Long value from cross-process SharedPreferences.
         * Uses OnSharedPreferenceChangeListener to emit updates reactively.
         */
        private fun crossProcessLongFlow(key: String): Flow<Long?> =
            callbackFlow {
                val prefs = getCrossProcessPrefs()

                // Emit initial value
                val initialValue = prefs.getLong(key, -1L).takeIf { it != -1L }
                trySend(initialValue)

                // Listen for changes
                val listener =
                    SharedPreferences.OnSharedPreferenceChangeListener { sharedPrefs, changedKey ->
                        if (changedKey == key) {
                            val newValue = sharedPrefs.getLong(key, -1L).takeIf { it != -1L }
                            trySend(newValue)
                        }
                    }
                prefs.registerOnSharedPreferenceChangeListener(listener)

                awaitClose {
                    prefs.unregisterOnSharedPreferenceChangeListener(listener)
                }
            }.distinctUntilChanged()

        // App lock settings

        /**
         * Flow of app lock settings (enabled + re-lock interval). Defaults to
         * disabled with immediate re-lock (which is irrelevant while disabled).
         */
        fun appLockSettings(): Flow<AppLockSettings> =
            context.dataStore.data
                .map { preferences ->
                    AppLockSettings(
                        enabled = preferences[PreferencesKeys.APP_LOCK_ENABLED] ?: false,
                        relockIntervalMinutes =
                            preferences[PreferencesKeys.APP_LOCK_RELOCK_INTERVAL_MINUTES] ?: 0,
                    )
                }.distinctUntilChanged()

        /**
         * Enable or disable the app lock.
         */
        suspend fun setAppLockEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.APP_LOCK_ENABLED] = enabled
            }
        }

        /**
         * Set the re-lock interval in minutes. `0` = immediately, `-1` = never
         * re-lock while the process is alive.
         */
        suspend fun setAppLockRelockInterval(minutes: Int) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.APP_LOCK_RELOCK_INTERVAL_MINUTES] = minutes
            }
        }

        // Notification preferences

        /**
         * Flow of the master notifications enabled state.
         * Defaults to true if not set.
         */
        val notificationsEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] ?: true
                }.distinctUntilChanged()

        /**
         * Save the master notifications enabled state.
         *
         * @param enabled Whether notifications are enabled
         */
        suspend fun saveNotificationsEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] = enabled
            }
            mirrorNotificationSettings()
        }

        /**
         * Flow of received message notification preference.
         * Defaults to true if not set.
         */
        val notificationReceivedMessageFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NOTIFICATION_RECEIVED_MESSAGE] ?: true
                }.distinctUntilChanged()

        /**
         * Save the received message notification preference.
         *
         * @param enabled Whether to show received message notifications
         */
        suspend fun saveNotificationReceivedMessage(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATION_RECEIVED_MESSAGE] = enabled
            }
            mirrorNotificationSettings()
        }

        /**
         * Flow of received message from favorite notification preference.
         * Defaults to true if not set.
         */
        val notificationReceivedMessageFavoriteFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NOTIFICATION_RECEIVED_MESSAGE_FAVORITE] ?: true
                }.distinctUntilChanged()

        /**
         * Save the received message from favorite notification preference.
         *
         * @param enabled Whether to show received message from favorite notifications
         */
        suspend fun saveNotificationReceivedMessageFavorite(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATION_RECEIVED_MESSAGE_FAVORITE] = enabled
            }
            mirrorNotificationSettings()
        }

        /**
         * Flow of heard announce notification preference.
         * Defaults to false if not set.
         */
        val notificationHeardAnnounceFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NOTIFICATION_HEARD_ANNOUNCE] ?: false
                }.distinctUntilChanged()

        /**
         * Save the heard announce notification preference.
         *
         * @param enabled Whether to show heard announce notifications
         */
        suspend fun saveNotificationHeardAnnounce(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATION_HEARD_ANNOUNCE] = enabled
            }
        }

        /**
         * Flow of announce direct-only notification preference.
         * When true, only announces with 1 hop (direct neighbors) trigger notifications.
         * Defaults to true if not set.
         */
        val notificationAnnounceDirectOnlyFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NOTIFICATION_ANNOUNCE_DIRECT_ONLY] ?: true
                }.distinctUntilChanged()

        /**
         * Save the announce direct-only notification preference.
         *
         * @param enabled Whether to only notify for direct (1-hop) announces
         */
        suspend fun saveNotificationAnnounceDirectOnly(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATION_ANNOUNCE_DIRECT_ONLY] = enabled
            }
        }

        /**
         * Flow of announce exclude-TCP notification preference.
         * When true, announces received via TCP interfaces are excluded from notifications.
         * Defaults to true if not set.
         */
        val notificationAnnounceExcludeTcpFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NOTIFICATION_ANNOUNCE_EXCLUDE_TCP] ?: true
                }.distinctUntilChanged()

        /**
         * Save the announce exclude-TCP notification preference.
         *
         * @param enabled Whether to exclude TCP announces from notifications
         */
        suspend fun saveNotificationAnnounceExcludeTcp(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATION_ANNOUNCE_EXCLUDE_TCP] = enabled
            }
        }

        /**
         * Read one consistent snapshot for the announce notification decision.
         * Permission remains a separate, fresh runtime check in NotificationHelper.
         */
        suspend fun announcementNotificationPolicy(): AnnouncementNotificationPolicy {
            val preferences = context.dataStore.data.first()
            return AnnouncementNotificationPolicy(
                notificationsEnabled = preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] ?: true,
                heardAnnounceEnabled = preferences[PreferencesKeys.NOTIFICATION_HEARD_ANNOUNCE] ?: false,
                directOnly = preferences[PreferencesKeys.NOTIFICATION_ANNOUNCE_DIRECT_ONLY] ?: true,
                excludeTcp = preferences[PreferencesKeys.NOTIFICATION_ANNOUNCE_EXCLUDE_TCP] ?: true,
            )
        }

        /**
         * Flow of BLE connected notification preference.
         * Defaults to false if not set.
         */
        val notificationBleConnectedFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NOTIFICATION_BLE_CONNECTED] ?: false
                }.distinctUntilChanged()

        /**
         * Save the BLE connected notification preference.
         *
         * @param enabled Whether to show BLE connected notifications
         */
        suspend fun saveNotificationBleConnected(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATION_BLE_CONNECTED] = enabled
            }
        }

        /**
         * Flow of BLE disconnected notification preference.
         * Defaults to false if not set.
         */
        val notificationBleDisconnectedFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NOTIFICATION_BLE_DISCONNECTED] ?: false
                }.distinctUntilChanged()

        /**
         * Save the BLE disconnected notification preference.
         *
         * @param enabled Whether to show BLE disconnected notifications
         */
        suspend fun saveNotificationBleDisconnected(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATION_BLE_DISCONNECTED] = enabled
            }
        }

        // Fresh installs can already have notification permission before the first send.
        // Keep legacy installs' default and always honor explicit and recovered preferences.
        private fun messagePrivacy(prefs: Preferences): NotificationPrivacyLevel {
            val stored = prefs[PreferencesKeys.NOTIFICATION_PRIVACY_LEVEL]
            if (stored == null && prefs[PreferencesKeys.HAS_COMPLETED_ONBOARDING] != true) return NotificationPrivacyLevel.NONE
            return NotificationPrivacyLevel.resolve(stored, prefs[SETTINGS_CORRUPTION_RECOVERED] == true)
        }

        private fun preserveMessagePrivacy(preferences: MutablePreferences) {
            if (preferences[PreferencesKeys.NOTIFICATION_PRIVACY_LEVEL] == null) {
                preferences[PreferencesKeys.NOTIFICATION_PRIVACY_LEVEL] = messagePrivacy(preferences).name
            }
        }

        val notificationPrivacyLevelFlow: Flow<NotificationPrivacyLevel> =
            context.dataStore.data
                .map { preferences ->
                    messagePrivacy(preferences)
                }.distinctUntilChanged()

        /**
         * Save the message privacy level used when building message notifications.
         *
         * @param level How much the notification may reveal
         */
        suspend fun saveNotificationPrivacyLevel(level: NotificationPrivacyLevel) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOTIFICATION_PRIVACY_LEVEL] = level.name
                // An explicit choice supersedes the corruption-recovery fallback.
                preferences.remove(SETTINGS_CORRUPTION_RECOVERED)
            }
            mirrorNotificationSettings()
        }

        /**
         * Mirror the message-notification gates into the SharedPreferences file
         * `:reticulum` reads (see [MessageNotificationBridge]).
         *
         * Must run once at app start, not only on change: the service-side
         * defaults are permissive, so an install whose level was already `NONE`
         * would otherwise leak previews on the lock screen until the user
         * touched the setting again.
         */
        suspend fun syncNotificationMirror() {
            mirrorNotificationSettings()
        }

        /**
         * Write the five mirrored notification keys from one consistent DataStore
         * snapshot, so a mid-write toggle change cannot leave the service reading
         * a mixed old/new set.
         */
        @Suppress("DEPRECATION") // MODE_MULTI_PROCESS: :reticulum reads this file
        private suspend fun mirrorNotificationSettings() {
            val preferences = context.dataStore.data.first()
            val level =
                messagePrivacy(preferences)
            context
                .getSharedPreferences(MessageNotificationBridge.CROSS_PROCESS_PREFS_NAME, Context.MODE_MULTI_PROCESS)
                .edit()
                .putBoolean(
                    MessageNotificationBridge.KEY_NOTIFICATIONS_ENABLED,
                    preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] ?: true,
                ).putBoolean(
                    MessageNotificationBridge.KEY_RECEIVED_MESSAGE,
                    preferences[PreferencesKeys.NOTIFICATION_RECEIVED_MESSAGE] ?: true,
                ).putBoolean(
                    MessageNotificationBridge.KEY_RECEIVED_MESSAGE_FAVORITE,
                    preferences[PreferencesKeys.NOTIFICATION_RECEIVED_MESSAGE_FAVORITE] ?: true,
                ).putBoolean(MessageNotificationBridge.KEY_REVEAL_PREVIEW, level.revealsPreview())
                .putBoolean(MessageNotificationBridge.KEY_REVEAL_SENDER, level.revealsSender())
                // Marks the mirror authoritative; :reticulum refuses to notify without it.
                .putBoolean(MessageNotificationBridge.KEY_MIRROR_WRITTEN, true)
                .apply()
        }

        /**
         * Flow tracking whether we've already requested notification permission.
         * Defaults to false if not set.
         */
        val hasRequestedNotificationPermissionFlow: Flow<Boolean> =
            devicePermissions.data
                .onStart {
                    // Keep a prior denial on upgrade. Copy before removing so interruption is safe.
                    val key = PreferencesKeys.HAS_REQUESTED_NOTIFICATION_PERMISSION
                    if (settingsStore.data.first()[key] == true) {
                        markNotificationPermissionRequested()
                        settingsStore.edit { it.remove(key) }
                    }
                }.map { it[PreferencesKeys.HAS_REQUESTED_NOTIFICATION_PERMISSION] == true }
                .catch { error ->
                    if (error !is java.io.IOException) throw error
                    // Do not re-prompt if history is unavailable. A failed copy leaves the
                    // original key intact so a later collection can retry the migration.
                    Log.w("SettingsRepository", "Unable to load notification permission history", error)
                    emit(true)
                }.distinctUntilChanged()

        suspend fun markNotificationPermissionRequested() {
            devicePermissions.edit { it[PreferencesKeys.HAS_REQUESTED_NOTIFICATION_PERMISSION] = true }
        }

        private fun backupHandledKey(hash: String) = booleanPreferencesKey("identity_backup_handled_$hash")

        internal fun chatPromptPreferences(hash: String): Flow<ChatPromptPreferences> =
            combine(settingsStore.data, hasRequestedNotificationPermissionFlow) { prefs, requested ->
                ChatPromptPreferences(
                    completed = prefs[PreferencesKeys.HAS_COMPLETED_ONBOARDING] == true,
                    privacy = messagePrivacy(prefs),
                    offerReplies =
                        prefs[PreferencesKeys.NOTIFICATIONS_ENABLED] != false &&
                            (prefs[PreferencesKeys.NOTIFICATION_RECEIVED_MESSAGE] != false ||
                                prefs[PreferencesKeys.NOTIFICATION_RECEIVED_MESSAGE_FAVORITE] != false) &&
                            !requested &&
                            prefs[PreferencesKeys.REPLY_OFFER_DISMISSED] != true,
                    offerBattery = prefs[PreferencesKeys.BATTERY_OFFER_DISMISSED] != true,
                    offerBackup = prefs[backupHandledKey(hash)] != true,
                    offerReporting =
                        prefs[PreferencesKeys.HAS_SEEN_CRASH_REPORTING_PROMPT] != true &&
                            prefs[PreferencesKeys.CRASH_REPORTING_CONSENT] == null,
                )
            }.distinctUntilChanged()

        internal suspend fun dismissReplyOffer() {
            settingsStore.edit { it[PreferencesKeys.REPLY_OFFER_DISMISSED] = true }
        }

        internal suspend fun dismissBatteryOffer() {
            settingsStore.edit { it[PreferencesKeys.BATTERY_OFFER_DISMISSED] = true }
        }

        internal suspend fun markBackupHandled(hash: String) {
            settingsStore.edit { it[backupHandledKey(hash)] = true }
        }

        /**
         * Flow tracking whether the user has dismissed the location permission bottom sheet.
         * Defaults to false if not set.
         * Resets on app cold start to show the sheet again in a new session.
         */
        val hasDismissedLocationPermissionSheetFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.HAS_DISMISSED_LOCATION_PERMISSION_SHEET] ?: false
                }.distinctUntilChanged()

        /**
         * Mark that the user has dismissed the location permission bottom sheet.
         * This prevents showing it again during the current app session.
         */
        suspend fun markLocationPermissionSheetDismissed() {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.HAS_DISMISSED_LOCATION_PERMISSION_SHEET] = true
            }
        }

        /**
         * Reset the location permission sheet dismissal state.
         * Called on app cold start to show the sheet again in a new session.
         */
        suspend fun resetLocationPermissionSheetDismissal() {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.HAS_DISMISSED_LOCATION_PERMISSION_SHEET] = false
            }
        }

        // Onboarding preferences

        /**
         * Flow tracking whether the user has completed initial onboarding.
         * Defaults to false for fresh installs.
         */
        val hasCompletedOnboardingFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.HAS_COMPLETED_ONBOARDING] ?: false
                }.distinctUntilChanged()

        /**
         * Flow tracking whether the first-chat guidance panel on Chats has been
         * dismissed for [identityHash]. Each identity has an independent first-use
         * state, keyed by its stable identity hash.
         */
        fun firstChatPanelDismissedFlow(identityHash: String): Flow<Boolean> {
            val dismissedKey = booleanPreferencesKey("first_chat_panel_dismissed_$identityHash")
            return context.dataStore.data
                .map { preferences -> preferences[dismissedKey] ?: false }
                .distinctUntilChanged()
        }

        /**
         * Mark the first-chat panel as used/dismissed for [identityHash]. Called
         * when the user takes any first-chat action or starts a conversation.
         */
        suspend fun markFirstChatPanelDismissed(identityHash: String) {
            val dismissedKey = booleanPreferencesKey("first_chat_panel_dismissed_$identityHash")
            context.dataStore.edit { preferences ->
                preferences[dismissedKey] = true
            }
        }

        /**
         * Mark that the user has completed onboarding.
         * This prevents showing the welcome screen on subsequent launches.
         */
        suspend fun markOnboardingCompleted() {
            context.dataStore.edit { preferences ->
                // Completing or skipping setup must never broaden the effective preview level.
                preserveMessagePrivacy(preferences)
                preferences[PreferencesKeys.HAS_COMPLETED_ONBOARDING] = true
            }
        }

        /**
         * Flow tracking whether the one-time "import your current relay" affordance on the
         * preferred-nodes screen has already been shown. Defaults to false (fresh install),
         * so the import CTA appears exactly once when the list is empty.
         */
        val preferredNodesImportOfferedFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.PREFERRED_NODES_IMPORT_OFFERED] ?: false
                }.distinctUntilChanged()

        /**
         * Mark that the one-time import affordance has been shown, so it never reappears.
         */
        suspend fun markPreferredNodesImportOffered() {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.PREFERRED_NODES_IMPORT_OFFERED] = true
            }
        }

        // Crash reporting (sentry flavor only)

        /**
         * Flow of the opt-in crash reporting consent. Defaults to false.
         * [CrashReportManager.updateCrashReportingConsent] coordinates this preference with
         * durable startup permission and the live reporter.
         */
        val crashReportingConsentFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.CRASH_REPORTING_CONSENT] ?: false
                }.distinctUntilChanged()

        /**
         * Persist the crash reporting preference. User-facing changes must go through
         * [CrashReportManager.updateCrashReportingConsent] to coordinate revocation safely.
         */
        suspend fun setCrashReportingConsent(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.CRASH_REPORTING_CONSENT] = enabled
            }
        }

        /** A failed first opt-in is not a decision to decline future offers. */
        internal suspend fun clearFailedReportingGrant() {
            context.dataStore.edit { it.remove(PreferencesKeys.CRASH_REPORTING_CONSENT) }
        }

        /**
         * Flow tracking whether the one-time crash-reporting opt-in prompt has been shown.
         * Defaults to false.
         */
        val hasSeenCrashReportingPromptFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.HAS_SEEN_CRASH_REPORTING_PROMPT] ?: false
                }.distinctUntilChanged()

        /**
         * Mark the one-time crash-reporting opt-in prompt as seen so it never reappears.
         */
        suspend fun markCrashReportingPromptSeen() {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.HAS_SEEN_CRASH_REPORTING_PROMPT] = true
            }
        }

        /**
         * Reset onboarding completion so the user is routed back to the welcome
         * flow. Called from the identity-unlock "start fresh" path after we've
         * deleted the undecryptable identity row — the user needs to re-create
         * an identity from scratch, which onboarding handles.
         */
        suspend fun clearOnboardingCompleted() {
            context.dataStore.edit { preferences ->
                // Preserve the effective preview choice when a legacy user repeats setup.
                preserveMessagePrivacy(preferences)
                preferences.remove(PreferencesKeys.HAS_COMPLETED_ONBOARDING)
            }
        }

        /**
         * True when the active identity's encrypted key blob couldn't be unwrapped
         * by the device Keystore — typically because the user restored a backup
         * on a new device. The Keystore-wrapped `encryptedKeyData` survived in
         * Room, but the Keystore AES key that produced it did not (Keystore keys
         * are app-UID-bound and don't cross uninstall). UI routes to the
         * identity-unlock screen so the user can re-import their identity file.
         */
        val needsIdentityUnlockFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NEEDS_IDENTITY_UNLOCK] ?: false
                }.distinctUntilChanged()

        suspend fun setNeedsIdentityUnlock(value: Boolean) {
            context.dataStore.edit { preferences ->
                if (value) {
                    preferences[PreferencesKeys.NEEDS_IDENTITY_UNLOCK] = true
                } else {
                    preferences.remove(PreferencesKeys.NEEDS_IDENTITY_UNLOCK)
                }
            }
        }

        // Auto-announce preferences

        /**
         * Flow of the auto-announce enabled state.
         * Defaults to true if not set.
         */
        val autoAnnounceEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTO_ANNOUNCE_ENABLED] ?: true
                }.distinctUntilChanged()

        /**
         * Save the auto-announce enabled state.
         *
         * @param enabled Whether auto-announce is enabled
         */
        suspend fun saveAutoAnnounceEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.AUTO_ANNOUNCE_ENABLED] = enabled
            }
        }

        /**
         * Flow of the auto-announce interval in hours.
         * Defaults to 3 hours if not set.
         */
        val autoAnnounceIntervalHoursFlow: Flow<Int> =
            context.dataStore.data
                .map { preferences -> preferences[PreferencesKeys.AUTO_ANNOUNCE_INTERVAL_HOURS] ?: 3 }
                .distinctUntilChanged()

        /**
         * Save the auto-announce interval in hours.
         *
         * @param hours The interval in hours (1-12)
         */
        suspend fun saveAutoAnnounceIntervalHours(hours: Int) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.AUTO_ANNOUNCE_INTERVAL_HOURS] = hours.coerceIn(1, 12)
            }
        }

        /**
         * Flow of the last auto-announce timestamp (epoch milliseconds).
         * Returns null if no announce has been sent yet.
         *
         * Uses SharedPreferences for cross-process communication since both
         * the service and main app can trigger announces.
         */
        val lastAutoAnnounceTimeFlow: Flow<Long?> =
            crossProcessLongFlow(ServiceSettingsAccessor.KEY_LAST_AUTO_ANNOUNCE_TIME)

        /**
         * Save the last auto-announce timestamp.
         * Writes to SharedPreferences for cross-process visibility.
         *
         * @param timestamp The timestamp in epoch milliseconds
         */
        @Suppress("RedundantSuspendModifier") // Keep suspend for API compatibility
        suspend fun saveLastAutoAnnounceTime(timestamp: Long) {
            getCrossProcessPrefs()
                .edit()
                .putLong(ServiceSettingsAccessor.KEY_LAST_AUTO_ANNOUNCE_TIME, timestamp)
                .apply()
        }

        /**
         * Flow of the next scheduled auto-announce timestamp (epoch milliseconds).
         * Returns null if no announce is scheduled (e.g., auto-announce is disabled).
         */
        val nextAutoAnnounceTimeFlow: Flow<Long?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.NEXT_AUTO_ANNOUNCE_TIME]
                }.distinctUntilChanged()

        /**
         * Save the next scheduled auto-announce timestamp.
         *
         * @param timestamp The timestamp in epoch milliseconds when the next announce is scheduled
         */
        suspend fun saveNextAutoAnnounceTime(timestamp: Long?) {
            context.dataStore.edit { preferences ->
                if (timestamp != null) {
                    preferences[PreferencesKeys.NEXT_AUTO_ANNOUNCE_TIME] = timestamp
                } else {
                    preferences.remove(PreferencesKeys.NEXT_AUTO_ANNOUNCE_TIME)
                }
            }
        }

        /**
         * Flow of the network change announce timestamp (epoch milliseconds).
         * Used for cross-process signaling: when the service triggers an announce
         * due to network topology change, it saves this timestamp, and the main app's
         * AutoAnnounceManager observes this to reset its timer.
         *
         * Uses SharedPreferences for cross-process communication.
         */
        val networkChangeAnnounceTimeFlow: Flow<Long?> =
            crossProcessLongFlow(ServiceSettingsAccessor.KEY_NETWORK_CHANGE_ANNOUNCE_TIME)

        /**
         * Save the network change announce timestamp.
         * Writes to SharedPreferences for cross-process visibility.
         *
         * @param timestamp The timestamp in epoch milliseconds
         */
        @Suppress("RedundantSuspendModifier") // Keep suspend for API compatibility
        suspend fun saveNetworkChangeAnnounceTime(timestamp: Long) {
            getCrossProcessPrefs()
                .edit()
                .putLong(ServiceSettingsAccessor.KEY_NETWORK_CHANGE_ANNOUNCE_TIME, timestamp)
                .apply()
        }

        // Service status persistence

        /**
         * Flow of the last known service status.
         * Returns "UNKNOWN" if no status has been saved yet.
         */
        val lastServiceStatusFlow: Flow<String> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_SERVICE_STATUS] ?: "UNKNOWN"
                }.distinctUntilChanged()

        /**
         * Save the last known service status for persistence across app restarts.
         *
         * @param status The service status string ("READY", "INITIALIZING", "SHUTDOWN", "ERROR:...")
         */
        suspend fun saveServiceStatus(status: String) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.LAST_SERVICE_STATUS] = status
            }
        }

        // Theme preference

        /**
         * Flow of the selected app theme.
         * Defaults to VIBRANT if not set or if the stored value is invalid.
         * Loads custom themes from database when needed.
         */
        val themePreferenceFlow: Flow<AppTheme> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.THEME_PREFERENCE]
                }.flatMapLatest { themeIdentifier ->
                    if (themeIdentifier == null) {
                        flowOf(PresetTheme.VIBRANT)
                    } else {
                        parseThemeIdentifierFlow(themeIdentifier)
                    }
                }

        /**
         * Parse a theme identifier string back to an AppTheme Flow.
         * Format: "preset:VIBRANT" or "custom:123"
         * For custom themes, uses Flow to reactively load from database.
         */
        private fun parseThemeIdentifierFlow(identifier: String): Flow<AppTheme> =
            when {
                identifier.startsWith("preset:") -> {
                    val presetName = identifier.substringAfter("preset:")
                    val theme =
                        try {
                            PresetTheme.valueOf(presetName)
                        } catch (e: IllegalArgumentException) {
                            PresetTheme.VIBRANT
                        }
                    flowOf(theme)
                }
                identifier.startsWith("custom:") -> {
                    // Load custom theme from database reactively
                    val themeId = identifier.substringAfter("custom:").toLongOrNull()
                    if (themeId != null) {
                        // Use Flow instead of suspend function for reactivity
                        customThemeRepository
                            .getThemeByIdFlow(themeId)
                            .map { themeData ->
                                themeData?.let { customThemeDataToAppTheme(it) }
                                    ?: PresetTheme.VIBRANT
                            }
                    } else {
                        flowOf(PresetTheme.VIBRANT)
                    }
                }
                else -> {
                    // Legacy format (just theme name) - try to parse as preset
                    val theme =
                        try {
                            PresetTheme.valueOf(identifier)
                        } catch (e: IllegalArgumentException) {
                            PresetTheme.VIBRANT
                        }
                    flowOf(theme)
                }
            }

        /**
         * Save the selected app theme.
         *
         * @param theme The theme to apply
         */
        suspend fun saveThemePreference(theme: AppTheme) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.THEME_PREFERENCE] = theme.getIdentifier()
            }
        }

        /**
         * Save theme preference by identifier string directly.
         * Used during migration import when the full AppTheme object isn't available.
         *
         * @param identifier The theme identifier (e.g., "preset:VIBRANT" or "custom:123")
         */
        suspend fun saveThemePreferenceByIdentifier(identifier: String) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.THEME_PREFERENCE] = identifier
            }
        }

        // Theme mode preference

        /**
         * Flow of the selected theme mode (System/Light/Dark).
         * Defaults to SYSTEM if not set or if the stored value is invalid,
         * preserving the original system-following behavior.
         */
        val themeModeFlow: Flow<ThemeMode> =
            context.dataStore.data
                .map { preferences ->
                    ThemeMode.fromIdentifier(preferences[PreferencesKeys.THEME_MODE_PREFERENCE])
                }

        /**
         * Save the theme mode.
         *
         * @param mode The theme mode to apply
         */
        suspend fun saveThemeModePreference(mode: ThemeMode) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.THEME_MODE_PREFERENCE] = mode.name
            }
        }

        // Shared instance preference

        /**
         * Flow of the prefer own instance setting.
         * When true, Columba will create its own RNS instance even if a shared one is available.
         * Defaults to false (prefer shared instance if available).
         */
        val preferOwnInstanceFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.PREFER_OWN_INSTANCE] ?: false
                }.distinctUntilChanged()

        /**
         * Save the prefer own instance setting.
         *
         * @param preferOwn Whether to prefer Columba's own instance over a shared one
         */
        suspend fun savePreferOwnInstance(preferOwn: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.PREFER_OWN_INSTANCE] = preferOwn
            }
        }

        /**
         * Flow of whether Columba is currently connected to a shared RNS instance.
         * Set by the service when it initializes/connects.
         * Defaults to false.
         */
        val isSharedInstanceFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.IS_SHARED_INSTANCE] ?: false
                }.distinctUntilChanged()

        /**
         * Save the current shared instance status.
         * Called by the service when the RNS instance type is determined.
         *
         * @param isShared Whether currently connected to a shared instance
         */
        suspend fun saveIsSharedInstance(isShared: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.IS_SHARED_INSTANCE] = isShared
            }
        }

        /**
         * Flow of RPC authentication key for shared instance communication.
         * Required on Android when connecting to another app's shared instance (e.g., Sideband)
         * because apps have separate config directories with different RPC keys.
         * Export from Sideband: Connectivity → Share Instance Access
         */
        val rpcKeyFlow: Flow<String?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.RPC_KEY]
                }.distinctUntilChanged()

        /**
         * Save the RPC key for shared instance authentication.
         *
         * @param rpcKey Hexadecimal RPC key string, or null to clear
         */
        suspend fun saveRpcKey(rpcKey: String?) {
            context.dataStore.edit { preferences ->
                if (rpcKey != null) {
                    preferences[PreferencesKeys.RPC_KEY] = rpcKey
                } else {
                    preferences.remove(PreferencesKeys.RPC_KEY)
                }
            }
        }

        // Message delivery preferences

        /**
         * Flow of the default delivery method.
         * Defaults to "direct" if not set.
         * Values: "direct", "propagated"
         */
        val defaultDeliveryMethodFlow: Flow<String> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.DEFAULT_DELIVERY_METHOD] ?: "direct"
                }.distinctUntilChanged()

        /**
         * Get the default delivery method (non-flow for use in sending).
         */
        suspend fun getDefaultDeliveryMethod(): String =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.DEFAULT_DELIVERY_METHOD] ?: "direct"
                }.first()

        /**
         * Save the default delivery method.
         *
         * @param method "direct" or "propagated"
         */
        suspend fun saveDefaultDeliveryMethod(method: String) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.DEFAULT_DELIVERY_METHOD] = method
            }
        }

        /**
         * Flow of the try propagation on fail setting.
         * Defaults to true if not set.
         */
        val tryPropagationOnFailFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TRY_PROPAGATION_ON_FAIL] ?: true
                }.distinctUntilChanged()

        /**
         * Get try propagation on fail setting (non-flow for use in sending).
         */
        suspend fun getTryPropagationOnFail(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TRY_PROPAGATION_ON_FAIL] ?: true
                }.first()

        /**
         * Save the try propagation on fail setting.
         *
         * @param enabled Whether to retry via propagation when direct delivery fails
         */
        suspend fun saveTryPropagationOnFail(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.TRY_PROPAGATION_ON_FAIL] = enabled
            }
        }

        /**
         * Flow of the manually selected propagation node.
         * Returns hex destination hash string or null if not set.
         */
        val manualPropagationNodeFlow: Flow<String?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MANUAL_PROPAGATION_NODE]
                }.distinctUntilChanged()

        /**
         * Get the manually selected propagation node (non-flow).
         */
        suspend fun getManualPropagationNode(): String? =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MANUAL_PROPAGATION_NODE]
                }.first()

        /**
         * Save the manually selected propagation node.
         *
         * @param nodeHash Hex destination hash of the propagation node, or null to clear
         */
        suspend fun saveManualPropagationNode(nodeHash: String?) {
            context.dataStore.edit { preferences ->
                if (nodeHash != null) {
                    preferences[PreferencesKeys.MANUAL_PROPAGATION_NODE] = nodeHash
                } else {
                    preferences.remove(PreferencesKeys.MANUAL_PROPAGATION_NODE)
                }
            }
        }

        /**
         * Flow of the last used propagation node (fallback for auto-selection).
         * Returns hex destination hash string or null if not set.
         */
        val lastPropagationNodeFlow: Flow<String?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_PROPAGATION_NODE]
                }.distinctUntilChanged()

        /**
         * Get the last used propagation node (non-flow).
         */
        suspend fun getLastPropagationNode(): String? =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_PROPAGATION_NODE]
                }.first()

        /**
         * Save the last used propagation node.
         *
         * @param nodeHash Hex destination hash of the propagation node
         */
        suspend fun saveLastPropagationNode(nodeHash: String) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.LAST_PROPAGATION_NODE] = nodeHash
            }
        }

        /**
         * Flow of the auto-select propagation node setting.
         * Defaults to true if not set.
         */
        val autoSelectPropagationNodeFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTO_SELECT_PROPAGATION_NODE] ?: true
                }.distinctUntilChanged()

        /**
         * Get the auto-select propagation node setting (non-flow).
         */
        suspend fun getAutoSelectPropagationNode(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTO_SELECT_PROPAGATION_NODE] ?: true
                }.first()

        /**
         * Save the auto-select propagation node setting.
         *
         * @param enabled Whether to automatically select the nearest propagation node
         */
        suspend fun saveAutoSelectPropagationNode(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.AUTO_SELECT_PROPAGATION_NODE] = enabled
            }
        }

        // Message retrieval preferences

        /**
         * Flow of the auto-retrieve enabled setting.
         * When enabled, periodically syncs with the propagation node.
         * Defaults to true if not set.
         */
        val autoRetrieveEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTO_RETRIEVE_ENABLED] ?: true
                }.distinctUntilChanged()

        /**
         * Get the auto-retrieve enabled setting (non-flow).
         */
        suspend fun getAutoRetrieveEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTO_RETRIEVE_ENABLED] ?: true
                }.first()

        /**
         * Save the auto-retrieve enabled setting.
         *
         * @param enabled Whether to automatically retrieve messages from the propagation node
         */
        suspend fun saveAutoRetrieveEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.AUTO_RETRIEVE_ENABLED] = enabled
            }
        }

        /**
         * Flow of the retrieval interval in seconds.
         * Defaults to 1 hour (3600 seconds) if not set.
         * Uses distinctUntilChanged to only emit when the interval actually changes,
         * not when other DataStore values change (which would restart sync unnecessarily).
         */
        val retrievalIntervalSecondsFlow: Flow<Int> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.RETRIEVAL_INTERVAL_SECONDS] ?: 3600
                }.distinctUntilChanged()

        /**
         * Get the retrieval interval in seconds (non-flow).
         */
        suspend fun getRetrievalIntervalSeconds(): Int =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.RETRIEVAL_INTERVAL_SECONDS] ?: 3600
                }.first()

        /**
         * Save the retrieval interval in seconds.
         *
         * @param seconds The interval in seconds (300, 600, 1800, or 3600)
         */
        suspend fun saveRetrievalIntervalSeconds(seconds: Int) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.RETRIEVAL_INTERVAL_SECONDS] = seconds
            }
        }

        /**
         * Flow of the last sync timestamp (epoch milliseconds).
         * Returns null if no sync has occurred yet.
         */
        val lastSyncTimestampFlow: Flow<Long?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_SYNC_TIMESTAMP]
                }.distinctUntilChanged()

        /**
         * Get the last sync timestamp (non-flow).
         */
        suspend fun getLastSyncTimestamp(): Long? =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_SYNC_TIMESTAMP]
                }.first()

        /**
         * Save the last sync timestamp.
         *
         * @param timestamp The timestamp in epoch milliseconds
         */
        suspend fun saveLastSyncTimestamp(timestamp: Long) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.LAST_SYNC_TIMESTAMP] = timestamp
            }
        }

        // Transport node preferences

        /**
         * Flow of the transport node enabled setting.
         * When enabled, this device forwards traffic for the mesh network.
         * When disabled (default), only handles its own traffic.
         * Defaults to false if not set.
         */
        val transportNodeEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TRANSPORT_NODE_ENABLED] ?: false
                }.distinctUntilChanged()

        /**
         * Get the transport node enabled setting (non-flow).
         */
        suspend fun getTransportNodeEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TRANSPORT_NODE_ENABLED] ?: false
                }.first()

        /**
         * Save the transport node enabled setting.
         *
         * @param enabled Whether transport node is enabled
         */
        suspend fun saveTransportNodeEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.TRANSPORT_NODE_ENABLED] = enabled
            }
        }

        /**
         * Flow of the RNS shared-instance hosting toggle.
         *
         * When `true`, the Python-backend's config writer emits
         * `share_instance = yes` and `shared_instance_type = tcp` so other
         * RNS apps on the device can RPC through this Reticulum instance.
         * Hidden from the UI on backends where
         * `BackendCapabilities.PerformanceCaps.shareInstanceHosting = false`.
         * Defaults to `false`.
         */
        val shareInstanceHostingEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.SHARE_INSTANCE_HOSTING_ENABLED] ?: false
                }.distinctUntilChanged()

        /** Non-flow read of [shareInstanceHostingEnabledFlow]. */
        suspend fun getShareInstanceHostingEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.SHARE_INSTANCE_HOSTING_ENABLED] ?: false
                }.first()

        /** Save the RNS shared-instance hosting toggle. */
        suspend fun saveShareInstanceHostingEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.SHARE_INSTANCE_HOSTING_ENABLED] = enabled
            }
        }

        // ---- RNS 1.6.0 announce ingress filter ------------------------------
        //
        // All seven values are read at Reticulum() construction (upstream
        // parses [filter] in __apply_config); every setter persists only —
        // the UI drives the restart through the same pending-restart
        // affordance as shareInstanceHosting.

        /** Master `required_only` gate. Defaults ON (drops only traffic the app discards anyway). */
        val announceFilterEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_ENABLED] ?: true
                }.distinctUntilChanged()

        /** Keep filtering while hosting a shared instance. Defaults OFF (joined apps first). */
        val announceFilterWhileHostingFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_WHILE_HOSTING] ?: false
                }.distinctUntilChanged()

        /** Pass `nomadnetwork.node` announces through the filter. Defaults ON. */
        val announceFilterAllowNodesFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_NODES] ?: true
                }.distinctUntilChanged()

        /** Pass `lxst.telephony` announces through the filter. Defaults ON. */
        val announceFilterAllowCallsFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_CALLS] ?: true
                }.distinctUntilChanged()

        /** Pass `rnstransport.discovery.interface` announces through the filter. Defaults ON. */
        val announceFilterAllowDiscoveryFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_DISCOVERY] ?: true
                }.distinctUntilChanged()

        /**
         * User-added aspect strings, emitted into `allowed_types` ONLY while
         * hosting a shared instance (dormant otherwise). Sorted for a stable
         * flow value; validation happens on add and again at config render.
         */
        val announceFilterCustomAspectsFlow: Flow<List<String>> =
            context.dataStore.data
                .map { preferences ->
                    (preferences[PreferencesKeys.ANNOUNCE_FILTER_CUSTOM_ASPECTS] ?: emptySet())
                        .sorted()
                }.distinctUntilChanged()

        /** `hop_limiter`: drop announces beyond N hops. 0 = unlimited (default). */
        val announceFilterMaxHopsFlow: Flow<Int> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_MAX_HOPS] ?: 0
                }.distinctUntilChanged()

        /** Non-flow reads for the config-build paths (cold start + Apply & Restart). */
        suspend fun getAnnounceFilterEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_ENABLED] ?: true
                }.first()

        suspend fun getAnnounceFilterWhileHosting(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_WHILE_HOSTING] ?: false
                }.first()

        suspend fun getAnnounceFilterAllowNodes(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_NODES] ?: true
                }.first()

        suspend fun getAnnounceFilterAllowCalls(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_CALLS] ?: true
                }.first()

        suspend fun getAnnounceFilterAllowDiscovery(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_DISCOVERY] ?: true
                }.first()

        suspend fun getAnnounceFilterCustomAspects(): List<String> =
            context.dataStore.data
                .map { preferences ->
                    (preferences[PreferencesKeys.ANNOUNCE_FILTER_CUSTOM_ASPECTS] ?: emptySet())
                        .sorted()
                }.first()

        suspend fun getAnnounceFilterMaxHops(): Int =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_MAX_HOPS] ?: 0
                }.first()

        suspend fun saveAnnounceFilterEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.ANNOUNCE_FILTER_ENABLED] = enabled
            }
        }

        suspend fun saveAnnounceFilterWhileHosting(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.ANNOUNCE_FILTER_WHILE_HOSTING] = enabled
            }
        }

        suspend fun saveAnnounceFilterAllowNodes(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_NODES] = enabled
            }
        }

        suspend fun saveAnnounceFilterAllowCalls(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_CALLS] = enabled
            }
        }

        suspend fun saveAnnounceFilterAllowDiscovery(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.ANNOUNCE_FILTER_ALLOW_DISCOVERY] = enabled
            }
        }

        suspend fun saveAnnounceFilterMaxHops(hops: Int) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.ANNOUNCE_FILTER_MAX_HOPS] = hops.coerceAtLeast(0)
            }
        }

        /**
         * Add a custom aspect to the hosting-scoped allow list.
         *
         * @return true when stored; false when [aspect] fails the RNS aspect
         *   charset or already exists (the UI surfaces false as a validation
         *   error — a mistyped aspect would silently block that app, so the
         *   add is rejected rather than stored).
         */
        suspend fun addAnnounceFilterCustomAspect(aspect: String): Boolean {
            val normalized = aspect.trim().lowercase(java.util.Locale.ROOT)
            if (!ANNOUNCE_ASPECT_REGEX.matches(normalized)) return false
            var added = false
            context.dataStore.edit { preferences ->
                val current = preferences[PreferencesKeys.ANNOUNCE_FILTER_CUSTOM_ASPECTS] ?: emptySet()
                if (normalized !in current) {
                    preferences[PreferencesKeys.ANNOUNCE_FILTER_CUSTOM_ASPECTS] = current + normalized
                    added = true
                }
            }
            return added
        }

        suspend fun removeAnnounceFilterCustomAspect(aspect: String) {
            context.dataStore.edit { preferences ->
                val current = preferences[PreferencesKeys.ANNOUNCE_FILTER_CUSTOM_ASPECTS] ?: return@edit
                preferences[PreferencesKeys.ANNOUNCE_FILTER_CUSTOM_ASPECTS] = current - aspect
            }
        }

        /**
         * Flow of the user-selected battery/performance profile.
         * Defaults to BALANCED if not set.
         */
        val batteryProfileFlow: Flow<BatteryProfile> =
            context.dataStore.data
                .map { preferences ->
                    BatteryProfile.fromName(preferences[PreferencesKeys.BATTERY_PROFILE])
                }.distinctUntilChanged()

        /**
         * Get the battery/performance profile (non-flow).
         */
        suspend fun getBatteryProfile(): BatteryProfile =
            context.dataStore.data
                .map { preferences ->
                    BatteryProfile.fromName(preferences[PreferencesKeys.BATTERY_PROFILE])
                }.first()

        /**
         * Save the battery/performance profile.
         */
        suspend fun saveBatteryProfile(profile: BatteryProfile) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.BATTERY_PROFILE] = profile.name
            }
        }

        // RNS 1.1.x Interface Discovery preferences

        /**
         * Flow of the interface discovery enabled setting.
         * When enabled, RNS will discover interfaces announced by other nodes.
         * Defaults to false if not set.
         */
        val discoverInterfacesEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.DISCOVER_INTERFACES_ENABLED] ?: false
                }.distinctUntilChanged()

        /**
         * Get the interface discovery enabled setting (non-flow).
         */
        suspend fun getDiscoverInterfacesEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.DISCOVER_INTERFACES_ENABLED] ?: false
                }.first()

        /**
         * Save the interface discovery enabled setting.
         *
         * @param enabled Whether interface discovery is enabled
         */
        suspend fun saveDiscoverInterfacesEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.DISCOVER_INTERFACES_ENABLED] = enabled
            }
        }

        /**
         * Flow of the autoconnect discovered interfaces count.
         * Number of discovered interfaces to auto-connect (0 = disabled).
         * Defaults to -1 if never configured (sentinel value).
         * -1 means "user has never set this, use default when enabling discovery"
         * 0+ means "user explicitly chose this value"
         */
        val autoconnectDiscoveredCountFlow: Flow<Int> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTOCONNECT_DISCOVERED_COUNT] ?: -1
                }.distinctUntilChanged()

        /**
         * Get the autoconnect discovered interfaces count (non-flow).
         * Returns -1 if never configured, 0+ if user has explicitly set a value.
         */
        suspend fun getAutoconnectDiscoveredCount(): Int =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTOCONNECT_DISCOVERED_COUNT] ?: -1
                }.first()

        /**
         * Save the autoconnect discovered interfaces count.
         *
         * @param count Number of discovered interfaces to auto-connect (0 = disabled)
         */
        suspend fun saveAutoconnectDiscoveredCount(count: Int) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.AUTOCONNECT_DISCOVERED_COUNT] = count
            }
        }

        /**
         * Flow of the "auto-connect to IFAC-protected interfaces only" setting.
         * When true, auto-connect skips discovered interfaces that did not
         * publish an IFAC network name. Useful on mixed-trust networks where
         * the user only wants to auto-join known private networks.
         */
        val autoconnectIfacOnlyFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTOCONNECT_IFAC_ONLY] ?: false
                }.distinctUntilChanged()

        suspend fun getAutoconnectIfacOnly(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTOCONNECT_IFAC_ONLY] ?: false
                }.first()

        suspend fun saveAutoconnectIfacOnly(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.AUTOCONNECT_IFAC_ONLY] = enabled
            }
        }

        /**
         * Flow of the auto-connected discovered interface mode.
         * null = never set (use RNS default: MODE_GATEWAY when transport
         * enabled, MODE_FULL otherwise). When set to a known mode string
         * ("full", "gateway", "access_point", "roaming", "boundary",
         * "internal"), it is written as `autoconnect_interface_mode` in the
         * [reticulum] config block and picked up on the next RNS restart.
         */
        val autoconnectInterfaceModeFlow: Flow<String?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTOCONNECT_INTERFACE_MODE]
                }.distinctUntilChanged()

        suspend fun getAutoconnectInterfaceMode(): String? =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTOCONNECT_INTERFACE_MODE]
                }.first()

        /**
         * Save the auto-connected discovered interface mode.
         * Pass null to clear the override and restore the RNS default.
         */
        suspend fun saveAutoconnectInterfaceMode(mode: String?) {
            context.dataStore.edit { preferences ->
                if (mode == null) {
                    preferences.remove(PreferencesKeys.AUTOCONNECT_INTERFACE_MODE)
                } else {
                    preferences[PreferencesKeys.AUTOCONNECT_INTERFACE_MODE] = mode
                }
            }
        }

        /**
         * Save the autoconnect discovered interfaces count and the
         * pending-discovery-restart flag in a SINGLE DataStore edit.
         *
         * The value and the flag must be written atomically: a separate
         * save-then-flag sequence leaves a window where a ViewModel cleared
         * after the value lands but before the flag does would show the saved
         * choice with no Apply action, stranding the change on the restart-only
         * backend.
         *
         * @param pending Set true when a restart is required to apply the value
         *   (restart-only backend), false otherwise (hot-reload applies it live,
         *   so nothing is pending and any stale flag is cleared).
         */
        suspend fun saveAutoconnectDiscoveredCountAndPending(count: Int, pending: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.AUTOCONNECT_DISCOVERED_COUNT] = count
                preferences[PreferencesKeys.PENDING_DISCOVERY_RESTART] = pending
            }
        }

        /**
         * Save the auto-connected interface mode and the pending-discovery-restart
         * flag in a SINGLE DataStore edit (atomicity rationale identical to
         * [saveAutoconnectDiscoveredCountAndPending]).
         *
         * @param pending Set true when a restart is required to apply the mode
         *   (restart-only backend), false otherwise.
         */
        suspend fun saveAutoconnectInterfaceModeAndPending(mode: String?, pending: Boolean) {
            context.dataStore.edit { preferences ->
                if (mode == null) {
                    preferences.remove(PreferencesKeys.AUTOCONNECT_INTERFACE_MODE)
                } else {
                    preferences[PreferencesKeys.AUTOCONNECT_INTERFACE_MODE] = mode
                }
                preferences[PreferencesKeys.PENDING_DISCOVERY_RESTART] = pending
            }
        }

        /**
         * Get whether a discovery setting is pending a Reticulum restart
         * (changed on the restart-only backend but not yet applied).
         */
        suspend fun getPendingDiscoveryRestart(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.PENDING_DISCOVERY_RESTART] ?: false
                }.first()

        /**
         * Clear the pending-discovery-restart flag ONLY if the on-disk autoconnect
         * count and mode still match the given baseline (the values the most recent
         * restart / cold start was built from).
         *
         * The compare and the clear happen inside ONE DataStore `edit` so the
         * operation is atomic: a setter that saves a newer value with
         * `pending=true` in between a separate read and a separate clear write
         * would otherwise be clobbered (Reticulum keeps the older value, and the
         * newer change loses its Apply action).
         *
         * @param countAtStart Baseline autoconnect count the restart/start used.
         * @param modeAtStart Baseline autoconnect mode the restart/start used.
         * @return true if the values were unchanged and the flag was cleared,
         *   false if a newer change was pending and the flag was left in place.
         */
        suspend fun clearPendingDiscoveryRestartIfUnchanged(
            countAtStart: Int,
            modeAtStart: String?,
        ): Boolean {
            var cleared = false
            context.dataStore.edit { preferences ->
                val currentCount =
                    preferences[PreferencesKeys.AUTOCONNECT_DISCOVERED_COUNT] ?: -1
                val currentMode = preferences[PreferencesKeys.AUTOCONNECT_INTERFACE_MODE]
                if (currentCount == countAtStart && currentMode == modeAtStart) {
                    preferences[PreferencesKeys.PENDING_DISCOVERY_RESTART] = false
                    cleared = true
                }
            }
            return cleared
        }

        /**
         * Save the pending-discovery-restart flag. Persisted so the Apply action
         * survives ViewModel recreation; clear it once a restart has applied it.
         */
        suspend fun savePendingDiscoveryRestart(pending: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.PENDING_DISCOVERY_RESTART] = pending
            }
        }

        // Location sharing preferences

        /**
         * Flow of the location sharing enabled setting.
         * When disabled, no location sharing is allowed and all active sessions should be stopped.
         * Defaults to false if not set.
         */
        val locationSharingEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LOCATION_SHARING_ENABLED] ?: false
                }.distinctUntilChanged()

        /**
         * Save the location sharing enabled setting.
         *
         * @param enabled Whether location sharing is enabled
         */
        suspend fun saveLocationSharingEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.LOCATION_SHARING_ENABLED] = enabled
            }
        }

        /**
         * Flow of the default sharing duration.
         * Stores the SharingDuration enum name (e.g., "ONE_HOUR", "FOUR_HOURS").
         * Defaults to "ONE_HOUR" if not set.
         */
        val defaultSharingDurationFlow: Flow<String> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.DEFAULT_SHARING_DURATION] ?: "ONE_HOUR"
                }.distinctUntilChanged()

        /**
         * Save the default sharing duration.
         *
         * @param duration The SharingDuration enum name (e.g., "ONE_HOUR", "FOUR_HOURS")
         */
        suspend fun saveDefaultSharingDuration(duration: String) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.DEFAULT_SHARING_DURATION] = duration
            }
        }

        /**
         * Flow of the location precision radius in meters.
         * 0 = Precise (no coarsening), >0 = coarsening radius in meters.
         * Defaults to 0 (precise) if not set.
         */
        val locationPrecisionRadiusFlow: Flow<Int> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LOCATION_PRECISION_RADIUS] ?: 0
                }.distinctUntilChanged()

        /**
         * Save the location precision radius.
         *
         * @param radiusMeters 0 for precise, or coarsening radius in meters (100, 1000, 10000, etc.)
         */
        suspend fun saveLocationPrecisionRadius(radiusMeters: Int) {
            context.dataStore.edit { preferences ->
                val previousRadius = preferences[PreferencesKeys.LOCATION_PRECISION_RADIUS] ?: 0
                preferences[PreferencesKeys.LOCATION_PRECISION_RADIUS] = radiusMeters
                // Re-arm the precise-location prompt only on a real transition INTO
                // Precise (0) — a fresh "I want precise" intent should re-prompt even
                // after a prior "Not Now". Idempotent re-saves of an already-Precise
                // value (e.g. a settings import/restore that preserves radius 0) must
                // NOT silently undo a prior dismissal (issue #855).
                if (radiusMeters == 0 && previousRadius != 0) {
                    preferences[PreferencesKeys.PRECISE_LOCATION_PROMPT_DISMISSED] = false
                }
            }
        }

        /**
         * Whether the user dismissed the precise-location prompt ("Not Now").
         * Persisted so the prompt doesn't reappear on every cold start; re-armed
         * when Precise is (re)selected (see [saveLocationPrecisionRadius]).
         * Defaults to false (not dismissed).
         */
        val preciseLocationPromptDismissedFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.PRECISE_LOCATION_PROMPT_DISMISSED] ?: false
                }.distinctUntilChanged()

        /** Persist that the user dismissed the precise-location prompt. */
        suspend fun savePreciseLocationPromptDismissed(dismissed: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.PRECISE_LOCATION_PROMPT_DISMISSED] = dismissed
            }
        }

        // Incoming message size limit

        /**
         * Flow of the incoming message size limit in KB.
         * Controls the maximum size of messages that can be received.
         * Defaults to 1024 KB (1MB) if not set.
         */
        val incomingMessageSizeLimitKbFlow: Flow<Int> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.INCOMING_MESSAGE_SIZE_LIMIT_KB] ?: DEFAULT_INCOMING_SIZE_LIMIT_KB
                }.distinctUntilChanged()

        // Image compression preferences

        /**
         * Flow of the image compression preset.
         * Defaults to AUTO if not set.
         */
        val imageCompressionPresetFlow: Flow<ImageCompressionPreset> =
            context.dataStore.data
                .map { preferences ->
                    val presetName = preferences[PreferencesKeys.IMAGE_COMPRESSION_PRESET]
                    if (presetName != null) {
                        ImageCompressionPreset.fromName(presetName)
                    } else {
                        ImageCompressionPreset.DEFAULT
                    }
                }.distinctUntilChanged()

        // Map source preferences

        /**
         * Flow of the HTTP map source enabled setting.
         * When enabled (default), tiles are fetched from OpenFreeMap via HTTP.
         * Defaults to true if not set.
         */
        val mapSourceHttpEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MAP_SOURCE_HTTP_ENABLED] ?: true
                }.distinctUntilChanged()

        /**
         * Flow of the user's map base-style preference (AUTO / LIGHT / DARK).
         * AUTO binds to the system day/night theme at render time.
         */
        val mapStylePreferenceFlow: Flow<MapStylePreference> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MAP_STYLE_PREFERENCE]
                        ?.let { MapStylePreference.fromName(it) }
                        ?: MapStylePreference.DEFAULT
                }.distinctUntilChanged()

        /**
         * Save the map base-style preference.
         */
        suspend fun saveMapStylePreference(preference: MapStylePreference) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.MAP_STYLE_PREFERENCE] = preference.name
            }
        }

        /**
         * Flow of the persisted NomadNet page rendering mode, stored as the enum
         * name (e.g. "PROPORTIONAL_WRAP"). Emits null when the user has never made
         * a selection; the consumer maps the name to its RenderingMode enum and
         * applies its own default. Kept as a raw String here so the repository layer
         * does not depend on the viewmodel layer where RenderingMode is defined.
         */
        val nomadNetRenderingModeFlow: Flow<String?> =
            context.dataStore.data
                .map { preferences -> preferences[PreferencesKeys.NOMADNET_RENDERING_MODE] }
                .distinctUntilChanged()

        /**
         * Save the NomadNet page rendering mode selection (enum name).
         */
        suspend fun saveNomadNetRenderingMode(modeName: String) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOMADNET_RENDERING_MODE] = modeName
            }
        }

        /**
         * Flow of the NomadNet image loading mode ("never" | "manual" |
         * "auto" | "always"; upstream `image_loading` mirror). Null when
         * unset — callers default to auto.
         */
        val nomadNetImageLoadingModeFlow: Flow<String?> =
            context.dataStore.data
                .map { preferences -> preferences[PreferencesKeys.NOMADNET_IMAGE_LOADING_MODE] }
                .distinctUntilChanged()

        /** Persist the NomadNet image loading mode (lowercase name). */
        suspend fun saveNomadNetImageLoadingMode(modeName: String) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.NOMADNET_IMAGE_LOADING_MODE] = modeName.lowercase()
            }
        }

        /**
         * The (node, path) pair of the last NomadNet page the user loaded, read
         * as ONE consistent snapshot, or both null when none. The bottom-nav
         * NomadNet tab navigates here so the tab reopens the exact page the user
         * left on; a fresh install falls back to the caller-provided default
         * entry node.
         *
         * Read from a SINGLE DataStore emission (both keys in one
         * [Map]), not two separate mapped flows: two independent flows can
         * publish the node and path as separate [StateFlow] updates, so a
         * reader (the NomadNet home screen) could observe a new node with a
         * stale or null path and start loading a mismatched pair before the
         * corrected update lands. One combined emission guarantees the pair is
         * always consistent. [distinctUntilChanged] suppresses duplicate
         * emissions so the home screen only reloads when the pair genuinely
         * changes.
         */
        val nomadNetLastPageFlow: Flow<NomadNetLastPage> =
            context.dataStore.data
                .map { preferences ->
                    NomadNetLastPage(
                        nodeHash = preferences[PreferencesKeys.NOMADNET_LAST_NODE],
                        viewPath = preferences[PreferencesKeys.NOMADNET_LAST_PATH],
                    )
                }
                .distinctUntilChanged()

        /**
         * Remember the destination hash and path of the most recently loaded
         * NomadNet page. Both keys are written in a single edit so the (node,
         * path) pair is always consistent. [whileActive] is evaluated inside the
         * DataStore transaction (under the edit mutex), so callers can guard
         * against a concurrent [clearNomadNetLastNodeHash] resurrecting a
         * just-closed site: either the predicate fails and nothing is written,
         * or the write lands before any later clear and is properly erased by it.
         */
        suspend fun saveNomadNetLastNodeHash(
            nodeHash: String,
            viewPath: String = DEFAULT_NOMADNET_PATH,
            whileActive: () -> Boolean = { true },
        ) {
            if (nodeHash.isBlank()) return
            context.dataStore.edit { preferences ->
                if (whileActive()) {
                    preferences[PreferencesKeys.NOMADNET_LAST_NODE] = nodeHash
                    preferences[PreferencesKeys.NOMADNET_LAST_PATH] = viewPath
                }
            }
        }

        /**
         * Forget the last-browsed NomadNet page (Close Site). The NomadNet tab
         * home then offers only its address field and saved sites; the closed
         * site loses its "Continue" row instead of reopening. Both the node and
         * path keys are cleared so a stale deep path can never resurrect the
         * closed site.
         */
        suspend fun clearNomadNetLastNodeHash() {
            context.dataStore.edit { preferences ->
                preferences.remove(PreferencesKeys.NOMADNET_LAST_NODE)
                preferences.remove(PreferencesKeys.NOMADNET_LAST_PATH)
            }
        }

        /**
         * Flow of the user's saved NomadNet pages, most recent first. Emits an
         * empty list for unset or corrupt storage (see
         * [NomadNetSavedSites.decode]) so the tab home always renders.
         */
        val nomadNetSavedSitesFlow: Flow<List<NomadNetSavedSite>> =
            context.dataStore.data
                .map { preferences -> NomadNetSavedSites.decode(preferences[PreferencesKeys.NOMADNET_SAVED_SITES]) }
                .distinctUntilChanged()

        /**
         * Save a page, or refresh its stored label if it is already saved.
         * Read-modify-write inside ONE [edit] transaction so a concurrent
         * save/remove cannot drop an entry. Rejected when the node hash is not
         * a browsable 32-char hex address or the path is blank.
         */
        suspend fun saveNomadNetSavedSite(
            nodeHash: String,
            persistPath: String,
            label: String? = null,
            requestData: String? = null,
        ) {
            val normalizedHash = NomadNetSavedSites.normalizeNodeHash(nodeHash) ?: return
            val path = persistPath.trim()
            if (path.isEmpty()) return
            context.dataStore.edit { preferences ->
                val current = NomadNetSavedSites.decode(preferences[PreferencesKeys.NOMADNET_SAVED_SITES])
                putNomadNetSavedSites(
                    preferences,
                    NomadNetSavedSites.upsert(
                        current,
                        NomadNetSavedSite(normalizedHash, path, label, System.currentTimeMillis(), requestData),
                    ),
                )
            }
        }

        /**
         * Re-inserts an already-normalized [site] with its original
         * [NomadNetSavedSite.savedAt], so the snackbar's Undo puts the page
         * back in the order it was in instead of at the top.
         */
        suspend fun restoreNomadNetSavedSite(site: NomadNetSavedSite) {
            val normalizedHash = NomadNetSavedSites.normalizeNodeHash(site.nodeHash) ?: return
            val path = site.persistPath.trim()
            if (path.isEmpty()) return
            context.dataStore.edit { preferences ->
                val current = NomadNetSavedSites.decode(preferences[PreferencesKeys.NOMADNET_SAVED_SITES])
                putNomadNetSavedSites(
                    preferences,
                    NomadNetSavedSites.upsert(current, site.copy(nodeHash = normalizedHash, persistPath = path)),
                )
            }
        }

        /**
         * Remove a saved page. No-op when it is not saved.
         *
         * [requestData] identifies which save of a form-result path to drop:
         * the path only names the submitted fields, so two searches of one path
         * are two saved pages.
         */
        suspend fun removeNomadNetSavedSite(
            nodeHash: String,
            persistPath: String,
            requestData: String? = null,
        ) {
            val normalizedHash = NomadNetSavedSites.normalizeNodeHash(nodeHash) ?: return
            context.dataStore.edit { preferences ->
                val current = NomadNetSavedSites.decode(preferences[PreferencesKeys.NOMADNET_SAVED_SITES])
                putNomadNetSavedSites(
                    preferences,
                    NomadNetSavedSites.remove(current, normalizedHash, persistPath.trim(), requestData),
                )
            }
        }

        /**
         * Save the page when it is not saved and remove it when it is, in one
         * [edit] transaction so a rapid double tap cannot leave a half-applied
         * state.
         *
         * @return true when the page is saved afterwards.
         */
        suspend fun toggleNomadNetSavedSite(
            nodeHash: String,
            persistPath: String,
            label: String? = null,
            requestData: String? = null,
        ): Boolean {
            val normalizedHash = NomadNetSavedSites.normalizeNodeHash(nodeHash) ?: return false
            val path = persistPath.trim()
            if (path.isEmpty()) return false
            var saved = false
            context.dataStore.edit { preferences ->
                val current = NomadNetSavedSites.decode(preferences[PreferencesKeys.NOMADNET_SAVED_SITES])
                val request = NomadNetSavedSites.normalizeRequestData(requestData)
                saved =
                    if (NomadNetSavedSites.contains(current, normalizedHash, path, request)) {
                        putNomadNetSavedSites(
                            preferences,
                            NomadNetSavedSites.remove(current, normalizedHash, path, request),
                        )
                        false
                    } else {
                        putNomadNetSavedSites(
                            preferences,
                            NomadNetSavedSites.upsert(
                                current,
                                NomadNetSavedSite(normalizedHash, path, label, System.currentTimeMillis(), request),
                            ),
                        )
                        true
                    }
            }
            return saved
        }

        /** Writes the encoded list, dropping the key entirely when it is empty. */
        private fun putNomadNetSavedSites(
            preferences: MutablePreferences,
            sites: List<NomadNetSavedSite>,
        ) {
            if (sites.isEmpty()) {
                preferences.remove(PreferencesKeys.NOMADNET_SAVED_SITES)
            } else {
                preferences[PreferencesKeys.NOMADNET_SAVED_SITES] = NomadNetSavedSites.encode(sites)
            }
        }

        /**
         * Flow of the destination hashes of NomadNet nodes the user opted into
         * auto-identification for ("Always identify to this node"). The browser
         * automatically sends its identify request to these nodes on every page
         * load, so services that require identification keep working without a
         * tap. Only normalized 32-char hex hashes are kept.
         */
        val nomadNetAutoIdentifyNodesFlow: Flow<Set<String>> =
            context.dataStore.data
                .map { preferences ->
                    normalizeNomadNetNodeHashes(preferences[PreferencesKeys.NOMADNET_AUTO_IDENTIFY_NODES] ?: emptySet())
                }.distinctUntilChanged()

        /**
         * Get the auto-identify node set (non-flow).
         */
        suspend fun getNomadNetAutoIdentifyNodes(): Set<String> =
            context.dataStore.data
                .map { preferences ->
                    normalizeNomadNetNodeHashes(preferences[PreferencesKeys.NOMADNET_AUTO_IDENTIFY_NODES] ?: emptySet())
                }.first()

        /**
         * Persist the set of nodes to auto-identify to. Empty set removes the
         * key so an exhausted set does not linger in backups.
         */
        suspend fun saveNomadNetAutoIdentifyNodes(nodeHashes: Set<String>) {
            val normalized = normalizeNomadNetNodeHashes(nodeHashes)
            context.dataStore.edit { preferences ->
                if (normalized.isEmpty()) {
                    preferences.remove(PreferencesKeys.NOMADNET_AUTO_IDENTIFY_NODES)
                } else {
                    preferences[PreferencesKeys.NOMADNET_AUTO_IDENTIFY_NODES] = normalized
                }
            }
        }

        private fun normalizeNomadNetNodeHashes(nodeHashes: Set<String>): Set<String> {
            val hex32 = Regex("^[0-9a-f]{32}$")
            return nodeHashes
                .asSequence()
                .map { it.trim().lowercase() }
                .filter { hex32.matches(it) }
                .toSet()
        }

        /**
         * Atomically add or remove [nodeHash] from the auto-identify set. The
         * read-modify-write happens inside a single DataStore edit, so
         * overlapping toggles from different screens (browser dialog vs the
         * Node Details card) each observe the latest persisted set instead of
         * clobbering each other's writes from a stale local snapshot.
         */
        suspend fun setNomadNetAutoIdentifyNode(nodeHash: String, enabled: Boolean) {
            val normalized = normalizeNomadNetNodeHashes(setOf(nodeHash)).firstOrNull() ?: return
            context.dataStore.edit { preferences ->
                val current =
                    preferences[PreferencesKeys.NOMADNET_AUTO_IDENTIFY_NODES]
                        ?.let { normalizeNomadNetNodeHashes(it) }
                        ?: emptySet()
                val next = if (enabled) current + normalized else current - normalized
                if (next.isEmpty()) {
                    preferences.remove(PreferencesKeys.NOMADNET_AUTO_IDENTIFY_NODES)
                } else {
                    preferences[PreferencesKeys.NOMADNET_AUTO_IDENTIFY_NODES] = next
                }
            }
        }

        /**
         * Flow of the user-configured bottom navigation tabs, stored as a
         * comma-separated list of [network.columba.app.navigation.NavTab] ids.
         * Emits null before first configuration; consumers map through
         * [network.columba.app.navigation.NavTab.sanitize] for a normalized list.
         */
        val bottomNavTabsFlow: Flow<String?> =
            context.dataStore.data
                .map { preferences -> preferences[PreferencesKeys.BOTTOM_NAV_TABS] }
                .distinctUntilChanged()

        /**
         * Persist the bottom navigation tab layout as a comma-separated id list.
         */
        suspend fun saveBottomNavTabs(csv: String) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.BOTTOM_NAV_TABS] = csv
            }
        }

        /**
         * Flow of the map marker declutter enabled setting.
         * When enabled (default), overlapping markers are spread to improve readability.
         */
        val mapMarkerDeclutterEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MAP_MARKER_DECLUTTER_ENABLED] ?: true
                }.distinctUntilChanged()

        /**
         * Get the incoming message size limit in KB (non-flow).
         */
        suspend fun getIncomingMessageSizeLimitKb(): Int =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.INCOMING_MESSAGE_SIZE_LIMIT_KB] ?: DEFAULT_INCOMING_SIZE_LIMIT_KB
                }.first()

        /**
         * Save the incoming message size limit in KB.
         *
         * @param limitKb Size limit in KB (512 to 131072, representing 0.5MB to 128MB)
         */
        suspend fun saveIncomingMessageSizeLimitKb(limitKb: Int) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.INCOMING_MESSAGE_SIZE_LIMIT_KB] =
                    limitKb.coerceIn(MIN_INCOMING_SIZE_LIMIT_KB, MAX_INCOMING_SIZE_LIMIT_KB)
            }
        }

        /**
         * Get the image compression preset (non-flow).
         */
        suspend fun getImageCompressionPreset(): ImageCompressionPreset =
            context.dataStore.data
                .map { preferences ->
                    val presetName = preferences[PreferencesKeys.IMAGE_COMPRESSION_PRESET]
                    if (presetName != null) {
                        ImageCompressionPreset.fromName(presetName)
                    } else {
                        ImageCompressionPreset.DEFAULT
                    }
                }.first()

        /**
         * Save the image compression preset.
         *
         * @param preset The compression preset to save
         */
        suspend fun saveImageCompressionPreset(preset: ImageCompressionPreset) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.IMAGE_COMPRESSION_PRESET] = preset.name
            }
        }

        /**
         * Get the HTTP map source enabled setting (non-flow).
         */
        suspend fun getMapSourceHttpEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MAP_SOURCE_HTTP_ENABLED] ?: true
                }.first()

        // Telemetry collector preferences

        /**
         * Flow of the telemetry collector address (32-char hex destination hash).
         * Returns null if not set.
         */
        val telemetryCollectorAddressFlow: Flow<String?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_COLLECTOR_ADDRESS]
                }.distinctUntilChanged()

        /**
         * Get the telemetry collector address (non-flow).
         */
        suspend fun getTelemetryCollectorAddress(): String? =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_COLLECTOR_ADDRESS]
                }.first()

        /**
         * Save the telemetry collector address.
         *
         * @param address The 32-character hex destination hash, or null to clear
         */
        suspend fun saveTelemetryCollectorAddress(address: String?) {
            context.dataStore.edit { preferences ->
                if (address != null) {
                    preferences[PreferencesKeys.TELEMETRY_COLLECTOR_ADDRESS] = address
                } else {
                    preferences.remove(PreferencesKeys.TELEMETRY_COLLECTOR_ADDRESS)
                }
            }
        }

        /**
         * Flow of the telemetry collector enabled state.
         * Defaults to false if not set.
         */
        val telemetryCollectorEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_COLLECTOR_ENABLED] ?: false
                }.distinctUntilChanged()

        /**
         * Get the telemetry collector enabled state (non-flow).
         */
        suspend fun getTelemetryCollectorEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_COLLECTOR_ENABLED] ?: false
                }.first()

        /**
         * Save the telemetry collector enabled state.
         *
         * @param enabled Whether automatic telemetry sending to collector is enabled
         */
        suspend fun saveTelemetryCollectorEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.TELEMETRY_COLLECTOR_ENABLED] = enabled
            }
        }

        /**
         * Flow of the telemetry send interval in seconds.
         * Defaults to 300 (5 minutes) if not set.
         */
        val telemetrySendIntervalSecondsFlow: Flow<Int> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_SEND_INTERVAL_SECONDS] ?: DEFAULT_TELEMETRY_SEND_INTERVAL_SECONDS
                }.distinctUntilChanged()

        /**
         * Get the telemetry send interval in seconds (non-flow).
         */
        suspend fun getTelemetrySendIntervalSeconds(): Int =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_SEND_INTERVAL_SECONDS] ?: DEFAULT_TELEMETRY_SEND_INTERVAL_SECONDS
                }.first()

        /**
         * Save the telemetry send interval in seconds.
         *
         * @param seconds The interval in seconds (minimum 60, maximum 86400)
         */
        suspend fun saveTelemetrySendIntervalSeconds(seconds: Int) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.TELEMETRY_SEND_INTERVAL_SECONDS] = seconds.coerceIn(60, 86400)
            }
        }

        /**
         * Flow of the telemetry request enabled state.
         * Defaults to false if not set.
         */
        val telemetryRequestEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_REQUEST_ENABLED] ?: false
                }.distinctUntilChanged()

        /**
         * Get the telemetry request enabled state (non-flow).
         */
        suspend fun getTelemetryRequestEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_REQUEST_ENABLED] ?: false
                }.first()

        /**
         * Save the telemetry request enabled state.
         *
         * @param enabled Whether automatic telemetry requesting from collector is enabled
         */
        suspend fun saveTelemetryRequestEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.TELEMETRY_REQUEST_ENABLED] = enabled
            }
        }

        /**
         * Flow of the telemetry request interval in seconds.
         * Defaults to 900 (15 minutes) if not set.
         */
        val telemetryRequestIntervalSecondsFlow: Flow<Int> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_REQUEST_INTERVAL_SECONDS] ?: DEFAULT_TELEMETRY_REQUEST_INTERVAL_SECONDS
                }.distinctUntilChanged()

        /**
         * Get the telemetry request interval in seconds (non-flow).
         */
        suspend fun getTelemetryRequestIntervalSeconds(): Int =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_REQUEST_INTERVAL_SECONDS] ?: DEFAULT_TELEMETRY_REQUEST_INTERVAL_SECONDS
                }.first()

        /**
         * Save the telemetry request interval in seconds.
         *
         * @param seconds The interval in seconds (minimum 60, maximum 86400)
         */
        suspend fun saveTelemetryRequestIntervalSeconds(seconds: Int) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.TELEMETRY_REQUEST_INTERVAL_SECONDS] = seconds.coerceIn(60, 86400)
            }
        }

        /**
         * Flow of the last telemetry send timestamp (epoch milliseconds).
         * Returns null if no telemetry has been sent yet.
         */
        val lastTelemetrySendTimeFlow: Flow<Long?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_TELEMETRY_SEND_TIME]
                }.distinctUntilChanged()

        /**
         * Get the last telemetry send timestamp (non-flow).
         */
        suspend fun getLastTelemetrySendTime(): Long? =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_TELEMETRY_SEND_TIME]
                }.first()

        /**
         * Save the last telemetry send timestamp.
         *
         * @param timestamp The timestamp in epoch milliseconds
         */
        suspend fun saveLastTelemetrySendTime(timestamp: Long) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.LAST_TELEMETRY_SEND_TIME] = timestamp
            }
        }

        /**
         * Flow of the last telemetry request timestamp (epoch milliseconds).
         * Returns null if no request has been made yet.
         */
        val lastTelemetryRequestTimeFlow: Flow<Long?> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_TELEMETRY_REQUEST_TIME]
                }.distinctUntilChanged()

        /**
         * Get the last telemetry request timestamp (non-flow).
         */
        suspend fun getLastTelemetryRequestTime(): Long? =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.LAST_TELEMETRY_REQUEST_TIME]
                }.first()

        /**
         * Save the last telemetry request timestamp.
         *
         * @param timestamp The timestamp in epoch milliseconds
         */
        suspend fun saveLastTelemetryRequestTime(timestamp: Long) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.LAST_TELEMETRY_REQUEST_TIME] = timestamp
            }
        }

        // Telemetry host mode preferences (acting as collector for others)

        /**
         * Flow of the telemetry host mode enabled state.
         * When enabled, this device acts as a telemetry collector for others.
         * Defaults to false if not set.
         */
        val telemetryHostModeEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_HOST_MODE_ENABLED] ?: false
                }.distinctUntilChanged()

        /**
         * Get the telemetry host mode enabled state (non-flow).
         */
        suspend fun getTelemetryHostModeEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.TELEMETRY_HOST_MODE_ENABLED] ?: false
                }.first()

        /**
         * Save the telemetry host mode enabled state.
         *
         * @param enabled Whether telemetry host mode is enabled
         */
        suspend fun saveTelemetryHostModeEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.TELEMETRY_HOST_MODE_ENABLED] = enabled
            }
        }

        // Telemetry allowed requesters (for host mode access control)

        /**
         * Flow of identity hashes that are allowed to request telemetry when in host mode.
         * Only identity hashes in this set can request telemetry.
         * Empty set means all requests are blocked.
         */
        val telemetryAllowedRequestersFlow: Flow<Set<String>> =
            context.dataStore.data
                .map { preferences ->
                    normalizeTelemetryAllowedRequesters(
                        preferences[PreferencesKeys.TELEMETRY_ALLOWED_REQUESTERS] ?: emptySet(),
                    )
                }.distinctUntilChanged()

        /**
         * Get the allowed telemetry requesters (non-flow).
         */
        suspend fun getTelemetryAllowedRequesters(): Set<String> =
            context.dataStore.data
                .map { preferences ->
                    normalizeTelemetryAllowedRequesters(
                        preferences[PreferencesKeys.TELEMETRY_ALLOWED_REQUESTERS] ?: emptySet(),
                    )
                }.first()

        /**
         * Save the allowed telemetry requesters.
         *
         * @param allowedHashes Set of 32-character hex identity hashes. Empty set blocks all requests.
         */
        suspend fun saveTelemetryAllowedRequesters(allowedHashes: Set<String>) {
            val normalized = normalizeTelemetryAllowedRequesters(allowedHashes)
            context.dataStore.edit { preferences ->
                if (normalized.isEmpty()) {
                    preferences.remove(PreferencesKeys.TELEMETRY_ALLOWED_REQUESTERS)
                } else {
                    preferences[PreferencesKeys.TELEMETRY_ALLOWED_REQUESTERS] = normalized
                }
            }
        }

        private fun normalizeTelemetryAllowedRequesters(allowedHashes: Set<String>): Set<String> {
            val hex32 = Regex("^[0-9a-f]{32}$")
            return allowedHashes
                .asSequence()
                .map { it.trim().lowercase() }
                .filter { hex32.matches(it) }
                .toSet()
        }

        companion object {
            /** Default incoming message size limit: 1MB */
            const val DEFAULT_INCOMING_SIZE_LIMIT_KB = 1024

            /** NomadNet entry path - a node's index page. Used when a last-browsed
             *  node has no recorded deep path (e.g. it was first reached via a deep
             *  link or a pre-path-save session). */
            const val DEFAULT_NOMADNET_PATH = "/page/index.mu"

            /** Minimum incoming message size limit: 512KB */
            const val MIN_INCOMING_SIZE_LIMIT_KB = 512

            /** Maximum incoming message size limit: 128MB (effectively unlimited) */
            const val MAX_INCOMING_SIZE_LIMIT_KB = 131072

            // Cross-process SharedPreferences keys (for settings read by the service)
            const val CROSS_PROCESS_PREFS_NAME = "cross_process_settings"
            const val KEY_BLOCK_UNKNOWN_SENDERS = "block_unknown_senders"
            const val KEY_ALLOW_CALLS_FROM_CONTACTS_ONLY = "allow_calls_from_contacts_only"
            const val KEY_ALLOW_VOICE_CALLS = "allow_voice_calls"

            /**
             * Plain SharedPreferences file (not DataStore) shared by `:app` and
             * `:reticulum`. Holds flags that must be readable before DataStore or
             * the Hilt graph is available — notably by `BootAutostartReceiver`,
             * which runs before any UI exists.
             */
            const val PREFS_NAME_LOCAL = "columba_prefs"

            /** Set while the user has shut the service down; boot autostart must respect it. */
            const val KEY_IS_USER_SHUTDOWN = "is_user_shutdown"

            /** Mirrored copy of `PreferencesKeys.AUTO_START_ON_BOOT` for the boot receiver. */
            const val KEY_AUTO_START_ON_BOOT = "auto_start_on_boot"

            /** Default telemetry send interval: 5 minutes */
            const val DEFAULT_TELEMETRY_SEND_INTERVAL_SECONDS = 300

            /** Default telemetry request interval: 15 minutes */
            const val DEFAULT_TELEMETRY_REQUEST_INTERVAL_SECONDS = 900
        }

        // Export/Import methods for migration

        /**
         * Export all preferences from DataStore for backup/migration.
         * Returns a list of preference entries that can be serialized.
         */
        suspend fun exportAllPreferences(): List<network.columba.app.migration.PreferenceEntry> {
            val preferences = context.dataStore.data.first()
            val entries = mutableListOf<network.columba.app.migration.PreferenceEntry>()

            preferences.asMap().forEach { (key, value) ->
                // Runtime permission history belongs to the device, unlike a deliberate dismissal.
                if (key == PreferencesKeys.HAS_REQUESTED_NOTIFICATION_PERMISSION) return@forEach
                val (type, stringValue) =
                    when (value) {
                        is Boolean -> "boolean" to value.toString()
                        is Int -> "int" to value.toString()
                        is Long -> "long" to value.toString()
                        is Float -> "float" to value.toString()
                        is String -> "string" to value
                        is Set<*> -> "string_set" to (value as Set<String>).joinToString("\u001F") // Unit separator
                        else -> return@forEach // Skip unknown types
                    }

                entries.add(
                    network.columba.app.migration.PreferenceEntry(
                        key = key.name,
                        type = type,
                        value = stringValue,
                    ),
                )
            }

            return entries
        }

        /**
         * Import preferences from a list of preference entries.
         * Unknown keys are safely ignored for forward/backward compatibility.
         */
        suspend fun importAllPreferences(entries: List<network.columba.app.migration.PreferenceEntry>) {
            context.dataStore.edit { prefs ->
                // A legacy backup can include setup completion without a privacy choice.
                // Freeze the receiving level before importing that flag. An explicit level still wins.
                preserveMessagePrivacy(prefs)
                entries.forEach { entry ->
                    // Older exports included this key. Preserve the receiving installation’s history.
                    if (entry.key == PreferencesKeys.HAS_REQUESTED_NOTIFICATION_PERMISSION.name) return@forEach
                    try {
                        when (entry.type) {
                            "boolean" -> {
                                val key = booleanPreferencesKey(entry.key)
                                prefs[key] = entry.value.toBoolean()
                            }
                            "int" -> {
                                val key = intPreferencesKey(entry.key)
                                prefs[key] = entry.value.toInt()
                            }
                            "long" -> {
                                val key = longPreferencesKey(entry.key)
                                prefs[key] = entry.value.toLong()
                            }
                            "float" -> {
                                val key = floatPreferencesKey(entry.key)
                                prefs[key] = entry.value.toFloat()
                            }
                            "string" -> {
                                val key = stringPreferencesKey(entry.key)
                                prefs[key] = entry.value
                            }
                            "string_set" -> {
                                val key = stringSetPreferencesKey(entry.key)
                                prefs[key] = entry.value.split("\u001F").toSet()
                            }
                        }
                    } catch (e: Exception) {
                        // Ignore invalid entries - they may be from newer/older app versions
                        Log.w("SettingsRepository", "Skipping invalid preference: ${entry.key}", e)
                    }
                }
            }
            // The import writes DataStore directly, so the service-side mirror would keep
            // the pre-import gates (an imported NONE would still reveal previews).
            mirrorNotificationSettings()
        }

        /**
         * Save the HTTP map source enabled setting.
         *
         * @param enabled Whether HTTP map source is enabled
         */
        suspend fun saveMapSourceHttpEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.MAP_SOURCE_HTTP_ENABLED] = enabled
            }
        }

        /**
         * Flow of the RMSP map source enabled setting.
         * When enabled, tiles can be fetched from RMSP servers over Reticulum mesh.
         * Defaults to false if not set.
         */
        val mapSourceRmspEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MAP_SOURCE_RMSP_ENABLED] ?: false
                }.distinctUntilChanged()

        /**
         * Get the RMSP map source enabled setting (non-flow).
         */
        suspend fun getMapSourceRmspEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MAP_SOURCE_RMSP_ENABLED] ?: false
                }.first()

        /**
         * Save the RMSP map source enabled setting.
         *
         * @param enabled Whether RMSP map source is enabled
         */
        suspend fun saveMapSourceRmspEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.MAP_SOURCE_RMSP_ENABLED] = enabled
            }
        }

        /**
         * Save whether marker decluttering is enabled on the map.
         */
        suspend fun saveMapMarkerDeclutterEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.MAP_MARKER_DECLUTTER_ENABLED] = enabled
            }
        }

        /**
         * Flow indicating if HTTP was enabled specifically for downloading offline maps.
         * Used to auto-disable HTTP after download completes.
         */
        val httpEnabledForDownloadFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.HTTP_ENABLED_FOR_DOWNLOAD] ?: false
                }.distinctUntilChanged()

        /**
         * Set whether HTTP was enabled specifically for downloading offline maps.
         */
        suspend fun setHttpEnabledForDownload(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.HTTP_ENABLED_FOR_DOWNLOAD] = enabled
            }
        }

        // Privacy preferences

        /**
         * Flow of the block unknown senders setting.
         * When enabled, messages from senders not in the contacts list are silently discarded.
         * Defaults to false if not set (allow all messages - preserves existing behavior).
         */
        val blockUnknownSendersFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.BLOCK_UNKNOWN_SENDERS] ?: false
                }.distinctUntilChanged()

        /**
         * Get the block unknown senders setting (non-flow).
         */
        suspend fun getBlockUnknownSenders(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.BLOCK_UNKNOWN_SENDERS] ?: false
                }.first()

        /**
         * Save the block unknown senders setting.
         *
         * Also writes to SharedPreferences with MODE_MULTI_PROCESS so the service process
         * can read it (DataStore doesn't support reliable cross-process reads).
         *
         * @param enabled Whether to block messages from unknown senders
         */
        @Suppress("DEPRECATION") // MODE_MULTI_PROCESS needed for cross-process reads
        suspend fun saveBlockUnknownSenders(enabled: Boolean) {
            // Write to DataStore for local flow/UI
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.BLOCK_UNKNOWN_SENDERS] = enabled
            }
            // Write to SharedPreferences for cross-process access by the service
            context
                .getSharedPreferences(CROSS_PROCESS_PREFS_NAME, Context.MODE_MULTI_PROCESS)
                .edit()
                .putBoolean(KEY_BLOCK_UNKNOWN_SENDERS, enabled)
                .apply()
        }

        // Boot autostart

        /**
         * Flow of the "start the mesh service after a reboot" toggle.
         * Defaults to true if not set: an already-configured install keeps
         * receiving messages without the user re-launching Columba.
         */
        val autoStartOnBootFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.AUTO_START_ON_BOOT] ?: true
                }.distinctUntilChanged()

        /**
         * Save the boot-autostart toggle.
         *
         * Also mirrored into [PREFS_NAME_LOCAL] because `BootAutostartReceiver`
         * runs before DataStore and the Hilt graph are available.
         *
         * @param enabled Whether the Reticulum service should start after a reboot
         */
        @Suppress("DEPRECATION") // MODE_MULTI_PROCESS shared with :reticulum
        suspend fun saveAutoStartOnBoot(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.AUTO_START_ON_BOOT] = enabled
            }
            context
                .getSharedPreferences(PREFS_NAME_LOCAL, Context.MODE_MULTI_PROCESS)
                .edit()
                .putBoolean(KEY_AUTO_START_ON_BOOT, enabled)
                .apply()
        }

        // Threads feature flag
        /**
         * Flow of the `threads_enabled` feature flag. Default false: threads
         * ship behind this flag through one beta cycle (threads-spec
         * rollout). Wire parsing + persistence are flag-independent by design
         * (additive migration lands ahead of the UI); this gates the P2 UI.
         */
        val threadsEnabledFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.THREADS_ENABLED] ?: false
                }.distinctUntilChanged()

        /** Get the `threads_enabled` feature flag (non-flow). */
        suspend fun getThreadsEnabled(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.THREADS_ENABLED] ?: false
                }.first()

        /** Save the `threads_enabled` feature flag. */
        suspend fun saveThreadsEnabled(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.THREADS_ENABLED] = enabled
            }
        }

        // Chat-list expanding cards (threads-spec §6.1)

        /** Peer hashes whose chat card is expanded. Per-card local preference. */
        val expandedChatCardsFlow: Flow<Set<String>> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.EXPANDED_CHAT_CARDS] ?: emptySet()
                }.distinctUntilChanged()

        /** Expand/collapse one chat card (persisted local preference). */
        suspend fun setChatCardExpanded(
            peerHash: String,
            expanded: Boolean,
        ) {
            context.dataStore.edit { preferences ->
                val current = preferences[PreferencesKeys.EXPANDED_CHAT_CARDS] ?: emptySet()
                preferences[PreferencesKeys.EXPANDED_CHAT_CARDS] =
                    if (expanded) current + peerHash else current - peerHash
            }
        }

        /**
         * Flow of the calls-from-contacts-only setting.
         *
         * When enabled, inbound LXST link requests whose source identity is not in the
         * user's contacts list are silently dropped after identification (no STATUS_RINGING
         * to the originator, no UI surface on this device).
         *
         * Defaults to false (allow calls from anyone — preserves existing behaviour).
         */
        val allowCallsFromContactsOnlyFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ALLOW_CALLS_FROM_CONTACTS_ONLY] ?: false
                }.distinctUntilChanged()

        /** Get the calls-from-contacts-only setting (non-flow). */
        suspend fun getAllowCallsFromContactsOnly(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ALLOW_CALLS_FROM_CONTACTS_ONLY] ?: false
                }.first()

        /**
         * Save the calls-from-contacts-only setting.
         *
         * Dual-writes DataStore (UI-side flow) + MODE_MULTI_PROCESS SharedPreferences
         * (service-side reads each inbound link). No runtime signal is needed because the
         * `:reticulum` call manager reads the SharedPreferences value on every
         * `onCallerIdentified` — same pattern as [saveBlockUnknownSenders].
         */
        @Suppress("DEPRECATION") // MODE_MULTI_PROCESS needed for cross-process reads
        suspend fun saveAllowCallsFromContactsOnly(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.ALLOW_CALLS_FROM_CONTACTS_ONLY] = enabled
            }
            context
                .getSharedPreferences(CROSS_PROCESS_PREFS_NAME, Context.MODE_MULTI_PROCESS)
                .edit()
                .putBoolean(KEY_ALLOW_CALLS_FROM_CONTACTS_ONLY, enabled)
                .apply()
        }

        /**
         * Flow of the master "Allow voice calls" setting.
         *
         * When false, the `lxst.telephony` Destination is deregistered from the network
         * (peers cannot reach it; new link requests fail at Transport with no application
         * code running on this side). Outbound calls remain functional regardless — only
         * the inbound destination is affected.
         *
         * Defaults to true (incoming voice calls accepted — preserves existing behaviour).
         */
        val allowVoiceCallsFlow: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ALLOW_VOICE_CALLS] ?: true
                }.distinctUntilChanged()

        /** Get the master allow-voice-calls setting (non-flow). */
        suspend fun getAllowVoiceCalls(): Boolean =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.ALLOW_VOICE_CALLS] ?: true
                }.first()

        /**
         * Save the master allow-voice-calls setting.
         *
         * Dual-writes DataStore + MODE_MULTI_PROCESS SharedPreferences. The
         * SharedPreferences value is what `:reticulum` reads at cold-start (post
         * START_STICKY restart) to apply the persisted state before the first announce.
         * Runtime delivery to the live `:reticulum` process happens via the AIDL
         * `RnsTelephony.setIncomingEnabled(boolean)` call from the ViewModel — not from
         * here — because `SharedPreferences.OnSharedPreferenceChangeListener` does not
         * fire across processes (a v0.10.x port lesson).
         */
        @Suppress("DEPRECATION") // MODE_MULTI_PROCESS needed for cross-process reads
        suspend fun saveAllowVoiceCalls(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.ALLOW_VOICE_CALLS] = enabled
            }
            context
                .getSharedPreferences(CROSS_PROCESS_PREFS_NAME, Context.MODE_MULTI_PROCESS)
                .edit()
                .putBoolean(KEY_ALLOW_VOICE_CALLS, enabled)
                .apply()
        }

        // Custom theme methods (delegated to CustomThemeRepository)

        /**
         * Get all custom themes
         */
        fun getAllCustomThemes() = customThemeRepository.getAllThemes()

        /**
         * Get a custom theme by ID
         */
        suspend fun getCustomThemeById(id: Long) = customThemeRepository.getThemeById(id)

        /**
         * Convert a CustomThemeData to a CustomTheme (for use in UI)
         */
        fun customThemeDataToAppTheme(themeData: network.columba.app.data.repository.CustomThemeData): CustomTheme {
            // Convert ThemeColorSet to ColorScheme
            val lightScheme =
                with(themeData.lightColors) {
                    lightColorScheme(
                        primary = Color(primary),
                        onPrimary = Color(onPrimary),
                        primaryContainer = Color(primaryContainer),
                        onPrimaryContainer = Color(onPrimaryContainer),
                        secondary = Color(secondary),
                        onSecondary = Color(onSecondary),
                        secondaryContainer = Color(secondaryContainer),
                        onSecondaryContainer = Color(onSecondaryContainer),
                        tertiary = Color(tertiary),
                        onTertiary = Color(onTertiary),
                        tertiaryContainer = Color(tertiaryContainer),
                        onTertiaryContainer = Color(onTertiaryContainer),
                        error = Color(error),
                        onError = Color(onError),
                        errorContainer = Color(errorContainer),
                        onErrorContainer = Color(onErrorContainer),
                        background = Color(background),
                        onBackground = Color(onBackground),
                        surface = Color(surface),
                        onSurface = Color(onSurface),
                        surfaceVariant = Color(surfaceVariant),
                        onSurfaceVariant = Color(onSurfaceVariant),
                        outline = Color(outline),
                        outlineVariant = Color(outlineVariant),
                    )
                }

            val darkScheme =
                with(themeData.darkColors) {
                    darkColorScheme(
                        primary = Color(primary),
                        onPrimary = Color(onPrimary),
                        primaryContainer = Color(primaryContainer),
                        onPrimaryContainer = Color(onPrimaryContainer),
                        secondary = Color(secondary),
                        onSecondary = Color(onSecondary),
                        secondaryContainer = Color(secondaryContainer),
                        onSecondaryContainer = Color(onSecondaryContainer),
                        tertiary = Color(tertiary),
                        onTertiary = Color(onTertiary),
                        tertiaryContainer = Color(tertiaryContainer),
                        onTertiaryContainer = Color(onTertiaryContainer),
                        error = Color(error),
                        onError = Color(onError),
                        errorContainer = Color(errorContainer),
                        onErrorContainer = Color(onErrorContainer),
                        background = Color(background),
                        onBackground = Color(onBackground),
                        surface = Color(surface),
                        onSurface = Color(onSurface),
                        surfaceVariant = Color(surfaceVariant),
                        onSurfaceVariant = Color(onSurfaceVariant),
                        outline = Color(outline),
                        outlineVariant = Color(outlineVariant),
                    )
                }

            return CustomTheme(
                id = themeData.id,
                displayName = themeData.name,
                description = themeData.description,
                lightColorScheme = lightScheme,
                darkColorScheme = darkScheme,
                baseTheme = themeData.baseTheme?.let { PresetTheme.valueOf(it) },
            )
        }

        // Message font scale (text size dialog)

        /**
         * Flow of the message font scale factor.
         * Defaults to 1.0f (normal size). Range: 0.7f to 2.0f.
         */
        val messageFontScaleFlow: Flow<Float> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.MESSAGE_FONT_SCALE] ?: 1.0f
                }.distinctUntilChanged()

        /**
         * Save the message font scale factor.
         *
         * @param scale The font scale factor (0.7f to 2.0f)
         */
        suspend fun saveMessageFontScale(scale: Float) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.MESSAGE_FONT_SCALE] = scale.coerceIn(0.7f, 2.0f)
            }
        }

        val includePrereleaseUpdates: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.INCLUDE_PRERELEASE_UPDATES] ?: false
                }.distinctUntilChanged()

        suspend fun setIncludePrereleaseUpdates(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.INCLUDE_PRERELEASE_UPDATES] = enabled
            }
        }

        /**
         * Whether to sort messages by sender's timestamp instead of received time.
         * Default is false (sort by received time, which handles sender clock skew).
         */
        val sortMessagesBySentTime: Flow<Boolean> =
            context.dataStore.data
                .map { preferences ->
                    preferences[PreferencesKeys.SORT_MESSAGES_BY_SENT_TIME] ?: false
                }.distinctUntilChanged()

        suspend fun setSortMessagesBySentTime(enabled: Boolean) {
            context.dataStore.edit { preferences ->
                preferences[PreferencesKeys.SORT_MESSAGES_BY_SENT_TIME] = enabled
            }
        }
    }
