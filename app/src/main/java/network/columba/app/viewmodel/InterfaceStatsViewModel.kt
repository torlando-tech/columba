package network.columba.app.viewmodel

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import network.columba.app.R
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.repository.InterfaceRepository
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.util.InterfaceReconnectSignal
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import tech.torlando.rns.stats.data.HistoryBuffer
import tech.torlando.rns.stats.data.InterfaceHistoryPoint
import javax.inject.Inject

// InterfaceStatsState moved to :ui (ui/src/main/java/network/columba/app/viewmodel/
// InterfaceStatsScreenUi.kt); same package, so references here resolve across the
// module boundary. The Room entity itself cannot cross into :ui, so the state
// carries the entity's display fields (interfaceId/interfaceName/interfaceType/
// interfaceEnabled) and the ViewModel keeps the entity in [currentEntity].

/**
 * ViewModel for displaying interface statistics and status.
 */
@HiltViewModel
class InterfaceStatsViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val interfaceRepository: InterfaceRepository,
        private val rnsBackend: RnsBackend,
        private val transportAdmin: RnsTransportAdmin,
        private val configManager: InterfaceConfigManager,
        @ApplicationContext private val context: Context,
    ) : ViewModel() {
        companion object {
            private const val TAG = "InterfaceStatsVM"
            private const val STATS_REFRESH_INTERVAL_MS = 1000L // Poll faster for responsive UI
            private const val CONNECTING_TIMEOUT_MS = 15000L // Stop showing "connecting" after 15s
            private const val ACTION_USB_PERMISSION = "network.columba.app.USB_PERMISSION"

            // Made internal var to allow injecting test dispatcher
            internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

            // Test configuration flags - disable background operations during tests
            internal var enableStatsPolling = true
            internal var enableReconnectSignalObserver = true
        }

        private val usbManager: UsbManager by lazy {
            context.getSystemService(Context.USB_SERVICE) as UsbManager
        }

        // Broadcast receiver for USB permission results
        private val usbPermissionReceiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    ctx: Context,
                    intent: Intent,
                ) {
                    if (intent.action == ACTION_USB_PERMISSION) {
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        Log.d(TAG, "USB permission result received: granted=$granted")
                        if (granted) {
                            // Permission granted - trigger reconnect
                            viewModelScope.launch {
                                Log.d(TAG, "Triggering RNode reconnect after permission granted")
                                signalReconnecting()
                                transportAdmin.reconnectRNodeInterface()
                            }
                        }
                    }
                }
            }

        private var receiverRegistered = false

        private val interfaceId: Long = savedStateHandle["interfaceId"] ?: -1L

        private val _state = MutableStateFlow(InterfaceStatsState())
        val state: StateFlow<InterfaceStatsState> = _state.asStateFlow()
        private val trafficHistory = HistoryBuffer()

        /** The loaded entity, kept :app-side because Room types cannot enter :ui state. */
        private var currentEntity: InterfaceEntity? = null

        // Track when we started showing "connecting" state
        private var connectingStartTime: Long = 0L
        private var hasEverBeenOnline: Boolean = false
        private var lastReconnectSignal: Long = 0L
        private var lastRNodeBatteryGate: Boolean? = null

        internal val presentation = PresentationLifetime()

        init {
            if (interfaceId >= 0) {
                loadInterface()
                if (enableReconnectSignalObserver) {
                    observeReconnectSignal()
                }
            } else {
                _state.update { it.copy(isLoading = false, errorMessage = UiMessage.Text(R.string.iface_stats_invalid_id)) }
            }
        }

        /**
         * Observe the shared reconnect signal to reset connecting state when USB is reattached.
         */
        private fun observeReconnectSignal() {
            viewModelScope.launch {
                InterfaceReconnectSignal.reconnectTimestamp.collect { timestamp ->
                    if (timestamp > lastReconnectSignal && lastReconnectSignal > 0) {
                        // New reconnect signal received - reset connecting state
                        signalReconnecting()
                    }
                    lastReconnectSignal = timestamp
                }
            }
        }

        private fun loadInterface() {
            viewModelScope.launch {
                try {
                    val entity = interfaceRepository.getInterfaceByIdOnce(interfaceId)
                    if (entity != null) {
                        val parsedConfig = parseConfigJson(entity.configJson, entity.type)
                        currentEntity = entity
                        _state.update {
                            it.copy(
                                interfaceId = entity.id,
                                interfaceName = entity.name,
                                interfaceType = entity.type,
                                interfaceEnabled = entity.enabled,
                                isLoading = false,
                                connectionMode = parsedConfig.connectionMode,
                                targetDeviceName = parsedConfig.targetDeviceName,
                                tcpHost = parsedConfig.tcpHost,
                                tcpPort = parsedConfig.tcpPort,
                                usbDeviceId = parsedConfig.usbDeviceId,
                                frequency = parsedConfig.frequency,
                                bandwidth = parsedConfig.bandwidth,
                                spreadingFactor = parsedConfig.spreadingFactor,
                                txPower = parsedConfig.txPower,
                                codingRate = parsedConfig.codingRate,
                                interfaceMode = parsedConfig.interfaceMode,
                            )
                        }
                        if (enableStatsPolling) startStatsPolling()
                        Log.d(TAG, "Loaded interface: ${entity.name}")
                    } else {
                        _state.update {
                            it.copy(isLoading = false, errorMessage = UiMessage.Text(R.string.iface_stats_not_found))
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error loading interface", e)
                    _state.update {
                        it.copy(isLoading = false, errorMessage = UiMessage.Text(R.string.iface_stats_load_failed, listOf(e.message ?: "null")))
                    }
                }
            }
        }

        private fun startStatsPolling() {
            viewModelScope.launch {
                presentation.repeatWhileVisible {
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        rnodeBatteryGateFlow().collect { canRead ->
                            val previous = lastRNodeBatteryGate
                            lastRNodeBatteryGate = canRead
                            if (!canRead && previous == true) {
                                _state.update { it.copy(rnodeBattery = null) }
                            }
                        }
                    }
                    while (isActive) {
                        refreshStats()
                        delay(STATS_REFRESH_INTERVAL_MS)
                    }
                }
            }
        }

        private fun rnodeBatteryGateFlow() =
            combine(
                rnsBackend.capabilities,
                transportAdmin.rnodeAvailableFlow,
            ) { capabilities, available ->
                capabilities.interfaces.rnodeBatteryReporting != BackendCapabilities.Support.UNSUPPORTED && available
            }.distinctUntilChanged()

        internal suspend fun refreshStats() {
            val entity = currentEntity ?: return

            try {
                // Get interface online status from the protocol
                val interfaceStats = transportAdmin.getInterfaceStats(entity.name)
                val isOnline = interfaceStats?.get("online") as? Boolean ?: false
                val rxBytes = (interfaceStats?.get("rxb") as? Number)?.toLong() ?: 0L
                val txBytes = (interfaceStats?.get("txb") as? Number)?.toLong() ?: 0L

                // Track if interface has ever been online during this session
                if (isOnline) {
                    hasEverBeenOnline = true
                }

                // Determine connecting state:
                // Show "connecting" only when:
                // 1. Interface is enabled and offline
                // 2. Interface hasn't been online yet during this session (so we're waiting for initial connection)
                // 3. We haven't exceeded the timeout (avoid showing spinner forever)
                val isConnecting =
                    if (entity.enabled && !isOnline && !hasEverBeenOnline) {
                        val now = System.currentTimeMillis()
                        if (connectingStartTime == 0L) {
                            connectingStartTime = now
                        }
                        (now - connectingStartTime) < CONNECTING_TIMEOUT_MS
                    } else {
                        false
                    }

                // For RNode interfaces, also get RSSI if available
                var rssi: Int? = null
                if (entity.type == "RNode" && isOnline) {
                    val rnodeRssi =
                        withContext(ioDispatcher) {
                            configManager.getRNodeRssi()
                        }
                    if (rnodeRssi > -100) {
                        rssi = rnodeRssi
                    }
                }

                // For RNode interfaces, also fetch the live battery (0-100, -1 absent).
                // Live fetch per poll (not a cached value); binder call off Main.
                val rnodeBattery = readRNodeBattery(entity.type)

                currentCoroutineContext().ensureActive()
                val history = recordTrafficSample(interfaceStats, rxBytes, txBytes)
                val needsUsbPermission = needsUsbPermission(isOnline)

                _state.update {
                    it.copy(
                        isOnline = isOnline,
                        isConnecting = isConnecting,
                        rxBytes = rxBytes,
                        txBytes = txBytes,
                        trafficHistory = history,
                        rssi = rssi,
                        rnodeBattery = rnodeBattery,
                        needsUsbPermission = needsUsbPermission,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error refreshing stats", e)
            }
        }

        private fun needsUsbPermission(isOnline: Boolean): Boolean {
            val state = _state.value
            if (isOnline || state.connectionMode != "usb") return false
            return state.usbDeviceId?.let(::checkNeedsUsbPermission) ?: false
        }

        private suspend fun readRNodeBattery(interfaceType: String): Int? {
            if (interfaceType != "RNode" || !rnodeBatteryGateOpen()) return null
            val battery =
                withContext(ioDispatcher) {
                    transportAdmin.getRNodeBattery()
                }
            if (!rnodeBatteryGateOpen()) return null
            return battery.takeIf { it > -1 }
        }

        private fun rnodeBatteryGateOpen(): Boolean =
            rnsBackend.capabilities.value.interfaces.rnodeBatteryReporting !=
                BackendCapabilities.Support.UNSUPPORTED &&
                transportAdmin.rnodeAvailableFlow.value

        private fun recordTrafficSample(
            interfaceStats: Map<String, Any>?,
            rxBytes: Long,
            txBytes: Long,
        ): List<InterfaceHistoryPoint> {
            if (interfaceStats == null) return trafficHistory.toList()
            trafficHistory.add(
                InterfaceHistoryPoint(
                    timestamp =
                        (interfaceStats["observed_at_ms"] as? Number)?.toLong()
                            ?: System.currentTimeMillis(),
                    rxBytes = rxBytes,
                    txBytes = txBytes,
                    rxBytesPerSec = directRateBytesPerSecond(interfaceStats, "rxs", "rx_rate_available"),
                    txBytesPerSec = directRateBytesPerSecond(interfaceStats, "txs", "tx_rate_available"),
                ),
            )
            return trafficHistory.toList()
        }

        /** Convert an RNS bit/s measurement once, at the view-model boundary. */
        private fun directRateBytesPerSecond(
            interfaceStats: Map<String, Any>,
            valueKey: String,
            availableKey: String,
        ): Float? {
            if (interfaceStats[availableKey] as? Boolean != true) return null
            val bitsPerSecond = interfaceStats[valueKey] as? Number ?: return null
            return bitsPerSecond.toDouble().div(8.0).toFloat()
        }

        /**
         * Signal that a reconnection attempt is starting.
         * This resets the connecting state so the UI shows the spinner.
         */
        fun signalReconnecting() {
            hasEverBeenOnline = false
            connectingStartTime = 0L
            _state.update { it.copy(isConnecting = true) }
            Log.d(TAG, "Reconnection signaled - showing connecting spinner")
        }

        /**
         * Check if a USB device exists but lacks permission.
         * Returns true if the device is found but we don't have permission.
         */
        private fun checkNeedsUsbPermission(usbDeviceId: Int): Boolean {
            val device = usbManager.deviceList.values.find { it.deviceId == usbDeviceId }
            return if (device != null) {
                val hasPermission = usbManager.hasPermission(device)
                Log.d(TAG, "USB device $usbDeviceId found, hasPermission=$hasPermission")
                !hasPermission
            } else {
                Log.d(TAG, "USB device $usbDeviceId not found in device list")
                false
            }
        }

        /**
         * Request USB permission for the configured device.
         * This will show the system permission dialog.
         */
        fun requestUsbPermission() {
            val usbDeviceId = _state.value.usbDeviceId ?: return
            val device = usbManager.deviceList.values.find { it.deviceId == usbDeviceId }
            if (device == null) {
                Log.w(TAG, "Cannot request permission - USB device $usbDeviceId not found")
                return
            }

            if (usbManager.hasPermission(device)) {
                Log.d(TAG, "Already have permission for USB device $usbDeviceId")
                // Trigger reconnect since we have permission
                viewModelScope.launch {
                    signalReconnecting()
                    transportAdmin.reconnectRNodeInterface()
                }
                return
            }

            // Register receiver to listen for permission result
            if (!receiverRegistered) {
                val filter = IntentFilter(ACTION_USB_PERMISSION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(usbPermissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(usbPermissionReceiver, filter)
                }
                receiverRegistered = true
                Log.d(TAG, "Registered USB permission receiver")
            }

            val intent =
                Intent(ACTION_USB_PERMISSION).apply {
                    setPackage(context.packageName)
                }
            val flags =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
            val permissionIntent = PendingIntent.getBroadcast(context, 0, intent, flags)

            Log.d(TAG, "Requesting USB permission for device $usbDeviceId")
            usbManager.requestPermission(device, permissionIntent)
        }

        /**
         * Toggle the enabled state of the interface.
         */
        fun toggleEnabled() {
            val entity = currentEntity ?: return
            viewModelScope.launch {
                try {
                    val newEnabled = !entity.enabled
                    interfaceRepository.toggleInterfaceEnabled(entity.id, newEnabled)
                    currentEntity = entity.copy(enabled = newEnabled)
                    _state.update {
                        it.copy(interfaceEnabled = newEnabled)
                    }
                    Log.d(TAG, "Toggled interface ${entity.name} enabled: $newEnabled")
                } catch (e: Exception) {
                    Log.e(TAG, "Error toggling interface", e)
                }
            }
        }

        /**
         * Parsed configuration fields from configJson.
         */
        private data class ParsedConfig(
            val connectionMode: String? = null,
            val targetDeviceName: String? = null,
            val tcpHost: String? = null,
            val tcpPort: Int? = null,
            val usbDeviceId: Int? = null,
            val frequency: Long? = null,
            val bandwidth: Int? = null,
            val spreadingFactor: Int? = null,
            val txPower: Int? = null,
            val codingRate: Int? = null,
            val interfaceMode: String? = null,
        )

        @Suppress("SwallowedException")
        private fun parseConfigJson(
            configJson: String,
            type: String,
        ): ParsedConfig =
            try {
                val json = JSONObject(configJson)
                when (type) {
                    "RNode" ->
                        ParsedConfig(
                            connectionMode = json.optString("connection_mode", "classic"),
                            targetDeviceName = json.optString("target_device_name", "").ifEmpty { null },
                            tcpHost = json.optString("tcp_host", "").ifEmpty { null },
                            tcpPort = if (json.has("tcp_port")) json.getInt("tcp_port") else null,
                            usbDeviceId = if (json.has("usb_device_id")) json.getInt("usb_device_id") else null,
                            frequency = json.optLong("frequency", 0).takeIf { it > 0 },
                            bandwidth = json.optInt("bandwidth", 0).takeIf { it > 0 },
                            spreadingFactor = json.optInt("spreading_factor", 0).takeIf { it > 0 },
                            txPower = json.optInt("tx_power", 0).takeIf { it > 0 },
                            codingRate = json.optInt("coding_rate", 0).takeIf { it > 0 },
                            interfaceMode = json.optString("mode", "full"),
                        )
                    "TCPClient" ->
                        ParsedConfig(
                            tcpHost = json.optString("target_host", ""),
                            tcpPort = json.optInt("target_port", 4242),
                            interfaceMode = json.optString("mode", "full"),
                        )
                    "TCPServer" ->
                        ParsedConfig(
                            tcpHost = json.optString("listen_ip", "0.0.0.0"),
                            tcpPort = json.optInt("listen_port", 4242),
                            interfaceMode = json.optString("mode", "full"),
                        )
                    else ->
                        ParsedConfig(
                            interfaceMode = json.optString("mode", "full"),
                        )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error parsing config JSON", e)
                ParsedConfig()
            }

        override fun onCleared() {
            super.onCleared()
            // Unregister USB permission receiver if registered
            if (receiverRegistered) {
                try {
                    context.unregisterReceiver(usbPermissionReceiver)
                    Log.d(TAG, "Unregistered USB permission receiver")
                } catch (e: Exception) {
                    Log.w(TAG, "Error unregistering USB permission receiver", e)
                }
                receiverRegistered = false
            }
        }
    }
