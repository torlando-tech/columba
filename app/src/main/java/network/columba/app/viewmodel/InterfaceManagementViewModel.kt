package network.columba.app.viewmodel

import android.bluetooth.BluetoothAdapter
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import network.columba.app.R
import network.columba.app.data.config.InterfaceConfigCodec
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.data.model.BleConnectionsState
import network.columba.app.data.repository.BleStatusRepository
import network.columba.app.repository.InterfaceRepository
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.NetworkRestriction
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.rns.host.manager.filterByTransport
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.manager.InterfaceTransportObserver
import network.columba.app.util.validation.InputValidator
import network.columba.app.util.validation.messageResource
import network.columba.app.util.validation.ValidationResult
import org.json.JSONObject
import javax.inject.Inject

/**
 * State for the interface management screen.
 */
@androidx.compose.runtime.Immutable
data class InterfaceManagementState(
    val interfaces: List<InterfaceEntity> = emptyList(),
    val enabledCount: Int = 0,
    val totalCount: Int = 0,
    val isLoading: Boolean = true,
    val showAddDialog: Boolean = false,
    val editingInterface: InterfaceEntity? = null,
    val errorMessage: UiMessage? = null,
    val successMessage: UiMessage? = null,
    val hasPendingChanges: Boolean = false,
    val pendingInterfaceIds: Set<Long> = emptySet(),
    val isApplyingChanges: Boolean = false,
    val applyChangesError: UiMessage? = null,
    val showBlePermissionRequest: Boolean = false,
    // Bluetooth state for BLE interface management
    // Assume on initially
    val bluetoothState: Int = BluetoothAdapter.STATE_ON,
    val blePermissionsGranted: Boolean = false,
    // Info message for transient notifications (lighter than error/success)
    val infoMessage: UiMessage? = null,
    // Interface online status from Python/RNS (interface name -> online status)
    val interfaceOnlineStatus: Map<String, Boolean> = emptyMap(),
    // Live RNode battery percent by configured interface name. Entries are present
    // only for online ColumbaRNodeInterface instances with a valid 0x27 KISS reading.
    val rnodeBatteryByInterface: Map<String, Int> = emptyMap(),
    // Transport-reported interfaces (includes spawned sub-interfaces from AutoInterface/BLE)
    val transportInterfaces: List<TransportInterfaceInfo> = emptyList(),
    // RNS 1.1.x Interface Discovery
    val discoveredInterfaceCount: Int = 0,
    val discoveredAvailableCount: Int = 0,
    val discoveredUnknownCount: Int = 0,
    val discoveredStaleCount: Int = 0,
    val isDiscoveryEnabled: Boolean = false,
    // The device's current transport class — drives the "this interface is paused
    // because you're on cellular" indicator on each card. `NONE` means no active
    // default network; `UNKNOWN` means a live default route that Android couldn't
    // classify as Wi-Fi/Ethernet or cellular.
    val currentTransport: CurrentTransport = CurrentTransport.NONE,
)

/**
 * Live interface info from Transport (includes spawned sub-interfaces).
 */
data class TransportInterfaceInfo(
    val name: String,
    val type: String,
    val isOnline: Boolean,
    val canSend: Boolean,
    val parentName: String?,
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
    val statusReason: String? = null,
)

/**
 * State for the interface configuration dialog.
 */
@androidx.compose.runtime.Immutable
data class InterfaceConfigState(
    val name: String = "",
    val type: String = "AutoInterface",
    val enabled: Boolean = true,
    // AutoInterface fields
    val groupId: String = "",
    val discoveryScope: String = "link",
    val discoveryPort: String = "",
    val dataPort: String = "",
    // TCPClient fields
    val targetHost: String = "",
    val targetPort: String = "4242",
    val networkName: String = "",
    val passphrase: String = "",
    val passphraseVisible: Boolean = false,
    // SOCKS5 proxy fields (for Tor/.onion connectivity)
    val socksProxyEnabled: Boolean = false,
    val socksProxyHost: String = "127.0.0.1",
    val socksProxyPort: String = "9050",
    // AndroidBLE fields
    val deviceName: String = "",
    val maxConnections: String = "7",
    val blePowerPreset: String = "balanced",
    val bleDiscoveryIntervalMs: String = "5000",
    val bleDiscoveryIntervalIdleMs: String = "30000",
    val bleScanDurationMs: String = "10000",
    val bleAdvertisingRefreshIntervalMs: String = "60000",
    // TCPServer fields
    val listenIp: String = "0.0.0.0",
    val listenPort: String = "4242",
    // RNode fields
    val targetDeviceName: String = "",
    // "classic" or "ble"
    val connectionMode: String = "classic",
    // Hz
    val frequency: String = "915000000",
    // Hz
    val bandwidth: String = "125000",
    // dBm
    val txPower: String = "7",
    val spreadingFactor: String = "7",
    val codingRate: String = "5",
    // Short-term airtime limit % (optional)
    val stAlock: String = "",
    // Long-term airtime limit % (optional)
    val ltAlock: String = "",
    // Common fields
    val mode: String = "roaming",
    // Network transport restriction: "any", "wifi_only", or "cellular_only".
    // Stored as a string (matching the JSON wire form) so the existing copy()-based
    // dialog plumbing keeps working without an enum import for every screen.
    // Null is the untouched sentinel. Save resolves it to the active type's default,
    // while edit state and explicit selector choices remain non-null.
    val networkRestriction: String? = null,
    // Validation
    val nameError: UiMessage? = null,
    val targetHostError: UiMessage? = null,
    val targetPortError: UiMessage? = null,
    val discoveryPortError: UiMessage? = null,
    val dataPortError: UiMessage? = null,
    val deviceNameError: UiMessage? = null,
    val maxConnectionsError: UiMessage? = null,
    val targetDeviceNameError: String? = null,
    val frequencyError: String? = null,
    val bandwidthError: String? = null,
    val txPowerError: String? = null,
    val spreadingFactorError: String? = null,
    val codingRateError: String? = null,
    val listenIpError: UiMessage? = null,
    val listenPortError: UiMessage? = null,
    val socksProxyHostError: UiMessage? = null,
    val socksProxyPortError: UiMessage? = null,
) {
    /**
     * Whether the network-restriction selector should render for this state's interface
     * type. False for non-IP transports — `AndroidBLE` is always out-of-band, and `RNode`
     * only rides IP when configured for TCP/Wi-Fi.
     */
    val networkRestrictionApplies: Boolean
        get() = when (type) {
            "AndroidBLE" -> false
            "RNode" -> connectionMode == "tcp"
            else -> true
        }

    /** Restriction shown before the user makes an explicit selection. */
    val effectiveNetworkRestriction: String
        get() = networkRestriction ?: defaultNetworkRestriction(type).value
}

private fun defaultNetworkRestriction(type: String): NetworkRestriction =
    if (type == "AutoInterface") NetworkRestriction.WIFI_ONLY else NetworkRestriction.ANY

/**
 * ViewModel for managing Reticulum network interface configurations.
 */
@Suppress("LargeClass")
@HiltViewModel
class InterfaceManagementViewModel
    @Inject
    constructor(
        private val interfaceRepository: InterfaceRepository,
        private val configManager: InterfaceConfigManager,
        private val bleStatusRepository: BleStatusRepository,
        private val transportAdmin: RnsTransportAdmin,
        private val transportObserver: InterfaceTransportObserver,
        private val rnsBackend: RnsBackend,
    ) : ViewModel() {
        companion object {
            private const val TAG = "InterfaceMgmtVM"

            // Made internal var to allow injecting test dispatcher
            internal var ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO

            // Interface online-status poll cadence while this screen is open.
            // The kotlin backend also pushes status via interfaceStatusFlow /
            // debugInfoFlow; the Python backend's RNS has no interface-status
            // event stream, so this poll is its only refresh path.
            private const val INTERFACE_STATUS_POLL_INTERVAL_MS = 5_000L

            /**
             * Controls whether the interface-status poll loop runs. Set to false
             * in unit tests so `advanceUntilIdle()` does not spin forever on the
             * `while (isActive) { … delay … }` loop — same pattern as
             * `SettingsViewModel.enableMonitors`.
             * @suppress VisibleForTesting
             */
            internal var enableStatusPolling = true

        }

        private val _state = MutableStateFlow(InterfaceManagementState())
        val state: StateFlow<InterfaceManagementState> = _state.asStateFlow()
        private val interfaceStatusMutex = Mutex()

        private val _configState = MutableStateFlow(InterfaceConfigState())
        val configState: StateFlow<InterfaceConfigState> = _configState.asStateFlow()

        // Track previous Bluetooth state for transition detection
        private var previousBluetoothState: Int = BluetoothAdapter.STATE_ON

        init {
            Log.d(TAG, "ViewModel initialized")
            loadInterfaces()
            observeBluetoothState()
            observeTransportChanges()
            refreshExternalPendingChanges()
            observeInterfaceStatusChanges()
            loadDiscoveredInterfacesCount()
        }

        /**
         * Seed `currentTransport` synchronously from the observer's snapshot so the chip is
         * correct on the very first composition (no `NONE` frame), then collect the StateFlow
         * for live transitions. The observer seeds its StateFlow from the real transport at
         * construction, so its initial replayed value is never a stale `NONE` — collecting it
         * directly (no `drop`) picks up every change, including any transition that races the
         * initial seed, without a missed-update window.
         */
        private fun observeTransportChanges() {
            _state.update { it.copy(currentTransport = transportObserver.snapshotTransport()) }
            viewModelScope.launch(ioDispatcher) {
                transportObserver.currentTransport.collect { transport ->
                    _state.update { it.copy(currentTransport = transport) }
                }
            }
        }

        /**
         * Check if there are pending changes set by external sources (e.g., RNode wizard).
         */
        fun refreshExternalPendingChanges() {
            val pendingChanges = configManager.consumePendingChanges()
            if (pendingChanges.hasPendingChanges) {
                Log.d(TAG, "Found pending changes from external source — hot-reloading")
                _state.update {
                    it.copy(pendingInterfaceIds = it.pendingInterfaceIds + pendingChanges.interfaceIds)
                }
                syncNativeInterfaces()
            }
        }

        /**
         * Observe interface status change events.
         *
         * - a poll loop calls `fetchInterfaceStatus()` every
         *   [INTERFACE_STATUS_POLL_INTERVAL_MS] while this screen is open
         * - `interfaceStatusFlow` provides lightweight online/offline updates
         * - `debugInfoFlow` provides full transport interface snapshots including spawned peers
         *
         * The Kotlin backend pushes complete status maps through these flows.
         * The Python backend additionally publishes replayable RNode change
         * notifications; those are resolved through getInterfaceStats before
         * applying them so delayed replay cannot overwrite newer backend state.
         * Polling remains a periodic authoritative re-sync for both backends.
         */
        private fun observeInterfaceStatusChanges() {
            viewModelScope.launch(ioDispatcher, start = CoroutineStart.UNDISPATCHED) {
                transportAdmin.interfaceStatusFlow.collect { statusJson ->
                    try {
                        interfaceStatusMutex.withLock {
                            parseAndUpdateInterfaceStatus(statusJson)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error parsing interface status from event", e)
                    }
                }
            }

            viewModelScope.launch(ioDispatcher, start = CoroutineStart.UNDISPATCHED) {
                transportAdmin.debugInfoFlow.collect { debugInfoJson ->
                    try {
                        interfaceStatusMutex.withLock {
                            parseAndUpdateDebugInfo(debugInfoJson)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error parsing debug info event", e)
                    }
                }
            }

            // Subscribe to both replaying event streams before admitting the
            // initial snapshot fetch. A cached event is therefore applied first
            // and the authoritative snapshot wins; a newer event arriving while
            // the fetch is in flight waits on interfaceStatusMutex and wins after
            // the stale fetch completes.
            viewModelScope.launch(ioDispatcher) {
                if (enableStatusPolling) {
                    while (isActive) {
                        fetchInterfaceStatus()
                        kotlinx.coroutines.delay(INTERFACE_STATUS_POLL_INTERVAL_MS)
                    }
                } else {
                    // Unit tests: a single fetch, no infinite poll loop.
                    fetchInterfaceStatus()
                }
            }
        }

        /**
         * Parse interface status JSON and update state.
         */
        private suspend fun parseAndUpdateInterfaceStatus(statusJson: String) {
            try {
                val json = JSONObject(statusJson)
                val updates = json.optJSONObject("updates")
                val statusMap = mutableMapOf<String, Boolean>()
                if (updates != null) {
                    updates.keys().forEach { name ->
                        val online = transportAdmin.getInterfaceStats(name)?.get("online") as? Boolean
                        if (online != null) statusMap[name] = online
                    }
                } else {
                    json.keys().forEach { name ->
                        statusMap[name] = json.optBoolean(name, false)
                    }
                }
                _state.update { state ->
                    state.copy(
                        interfaceOnlineStatus =
                            if (updates != null) {
                                state.interfaceOnlineStatus + statusMap
                            } else {
                                statusMap
                            },
                    )
                }
                Log.d(TAG, "Interface status updated from event: $statusMap")
            } catch (e: Exception) {
                Log.e(TAG, "Error parsing interface status JSON", e)
            }
        }

        private fun parseAndUpdateDebugInfo(debugInfoJson: String) {
            val json = JSONObject(debugInfoJson)
            val interfacesArray = json.optJSONArray("interfaces") ?: return

            val statusMap = mutableMapOf<String, Boolean>()
            val batteryMap = mutableMapOf<String, Int>()
            val transportList = mutableListOf<TransportInterfaceInfo>()
            for (i in 0 until interfacesArray.length()) {
                val iface = interfacesArray.optJSONObject(i)
                val name = iface?.optString("name")?.takeIf { it.isNotBlank() } ?: continue
                val online = iface.optBoolean("online", false)
                statusMap[name] = online
                if (iface.has("battery")) {
                    iface.optInt("battery", -1).takeIf { it in 0..100 }?.let { batteryMap[name] = it }
                }
                transportList.add(
                    TransportInterfaceInfo(
                        name = name,
                        type = iface.optString("type", name),
                        isOnline = online,
                        canSend = iface.optBoolean("can_send", false),
                        parentName = iface.optString("parent_name").takeIf { it.isNotBlank() },
                        rxBytes = iface.optLong("rx_bytes", 0L),
                        txBytes = iface.optLong("tx_bytes", 0L),
                        statusReason = iface.optString("status_reason").takeIf { it.isNotBlank() },
                    ),
                )
            }

            _state.update {
                it.copy(
                    interfaceOnlineStatus = statusMap,
                    rnodeBatteryByInterface = batteryMap,
                    transportInterfaces = transportList,
                )
            }
            Log.d(TAG, "Interface debug info updated from event: interfaces=${transportList.size}")
        }

        /**
         * Load discovered interfaces count from RNS 1.1.x discovery system.
         * Also checks if discovery is enabled.
         */
        private fun loadDiscoveredInterfacesCount() {
            viewModelScope.launch(ioDispatcher) {
                try {
                    val discoveryEnabled = transportAdmin.isDiscoveryEnabled()
                    val discovered = transportAdmin.getDiscoveredInterfaces()
                    val availableCount = discovered.count { it.status == "available" }
                    val unknownCount = discovered.count { it.status == "unknown" }
                    val staleCount = discovered.count { it.status == "stale" }

                    _state.update {
                        it.copy(
                            isDiscoveryEnabled = discoveryEnabled,
                            discoveredInterfaceCount = discovered.size,
                            discoveredAvailableCount = availableCount,
                            discoveredUnknownCount = unknownCount,
                            discoveredStaleCount = staleCount,
                        )
                    }
                    Log.d(
                        TAG,
                        "Discovered interfaces: ${discovered.size} (available=$availableCount, unknown=$unknownCount, stale=$staleCount), discovery enabled=$discoveryEnabled",
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load discovered interfaces count", e)
                }
            }
        }

        /**
         * Refresh discovered interfaces count.
         * Call this to manually refresh the discovery data.
         */
        fun refreshDiscoveredInterfaces() {
            loadDiscoveredInterfacesCount()
        }

        /**
         * Fetch interface online status from Reticulum.
         */
        @Suppress("UNCHECKED_CAST")
        private suspend fun fetchInterfaceStatus() {
            interfaceStatusMutex.withLock {
                try {
                    val debugInfo = transportAdmin.getDebugInfo()
                    val interfacesData = debugInfo["interfaces"] as? List<Map<String, Any>> ?: return@withLock

                    val statusMap = mutableMapOf<String, Boolean>()
                    val batteryMap = mutableMapOf<String, Int>()
                    val transportList = mutableListOf<TransportInterfaceInfo>()
                    for (ifaceMap in interfacesData) {
                        val name = ifaceMap["name"] as? String ?: continue
                        val online = ifaceMap["online"] as? Boolean ?: false
                        statusMap[name] = online
                        (ifaceMap["battery"] as? Number)?.toInt()?.takeIf { it in 0..100 }?.let {
                            batteryMap[name] = it
                        }
                        transportList.add(
                            TransportInterfaceInfo(
                                name = name,
                                type = ifaceMap["type"] as? String ?: name,
                                isOnline = online,
                                canSend = ifaceMap["can_send"] as? Boolean ?: false,
                                parentName = (ifaceMap["parent_name"] as? String)?.takeIf { it.isNotEmpty() },
                                rxBytes = (ifaceMap["rx_bytes"] as? Number)?.toLong() ?: 0L,
                                txBytes = (ifaceMap["tx_bytes"] as? Number)?.toLong() ?: 0L,
                                statusReason = (ifaceMap["status_reason"] as? String)?.takeIf { it.isNotBlank() },
                            ),
                        )
                    }

                    _state.value =
                        _state.value.copy(
                            interfaceOnlineStatus = statusMap,
                            rnodeBatteryByInterface = batteryMap,
                            transportInterfaces = transportList,
                        )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to fetch interface status", e)
                }
            }
        }

        /**
         * Load all interfaces from the database.
         */
        private fun loadInterfaces() {
            viewModelScope.launch {
                combine(
                    interfaceRepository.allInterfaceEntities,
                    interfaceRepository.enabledInterfaceCount,
                    interfaceRepository.totalInterfaceCount,
                ) { interfaces, enabledCount, totalCount ->
                    _state.value.copy(
                        interfaces = interfaces,
                        enabledCount = enabledCount,
                        totalCount = totalCount,
                        isLoading = false,
                    )
                }.collect { newState ->
                    _state.value = newState
                }
            }
        }

        /**
         * Observe Bluetooth adapter state changes to update UI accordingly.
         */
        private fun observeBluetoothState() {
            Log.d(TAG, "Starting Bluetooth state observation")
            viewModelScope.launch {
                bleStatusRepository.getConnectedPeersFlow().collect { bleState ->
                    Log.d(TAG, "BLE state received: $bleState")
                    val adapterState =
                        when (bleState) {
                            is BleConnectionsState.BluetoothDisabled -> {
                                Log.d(TAG, "Bluetooth is DISABLED")
                                BluetoothAdapter.STATE_OFF
                            }
                            is BleConnectionsState.Loading -> {
                                Log.d(TAG, "Bluetooth is TURNING ON")
                                BluetoothAdapter.STATE_TURNING_ON
                            }
                            is BleConnectionsState.Success -> {
                                Log.d(TAG, "Bluetooth is ON")
                                BluetoothAdapter.STATE_ON
                            }
                            is BleConnectionsState.Error -> {
                                Log.d(TAG, "BLE error (assuming BT is ON): ${bleState.message}")
                                BluetoothAdapter.STATE_ON
                            }
                            else -> {
                                Log.d(TAG, "Unknown BLE state (assuming BT is ON)")
                                BluetoothAdapter.STATE_ON
                            }
                        }

                    Log.d(TAG, "Setting adapter state to: $adapterState, permissions: ${_state.value.blePermissionsGranted}")
                    // Update state
                    _state.value = _state.value.copy(bluetoothState = adapterState)

                    // Handle state transitions
                    handleBluetoothStateChange(adapterState)
                }
            }
        }

        /**
         * Handle Bluetooth state changes and show appropriate notifications.
         */
        private fun handleBluetoothStateChange(newState: Int) {
            // Check if we have any enabled BLE interfaces
            val hasEnabledBleInterface =
                _state.value.interfaces.any { iface ->
                    iface.enabled && iface.type == "AndroidBLE"
                }

            // Only show notifications if there are enabled BLE interfaces
            if (!hasEnabledBleInterface) {
                previousBluetoothState = newState
                return
            }

            // Detect transitions
            when {
                // Bluetooth turned off while it was on
                previousBluetoothState == BluetoothAdapter.STATE_ON &&
                    newState == BluetoothAdapter.STATE_OFF -> {
                    showInfo(UiMessage.Text(R.string.iface_ble_paused))
                }

                // Bluetooth turned back on while it was off
                previousBluetoothState == BluetoothAdapter.STATE_OFF &&
                    newState == BluetoothAdapter.STATE_ON -> {
                    showInfo(UiMessage.Text(R.string.iface_ble_resuming))
                }
            }

            previousBluetoothState = newState
        }

        /**
         * Show the add interface dialog.
         */
        fun showAddDialog() {
            _configState.value = InterfaceConfigState() // Reset to defaults
            _state.value =
                _state.value.copy(
                    showAddDialog = true,
                    editingInterface = null,
                )
        }

        /**
         * Show the edit interface dialog.
         */
        fun showEditDialog(interfaceEntity: InterfaceEntity) {
            try {
                _configState.value = entityToConfigState(interfaceEntity)
                _state.value =
                    _state.value.copy(
                        showAddDialog = true,
                        editingInterface = interfaceEntity,
                    )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load interface config for '${interfaceEntity.name}': ${e.message}", e)
                showError(UiMessage.Text(R.string.iface_load_failed, listOf(e.message ?: "null")))
            }
        }

        /**
         * Render an interface as a portable Reticulum config snippet for
         * "copy/share config". Returns null for interfaces that are bound to
         * this device (Bluetooth LE, Bluetooth/USB RNode) and cannot be
         * reproduced elsewhere.
         */
        fun exportConfigText(interfaceEntity: InterfaceEntity): String? =
            try {
                InterfaceConfigCodec.renderSnippet(interfaceRepository.entityToConfig(interfaceEntity))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to render config for '${interfaceEntity.name}': ${e.message}", e)
                null
            }

        /**
         * Hide the add/edit dialog.
         */
        fun hideDialog() {
            _state.value =
                _state.value.copy(
                    showAddDialog = false,
                    editingInterface = null,
                )
            _configState.value = InterfaceConfigState() // Reset
        }

        /**
         * Update the configuration state.
         */
        fun updateConfigState(update: (InterfaceConfigState) -> InterfaceConfigState) {
            _configState.value = update(_configState.value)
        }

        /**
         * Save the current interface configuration.
         */
        fun saveInterface() {
            if (!validateConfig()) {
                return
            }

            viewModelScope.launch {
                try {
                    val config = configStateToInterfaceConfig(_configState.value)
                    val editingId = _state.value.editingInterface?.id

                    if (editingId != null) {
                        // Update existing interface
                        interfaceRepository.updateInterface(editingId, config)
                        showSuccess(UiMessage.Text(R.string.iface_updated))
                    } else {
                        // Insert new interface
                        interfaceRepository.insertInterface(config)
                        showSuccess(UiMessage.Text(R.string.iface_added))
                    }

                    // Hot-reload interfaces on native stack
                    syncNativeInterfaces()

                    hideDialog()
                } catch (e: Exception) {
                    showError(UiMessage.Text(R.string.iface_save_failed, listOf(e.message ?: "null")))
                }
            }
        }

        /**
         * Delete an interface.
         */
        fun deleteInterface(id: Long) {
            viewModelScope.launch {
                try {
                    interfaceRepository.deleteInterface(id)
                    showSuccess(UiMessage.Text(R.string.iface_deleted))

                    // Hot-reload interfaces on native stack
                    syncNativeInterfaces()
                } catch (e: Exception) {
                    showError(UiMessage.Text(R.string.iface_delete_failed, listOf(e.message ?: "null")))
                }
            }
        }

        /**
         * Toggle the enabled state of an interface.
         * For AndroidBLE interfaces, this will trigger a permission check if enabling.
         *
         * @param id Interface ID
         * @param enabled Target enabled state
         * @param hasPermissions Whether BLE permissions are granted (only checked for AndroidBLE)
         */
        fun toggleInterface(
            id: Long,
            enabled: Boolean,
            hasPermissions: Boolean = true,
        ) {
            viewModelScope.launch {
                try {
                    // Check if this is an AndroidBLE interface and we're enabling it
                    if (enabled) {
                        val interfaceEntity = _state.value.interfaces.find { it.id == id }
                        val config = interfaceEntity?.let { interfaceRepository.entityToConfig(it) }

                        if (config is InterfaceConfig.AndroidBLE && !hasPermissions) {
                            // Request permissions from UI
                            _state.value = _state.value.copy(showBlePermissionRequest = true)
                            return@launch
                        }
                    }

                    interfaceRepository.toggleInterfaceEnabled(id, enabled)

                    // Hot-reload interfaces on native stack
                    syncNativeInterfaces()
                } catch (e: Exception) {
                    showError(UiMessage.Text(R.string.iface_toggle_failed, listOf(e.message ?: "null")))
                }
            }
        }

        /**
         * Show the BLE permission disclosure before launching the system request.
         */
        fun requestBlePermission() {
            _state.value = _state.value.copy(showBlePermissionRequest = true)
        }

        /**
         * Dismiss the BLE permission request.
         */
        fun dismissBlePermissionRequest() {
            _state.value = _state.value.copy(showBlePermissionRequest = false)
        }

        /**
         * Update the BLE permissions granted state.
         * Called when permissions are checked or changed.
         */
        fun updateBlePermissions(granted: Boolean) {
            Log.d(TAG, "Updating BLE permissions: granted=$granted")
            _state.value = _state.value.copy(blePermissionsGranted = granted)
            Log.d(TAG, "State updated - BT state: ${_state.value.bluetoothState}, permissions: ${_state.value.blePermissionsGranted}")
        }

        /**
         * Clear error message.
         */
        fun clearError() {
            _state.value = _state.value.copy(errorMessage = null)
        }

        /**
         * Clear success message.
         */
        fun clearSuccess() {
            _state.value = _state.value.copy(successMessage = null)
        }

        /**
         * Clear info message.
         */
        fun clearInfo() {
            _state.value = _state.value.copy(infoMessage = null)
        }

        /**
         * Update network name for TCP interface.
         */
        fun updateNetworkName(value: String) {
            _configState.update { it.copy(networkName = value) }
        }

        /**
         * Update passphrase for TCP interface.
         */
        fun updatePassphrase(value: String) {
            _configState.update { it.copy(passphrase = value) }
        }

        /**
         * Toggle passphrase visibility.
         */
        fun togglePassphraseVisibility() {
            _configState.update { it.copy(passphraseVisible = !it.passphraseVisible) }
        }

        /**
         * Show error message.
         */
        private fun showError(message: UiMessage) {
            _state.value = _state.value.copy(errorMessage = message)
        }

        /**
         * Show success message.
         */
        private fun showSuccess(message: UiMessage) {
            _state.value = _state.value.copy(successMessage = message)
        }

        /**
         * Show info message (for transient notifications like BT state changes).
         */
        private fun showInfo(message: UiMessage) {
            _state.value = _state.value.copy(infoMessage = message)
        }

        /**
         * Validate the current configuration using InputValidator.
         */
        @Suppress("LongMethod", "CyclomaticComplexMethod")
        private fun validateConfig(): Boolean {
            val config = _configState.value
            var isValid = true

            // VALIDATION: Validate interface name with InputValidator
            when (val nameResult = InputValidator.validateInterfaceName(config.name)) {
                is ValidationResult.Error -> {
                    _configState.value = config.copy(nameError = nameResult.toUiMessage())
                    isValid = false
                }
                is ValidationResult.Success -> {
                    _configState.value = config.copy(nameError = null)
                }
            }

            // VALIDATION: Check for duplicate interface names
            // RNS config uses section names like [[Interface Name]], so duplicates cause parsing errors
            if (isValid) { // Only check if name is otherwise valid
                val existingNames = _state.value.interfaces.map { it.name }
                val excludeName = _state.value.editingInterface?.name
                when (
                    val uniqueResult =
                        InputValidator.validateInterfaceNameUniqueness(
                            config.name,
                            existingNames,
                            excludeName,
                        )
                ) {
                    is ValidationResult.Error -> {
                        _configState.value = _configState.value.copy(nameError = uniqueResult.toUiMessage())
                        isValid = false
                    }
                    is ValidationResult.Success -> {
                        // Name is unique, keep any previous success state
                    }
                }
            }

            // Type-specific validation
            when (config.type) {
                "TCPClient" -> {
                    // VALIDATION: Validate target host with proper hostname/IP validation
                    when (val hostResult = InputValidator.validateHostname(config.targetHost)) {
                        is ValidationResult.Error -> {
                            _configState.value = _configState.value.copy(targetHostError = hostResult.toUiMessage())
                            isValid = false
                        }
                        is ValidationResult.Success -> {
                            // Write back the cleaned hostname (strips scheme prefixes like http://)
                            _configState.value =
                                _configState.value.copy(
                                    targetHostError = null,
                                    targetHost = hostResult.value,
                                )
                        }
                    }

                    // VALIDATION: Validate target port with proper range checking
                    when (val portResult = InputValidator.validatePort(config.targetPort)) {
                        is ValidationResult.Error -> {
                            _configState.value = _configState.value.copy(targetPortError = portResult.toUiMessage())
                            isValid = false
                        }
                        is ValidationResult.Success -> {
                            _configState.value = _configState.value.copy(targetPortError = null)
                        }
                    }

                    // VALIDATION: Validate SOCKS proxy fields when enabled
                    if (config.socksProxyEnabled) {
                        when (val proxyHostResult = InputValidator.validateHostname(config.socksProxyHost)) {
                            is ValidationResult.Error -> {
                                _configState.value = _configState.value.copy(socksProxyHostError = proxyHostResult.toUiMessage())
                                isValid = false
                            }
                            is ValidationResult.Success -> {
                                _configState.value = _configState.value.copy(socksProxyHostError = null)
                            }
                        }

                        when (val proxyPortResult = InputValidator.validatePort(config.socksProxyPort)) {
                            is ValidationResult.Error -> {
                                _configState.value = _configState.value.copy(socksProxyPortError = proxyPortResult.toUiMessage())
                                isValid = false
                            }
                            is ValidationResult.Success -> {
                                _configState.value = _configState.value.copy(socksProxyPortError = null)
                            }
                        }
                    } else {
                        _configState.value = _configState.value.copy(socksProxyHostError = null, socksProxyPortError = null)
                    }
                }

                "AutoInterface" -> {
                    // VALIDATION: Validate discovery port (empty = use RNS default)
                    if (config.discoveryPort.isNotBlank()) {
                        when (val portResult = InputValidator.validatePort(config.discoveryPort)) {
                            is ValidationResult.Error -> {
                                _configState.value = _configState.value.copy(discoveryPortError = portResult.toUiMessage())
                                isValid = false
                            }
                            is ValidationResult.Success -> {
                                _configState.value = _configState.value.copy(discoveryPortError = null)
                            }
                        }
                    } else {
                        _configState.value = _configState.value.copy(discoveryPortError = null)
                    }

                    // VALIDATION: Validate data port (empty = use RNS default)
                    if (config.dataPort.isNotBlank()) {
                        when (val portResult = InputValidator.validatePort(config.dataPort)) {
                            is ValidationResult.Error -> {
                                _configState.value = _configState.value.copy(dataPortError = portResult.toUiMessage())
                                isValid = false
                            }
                            is ValidationResult.Success -> {
                                _configState.value = _configState.value.copy(dataPortError = null)
                            }
                        }
                    } else {
                        _configState.value = _configState.value.copy(dataPortError = null)
                    }
                }

                "AndroidBLE" -> {
                    // VALIDATION: Validate device name (optional, but if provided must be valid)
                    if (config.deviceName.isNotBlank()) {
                        when (val deviceNameResult = InputValidator.validateDeviceName(config.deviceName)) {
                            is ValidationResult.Error -> {
                                _configState.value = _configState.value.copy(deviceNameError = deviceNameResult.toUiMessage())
                                isValid = false
                            }
                            is ValidationResult.Success -> {
                                _configState.value = _configState.value.copy(deviceNameError = null)
                            }
                        }
                    } else {
                        _configState.value = _configState.value.copy(deviceNameError = null)
                    }

                    // Validate max connections
                    val maxConn = config.maxConnections.toIntOrNull()
                    if (maxConn == null || maxConn !in 1..7) {
                        _configState.value = _configState.value.copy(maxConnectionsError = UiMessage.Text(R.string.iface_max_connections_range))
                        isValid = false
                    } else {
                        _configState.value = _configState.value.copy(maxConnectionsError = null)
                    }
                }

                "TCPServer" -> {
                    // VALIDATION: Validate listen IP (0.0.0.0 or valid IP/hostname)
                    when (val ipResult = InputValidator.validateHostname(config.listenIp)) {
                        is ValidationResult.Error -> {
                            _configState.value = _configState.value.copy(listenIpError = ipResult.toUiMessage())
                            isValid = false
                        }
                        is ValidationResult.Success -> {
                            _configState.value =
                                _configState.value.copy(
                                    listenIpError = null,
                                    listenIp = ipResult.value,
                                )
                        }
                    }

                    // VALIDATION: Validate listen port
                    when (val portResult = InputValidator.validatePort(config.listenPort)) {
                        is ValidationResult.Error -> {
                            _configState.value = _configState.value.copy(listenPortError = portResult.toUiMessage())
                            isValid = false
                        }
                        is ValidationResult.Success -> {
                            _configState.value = _configState.value.copy(listenPortError = null)
                        }
                    }
                }
            }

            return isValid
        }

        /**
         * Convert InterfaceEntity to InterfaceConfigState for editing.
         */
        private fun entityToConfigState(entity: InterfaceEntity): InterfaceConfigState {
            val config = interfaceRepository.entityToConfig(entity)
            return when (config) {
                is InterfaceConfig.AutoInterface ->
                    InterfaceConfigState(
                        name = config.name,
                        type = "AutoInterface",
                        enabled = config.enabled,
                        groupId = config.groupId,
                        discoveryScope = config.discoveryScope,
                        discoveryPort = config.discoveryPort?.toString().orEmpty(),
                        dataPort = config.dataPort?.toString().orEmpty(),
                        mode = config.mode,
                        networkRestriction = config.networkRestriction.value,
                    )

                is InterfaceConfig.TCPClient ->
                    InterfaceConfigState(
                        name = config.name,
                        type = "TCPClient",
                        enabled = config.enabled,
                        targetHost = config.targetHost,
                        targetPort = config.targetPort.toString(),
                        networkName = config.networkName.orEmpty(),
                        passphrase = config.passphrase.orEmpty(),
                        socksProxyEnabled = config.socksProxyEnabled,
                        socksProxyHost = config.socksProxyHost,
                        socksProxyPort = config.socksProxyPort.toString(),
                        mode = config.mode,
                        networkRestriction = config.networkRestriction.value,
                    )

                is InterfaceConfig.AndroidBLE ->
                    InterfaceConfigState(
                        name = config.name,
                        type = "AndroidBLE",
                        enabled = config.enabled,
                        deviceName = config.deviceName,
                        maxConnections = config.maxConnections.toString(),
                        blePowerPreset = config.blePowerPreset,
                        bleDiscoveryIntervalMs = config.bleDiscoveryIntervalMs.toString(),
                        bleDiscoveryIntervalIdleMs = config.bleDiscoveryIntervalIdleMs.toString(),
                        bleScanDurationMs = config.bleScanDurationMs.toString(),
                        bleAdvertisingRefreshIntervalMs = config.bleAdvertisingRefreshIntervalMs.toString(),
                        mode = config.mode,
                        networkRestriction = config.networkRestriction.value,
                    )

                is InterfaceConfig.RNode ->
                    InterfaceConfigState(
                        name = config.name,
                        type = "RNode",
                        enabled = config.enabled,
                        targetDeviceName = config.targetDeviceName,
                        connectionMode = config.connectionMode,
                        frequency = config.frequency.toString(),
                        bandwidth = config.bandwidth.toString(),
                        txPower = config.txPower.toString(),
                        spreadingFactor = config.spreadingFactor.toString(),
                        codingRate = config.codingRate.toString(),
                        stAlock = config.stAlock?.toString() ?: "",
                        ltAlock = config.ltAlock?.toString() ?: "",
                        mode = config.mode,
                        networkName = config.networkName.orEmpty(),
                        passphrase = config.passphrase.orEmpty(),
                        networkRestriction = config.networkRestriction.value,
                    )

                is InterfaceConfig.TCPServer ->
                    InterfaceConfigState(
                        name = config.name,
                        type = "TCPServer",
                        enabled = config.enabled,
                        listenIp = config.listenIp,
                        listenPort = config.listenPort.toString(),
                        mode = config.mode,
                        networkName = config.networkName.orEmpty(),
                        passphrase = config.passphrase.orEmpty(),
                        networkRestriction = config.networkRestriction.value,
                    )

                else -> InterfaceConfigState() // Default for unsupported types
            }
        }

        /**
         * Convert InterfaceConfigState to InterfaceConfig for saving.
         */
        @Suppress(
            "CyclomaticComplexMethod", // One branch per interface type — inherent complexity
            "LongMethod", // 6 type branches × per-field copying makes this unavoidably long
        )
        private fun configStateToInterfaceConfig(state: InterfaceConfigState): InterfaceConfig {
            // Per-type defaults: AutoInterface defaults to WIFI_ONLY (UDP multicast on
            // cellular is meaningless), all other types default to ANY.
            val defaultRestriction = defaultNetworkRestriction(state.type)
            val restriction =
                state.networkRestriction?.let(NetworkRestriction::fromValue)
                    ?: defaultRestriction
            return when (state.type) {
                "AutoInterface" ->
                    InterfaceConfig.AutoInterface(
                        name = state.name.trim(),
                        enabled = state.enabled,
                        groupId = state.groupId.trim(),
                        discoveryScope = state.discoveryScope,
                        discoveryPort = state.discoveryPort.takeIf { it.isNotBlank() }?.toIntOrNull(),
                        dataPort = state.dataPort.takeIf { it.isNotBlank() }?.toIntOrNull(),
                        mode = state.mode,
                        networkRestriction = restriction,
                    )

                "TCPClient" ->
                    InterfaceConfig.TCPClient(
                        name = state.name.trim(),
                        enabled = state.enabled,
                        targetHost = state.targetHost.trim(),
                        targetPort = state.targetPort.toIntOrNull() ?: 4242,
                        // Always false, removed from UI
                        kissFraming = false,
                        mode = state.mode,
                        networkName = state.networkName.trim().ifEmpty { null },
                        passphrase = state.passphrase.trim().ifEmpty { null },
                        socksProxyEnabled = state.socksProxyEnabled,
                        socksProxyHost = state.socksProxyHost.trim(),
                        socksProxyPort = state.socksProxyPort.toIntOrNull() ?: 9050,
                        networkRestriction = restriction,
                    )

                "AndroidBLE" ->
                    InterfaceConfig.AndroidBLE(
                        name = state.name.trim(),
                        enabled = state.enabled,
                        deviceName = state.deviceName.trim(),
                        maxConnections = state.maxConnections.toIntOrNull() ?: 7,
                        mode = state.mode,
                        blePowerPreset = state.blePowerPreset,
                        bleDiscoveryIntervalMs = state.bleDiscoveryIntervalMs.toLongOrNull() ?: 5000L,
                        bleDiscoveryIntervalIdleMs = state.bleDiscoveryIntervalIdleMs.toLongOrNull() ?: 30000L,
                        bleScanDurationMs = state.bleScanDurationMs.toLongOrNull() ?: 10000L,
                        bleAdvertisingRefreshIntervalMs = state.bleAdvertisingRefreshIntervalMs.toLongOrNull() ?: 60_000L,
                        networkRestriction = restriction,
                    )

                "RNode" ->
                    InterfaceConfig.RNode(
                        name = state.name.trim(),
                        enabled = state.enabled,
                        targetDeviceName = state.targetDeviceName.trim(),
                        connectionMode = state.connectionMode,
                        frequency = state.frequency.toLongOrNull() ?: 915000000,
                        bandwidth = state.bandwidth.toIntOrNull() ?: 125000,
                        txPower = state.txPower.toIntOrNull() ?: 7,
                        spreadingFactor = state.spreadingFactor.toIntOrNull() ?: 7,
                        codingRate = state.codingRate.toIntOrNull() ?: 5,
                        stAlock = state.stAlock.toDoubleOrNull(),
                        ltAlock = state.ltAlock.toDoubleOrNull(),
                        mode = state.mode,
                        networkName = state.networkName.trim().ifEmpty { null },
                        passphrase = state.passphrase.trim().ifEmpty { null },
                        networkRestriction = restriction,
                    )

                "TCPServer" ->
                    InterfaceConfig.TCPServer(
                        name = state.name.trim(),
                        enabled = state.enabled,
                        listenIp = state.listenIp.trim(),
                        listenPort = state.listenPort.toIntOrNull() ?: 4242,
                        // `InterfaceConfigState.mode` defaults to "roaming" (shared
                        // BLE-biased default) while `InterfaceConfig.TCPServer.mode`
                        // defaults to "full". A forwarding server silently
                        // advertising itself as roaming would mis-signal path
                        // reachability to peers, which is the common failure mode
                        // we're guarding against.
                        //
                        // Trade-off: coercing "roaming" → "full" here also
                        // overrides a user who explicitly picks "roaming" in the
                        // current dialog's mode dropdown. That's acceptable for
                        // this PR because (a) TCPServer + roaming is a very
                        // unusual combination — a server by definition has a
                        // stable listen address — and (b) until the unified-ifac-ui
                        // wizard lands, the current dialog surfaces "Roaming" as
                        // the pre-selected default, so every new TCPServer would
                        // otherwise be saved as roaming unless the user actively
                        // opens the picker.
                        //
                        // TODO(unified-ifac-ui): once the wizard initialises
                        // state.mode to "full" on TCPServer type-selection,
                        // remove this coercion so power users can still pick
                        // roaming semantics explicitly if they need them.
                        mode =
                            if (state.mode.isEmpty() || state.mode == "roaming") {
                                "full"
                            } else {
                                state.mode
                            },
                        networkName = state.networkName.trim().ifEmpty { null },
                        passphrase = state.passphrase.trim().ifEmpty { null },
                        networkRestriction = restriction,
                    )

                else -> throw IllegalArgumentException("Unsupported interface type: ${state.type}")
            }
        }

        /**
         * Apply pending interface configuration changes to the running Reticulum instance.
         *
         * This will:
         * 1. Shutdown Reticulum
         * 2. Regenerate config file from database
         * 3. Reinitialize Reticulum with new config
         * 4. Restore peer identities
         * 5. Restart message collector
         *
         * This operation typically takes 3-5 seconds.
         */

        /**
         * Hot-reload interfaces on the native stack without restarting Reticulum.
         * Reads current enabled interfaces from the DB and syncs them to NativeInterfaceFactory.
         */
        private var syncJob: kotlinx.coroutines.Job? = null

        private fun syncNativeInterfaces() {
            // The bound backend seeds BackendCapabilities.UNKNOWN (whose
            // hotReloadInterfaces = false) until the service reports its real
            // capabilities — a window that is open right after every service
            // bind/restart. Deciding from that seed would persist the toggle in
            // the DB, flip the switch in the UI, and never touch the running
            // stack: the interface keeps announcing until some later Apply or
            // restart. Wait for the first reported snapshot instead, then
            // apply (or fall back to the pending Apply & Restart path).
            //
            // On backends that can't hot-reload (capabilities.interfaces.
            // hotReloadInterfaces = false) RnsTransportAdmin.reloadInterfaces()
            // is a documented no-op. Calling it would silently do nothing and
            // leave no Apply button, so mark the change pending instead and let
            // the UI's "Apply & Restart" action drive applyChanges() (config
            // rewrite + shutdown + reinitialise).
            //
            // Reference identity, not equality: UNKNOWN is the single sentinel
            // instance the bound backend seeds its StateFlow with, while every
            // real (IPC-decoded) snapshot is a new object.
            val reported = rnsBackend.capabilities.value
            if (reported !== BackendCapabilities.UNKNOWN && !reported.interfaces.hotReloadInterfaces) {
                _state.update { it.copy(hasPendingChanges = true) }
                return
            }
            syncJob?.cancel()
            syncJob =
                viewModelScope.launch(ioDispatcher) {
                    try {
                        if (rnsBackend.capabilities.value === BackendCapabilities.UNKNOWN) {
                            rnsBackend.capabilities.first { it !== BackendCapabilities.UNKNOWN }
                        }
                        if (!rnsBackend.capabilities.value.interfaces.hotReloadInterfaces) {
                            _state.update { it.copy(hasPendingChanges = true) }
                            return@launch
                        }
                        val configs = interfaceRepository.enabledInterfaces.first()
                        val filtered = filterByTransport(configs, transportObserver.snapshotTransport())
                        transportAdmin.reloadInterfaces(filtered)
                        kotlinx.coroutines.delay(1000)
                        fetchInterfaceStatus()
                        kotlinx.coroutines.delay(4000)
                        fetchInterfaceStatus()
                    } catch (e: CancellationException) {
                        // Quick successive toggles cancel the in-flight sync so the
                        // next one wins. That's by design, not a failure — rethrow
                        // so the coroutine honours cancellation instead of flipping
                        // the "Failed to Apply Changes" banner on.
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to sync native interfaces: ${e.message}", e)
                        // Hot-reload failed and the caller has already shown a success toast for
                        // the DB write — expose the Apply Changes button so the user has a way
                        // to retry without restarting the app.
                        _state.update {
                            it.copy(
                                hasPendingChanges = true,
                                applyChangesError = e.toUiMessage(R.string.iface_apply_stack_failed),
                            )
                        }
                    }
                }
        }

        fun applyChanges() {
            viewModelScope.launch {
                try {
                    _state.value =
                        _state.value.copy(
                            isApplyingChanges = true,
                            applyChangesError = null,
                        )

                    // Run on IO dispatcher to avoid blocking UI with IPC calls.
                    // Dismiss the spinner AND clear the pending-changes flag via
                    // onServiceReady (fires after RNS Step 9 critical-path init)
                    // rather than waiting for the suspend to return.
                    //
                    // On a device with thousands of stored peers, Steps 10-12 (batched
                    // peer/announce identity restore, managers) run for minutes after
                    // RNS is already up and usable — blocking the UI on that bookkeeping
                    // makes the "Apply Changes" modal look hung. Worse: if the
                    // viewModelScope's child supervisor job cancels mid-restore (as
                    // observed on Fold with 1800+ peers — "Job was cancelled" at
                    // batch 5 of restorePeerIdentitiesInBatches), the inner try/catch
                    // in InterfaceConfigManager swallows the cancellation and the
                    // function returns Result.success — but the surrounding
                    // viewModelScope state can leave `.onSuccess`'s synchronous
                    // _state.copy write stale relative to concurrent flow emissions
                    // from the interfaces table. Result: hasPendingChanges briefly
                    // clears then gets re-set by a stale flow emission, and the
                    // Apply button never goes away.
                    //
                    // Clearing hasPendingChanges in onServiceReady means the moment
                    // RNS confirms it's up with the new config, the user's apply
                    // intent is recorded as satisfied. Steps 10-12 are bookkeeping;
                    // they don't invalidate the apply.
                    //
                    // The .onSuccess branch is now defense-in-depth (idempotent
                    // re-clear) + the success toast.
                    withContext(kotlinx.coroutines.Dispatchers.IO) {
                        configManager.applyInterfaceChanges(
                            onServiceReady = {
                                _state.value =
                                    _state.value.copy(
                                        isApplyingChanges = false,
                                        hasPendingChanges = false,
                                        pendingInterfaceIds = emptySet(),
                                        applyChangesError = null,
                                    )
                                // Force-refresh the interface status list shortly
                                // after RNS is ready. The 5s poll loop catches up
                                // eventually, but on the Python backend the push
                                // flows (interfaceStatusFlow / debugInfoFlow) don't
                                // re-subscribe across the :reticulum process kill +
                                // respawn that Apply&Restart does, so without this
                                // the user sees stale offline cards for up to 5s.
                                // Two-shot poll: 500ms catches builtin interfaces
                                // that come up during Reticulum() construction;
                                // 3500ms catches ColumbaRNodeInterface which runs
                                // its start() (BLE connect + radio configure) in
                                // a daemon thread spawned at the end of __init__.
                                viewModelScope.launch(ioDispatcher) {
                                    kotlinx.coroutines.delay(500)
                                    fetchInterfaceStatus()
                                    kotlinx.coroutines.delay(3000)
                                    fetchInterfaceStatus()
                                }
                            },
                        )
                    }.onSuccess {
                        _state.value =
                            _state.value.copy(
                                hasPendingChanges = false,
                                pendingInterfaceIds = emptySet(),
                                isApplyingChanges = false,
                            )
                        showSuccess(UiMessage.Text(R.string.iface_apply_success))
                    }.onFailure { error ->
                        _state.value =
                            _state.value.copy(
                                isApplyingChanges = false,
                                applyChangesError = error.toUiMessage(R.string.iface_apply_failed),
                            )
                    }
                } catch (e: Exception) {
                    // Catch any unexpected exceptions to ensure UI state is reset
                    _state.value =
                        _state.value.copy(
                            isApplyingChanges = false,
                            applyChangesError = e.toUiMessage(R.string.iface_unexpected_error),
                        )
                }
            }
        }

        /**
         * Clear the apply changes error message.
         */
        fun clearApplyError() {
            _state.value = _state.value.copy(applyChangesError = null)
        }

        /**
         * Attempt to reconnect the RNode interface.
         * Use this when automatic reconnection has failed.
         */
        fun reconnectRNodeInterface() {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    Log.i(TAG, "User triggered RNode reconnection")
                    transportAdmin.reconnectRNodeInterface()
                } catch (e: Exception) {
                    Log.e(TAG, "Error reconnecting RNode interface", e)
                }
            }
        }
    }

/** Maps a validation failure to its localized message for UI state. */
private fun ValidationResult.Error.toUiMessage(): UiMessage =
    UiMessage.Text(reason.messageResource(), args)
