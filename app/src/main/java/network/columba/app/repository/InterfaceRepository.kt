package network.columba.app.repository

import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import network.columba.app.data.database.dao.InterfaceDao
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.NetworkRestriction
import network.columba.app.rns.api.model.toJsonString
import network.columba.app.ui.util.validation.ValidationConstants
import network.columba.app.util.validation.InputValidator
import network.columba.app.util.validation.ValidationResult
import org.json.JSONException
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for managing Reticulum network interface configurations.
 * Handles CRUD operations and conversion between InterfaceEntity and InterfaceConfig.
 */
@Singleton
class InterfaceRepository
    @Inject
    constructor(
        private val interfaceDao: InterfaceDao,
    ) {
        /**
         * Get all configured interfaces as InterfaceConfig objects.
         * Corrupted interfaces are logged and skipped.
         */
        val allInterfaces: Flow<List<InterfaceConfig>> =
            interfaceDao
                .getAllInterfaces()
                .map { entities -> entities.mapNotNull { safeEntityToConfig(it) } }

        /**
         * Get all enabled interfaces as InterfaceConfig objects.
         * Corrupted interfaces are logged and skipped.
         */
        val enabledInterfaces: Flow<List<InterfaceConfig>> =
            interfaceDao
                .getEnabledInterfaces()
                .map { entities -> entities.mapNotNull { safeEntityToConfig(it) } }

        /**
         * Safely convert an entity to config, returning null on error.
         */
        private fun safeEntityToConfig(entity: InterfaceEntity): InterfaceConfig? =
            try {
                entityToConfig(entity)
            } catch (e: Exception) {
                Log.e(TAG, "Skipping corrupted interface '${entity.name}': ${e.message}")
                null
            }

        /**
         * Get all interface entities (for UI display).
         */
        val allInterfaceEntities: Flow<List<InterfaceEntity>> = interfaceDao.getAllInterfaces()

        /**
         * Get enabled interface count.
         */
        val enabledInterfaceCount: Flow<Int> = interfaceDao.getEnabledInterfaceCount()

        /**
         * Get names of enabled interfaces that have bootstrap_only enabled.
         * These are TCP Client interfaces that will auto-detach once sufficient
         * discovered interfaces are connected (RNS 1.1.0+ bootstrap feature).
         */
        val bootstrapInterfaceNames: Flow<List<String>> =
            interfaceDao
                .getEnabledInterfaces()
                .map { entities ->
                    entities
                        .filter { entity ->
                            entity.type == "TCPClient" &&
                                entity.enabled &&
                                try {
                                    org.json.JSONObject(entity.configJson).optBoolean("bootstrap_only", false)
                                } catch (e: Exception) {
                                    android.util.Log.v("InterfaceRepository", "Failed to parse configJson for ${entity.name}", e)
                                    false
                                }
                        }.map { it.name }
                }

        /**
         * Get total interface count.
         */
        val totalInterfaceCount: Flow<Int> = interfaceDao.getTotalInterfaceCount()

        /**
         * Check if any Bluetooth-requiring interface (AndroidBLE or RNode) is enabled.
         */
        val hasEnabledBluetoothInterface: Flow<Boolean> = interfaceDao.hasEnabledBluetoothInterface()

        /**
         * Get a specific interface by ID.
         */
        fun getInterfaceById(id: Long): Flow<InterfaceEntity?> = interfaceDao.getInterfaceById(id)

        /**
         * Insert a new interface configuration.
         *
         * @param config The interface configuration to insert
         * @return The ID of the newly inserted interface
         */
        suspend fun insertInterface(config: InterfaceConfig): Long {
            val entity = configToEntity(config)
            return interfaceDao.insertInterface(entity)
        }

        suspend fun replaceOnboardingTcp(
            id: Long,
            expected: InterfaceConfig.TCPClient,
            replacement: InterfaceConfig.TCPClient,
        ): Boolean =
            interfaceDao.replaceOnboardingTcp(
                id,
                expected.name,
                expected.toJsonString(),
                replacement.name,
                replacement.toJsonString(),
            ) == 1

        /**
         * Update an existing interface configuration.
         *
         * @param id The ID of the interface to update
         * @param config The updated interface configuration
         */
        suspend fun updateInterface(
            id: Long,
            config: InterfaceConfig,
        ) {
            val entity = configToEntity(config).copy(id = id)
            interfaceDao.updateInterface(entity)
        }

        /**
         * Update an interface entity directly (for UI operations).
         */
        suspend fun updateInterfaceEntity(entity: InterfaceEntity) {
            interfaceDao.updateInterface(entity)
        }

        /**
         * Delete an interface by ID.
         */
        suspend fun deleteInterface(id: Long) {
            interfaceDao.deleteInterface(id)
        }

        /**
         * Toggle the enabled state of an interface.
         */
        suspend fun toggleInterfaceEnabled(
            id: Long,
            enabled: Boolean,
        ) {
            interfaceDao.setInterfaceEnabled(id, enabled)
        }

        /**
         * Delete all interfaces (useful for testing).
         */
        suspend fun deleteAllInterfaces() {
            interfaceDao.deleteAllInterfaces()
        }

        /**
         * Convert InterfaceConfig to InterfaceEntity for database storage.
         */
        private fun configToEntity(
            config: InterfaceConfig,
            displayOrder: Int = 0,
        ): InterfaceEntity =
            InterfaceEntity(
                name = config.name,
                type = config.typeName,
                enabled = config.enabled,
                configJson = config.toJsonString(),
                displayOrder = displayOrder,
            )

        /**
         * Convert InterfaceEntity to InterfaceConfig for use in application logic.
         * Validates all parsed values to ensure database integrity.
         *
         * @throws IllegalStateException if JSON is corrupted or invalid
         */
        fun entityToConfig(entity: InterfaceEntity): InterfaceConfig =
            try {
                val json = JSONObject(entity.configJson)

                when (entity.type) {
                    "AutoInterface" -> {
                        // Ports are optional - null means use RNS defaults
                        val discoveryPort =
                            if (json.has("discovery_port")) {
                                val port = json.getInt("discovery_port")
                                if (port !in 1..65535) {
                                    Log.e(TAG, "Invalid discovery port in database: $port")
                                    error("Invalid discovery port: $port")
                                }
                                port
                            } else {
                                null
                            }

                        val dataPort =
                            if (json.has("data_port")) {
                                val port = json.getInt("data_port")
                                if (port !in 1..65535) {
                                    Log.e(TAG, "Invalid data port in database: $port")
                                    error("Invalid data port: $port")
                                }
                                port
                            } else {
                                null
                            }

                        InterfaceConfig.AutoInterface(
                            name = entity.name,
                            enabled = entity.enabled,
                            groupId = json.optString("group_id", ""),
                            discoveryScope = json.optString("discovery_scope", "link"),
                            discoveryPort = discoveryPort,
                            dataPort = dataPort,
                            mode = json.optString("mode", "full"),
                            networkRestriction = parseRestriction(json, defaultForType = NetworkRestriction.WIFI_ONLY),
                        )
                    }

                    "TCPClient" -> {
                        val rawHost = json.getString("target_host")
                        val targetPort = json.getInt("target_port")

                        // Validate hostname (strips scheme prefixes like http://)
                        val targetHost =
                            when (val hostResult = InputValidator.validateHostname(rawHost)) {
                                is ValidationResult.Error -> {
                                    Log.e(TAG, "Invalid target host in database: $rawHost - ${hostResult.reason}")
                                    error("Invalid target host: $rawHost")
                                }
                                is ValidationResult.Success -> hostResult.value
                            }

                        // Validate port
                        if (targetPort !in 1..65535) {
                            Log.e(TAG, "Invalid target port in database: $targetPort")
                            error("Invalid target port: $targetPort")
                        }

                        InterfaceConfig.TCPClient(
                            name = entity.name,
                            enabled = entity.enabled,
                            targetHost = targetHost,
                            targetPort = targetPort,
                            kissFraming = json.optBoolean("kiss_framing", false),
                            // Absent/out-of-range fixed_mtu falls back to auto-configuration;
                            // a value below RNS's minimum would abort RNS startup.
                            fixedMtu =
                                json.optInt("fixed_mtu", 0).takeIf {
                                    it in ValidationConstants.MIN_MTU..ValidationConstants.MAX_MTU
                                },
                            mode = json.optString("mode", "full"),
                            networkName = json.optString("network_name", "").ifEmpty { null },
                            passphrase = json.optString("passphrase", "").ifEmpty { null },
                            bootstrapOnly = json.optBoolean("bootstrap_only", false),
                            socksProxyEnabled = json.optBoolean("socks_proxy_enabled", false),
                            socksProxyHost = json.optString("socks_proxy_host", "127.0.0.1"),
                            socksProxyPort = json.optInt("socks_proxy_port", 9050),
                            networkRestriction = parseRestriction(json, defaultForType = NetworkRestriction.ANY),
                        )
                    }

                    "RNode" -> {
                        val targetDeviceName = json.optString("target_device_name", "")
                        val targetDeviceAddress = json.optString("target_device_address", "").ifEmpty { null }
                        val connectionMode = json.optString("connection_mode", "classic")
                        var tcpHost: String? = json.optString("tcp_host", "").ifEmpty { null }
                        val tcpPort = json.optInt("tcp_port", 7633)
                        val usbDeviceId = if (json.has("usb_device_id")) json.getInt("usb_device_id") else null
                        val usbVendorId = if (json.has("usb_vendor_id")) json.getInt("usb_vendor_id") else null
                        val usbProductId = if (json.has("usb_product_id")) json.getInt("usb_product_id") else null

                        // Validate based on connection mode
                        when (connectionMode) {
                            "tcp" -> {
                                // TCP mode requires host
                                if (tcpHost.isNullOrBlank()) {
                                    Log.e(TAG, "Empty RNode TCP host in database")
                                    error("Empty RNode TCP host")
                                }
                                // Validate TCP host format (strips scheme prefixes like http://)
                                tcpHost =
                                    when (val result = InputValidator.validateHostname(tcpHost)) {
                                        is ValidationResult.Error -> {
                                            Log.e(TAG, "Invalid RNode TCP host: $tcpHost - ${result.reason}")
                                            error("Invalid RNode TCP host: $tcpHost")
                                        }
                                        is ValidationResult.Success -> result.value
                                    }
                                // Validate TCP port
                                if (tcpPort !in 1..65535) {
                                    Log.e(TAG, "Invalid RNode TCP port: $tcpPort")
                                    error("Invalid RNode TCP port: $tcpPort")
                                }
                            }
                            "usb" -> {
                                // USB mode requires device ID
                                if (usbDeviceId == null) {
                                    Log.e(TAG, "Missing RNode USB device ID in database")
                                    error("Missing RNode USB device ID")
                                }
                            }
                            else -> {
                                // Bluetooth modes (classic, ble) require device name
                                if (targetDeviceName.isBlank()) {
                                    Log.e(TAG, "Empty RNode target device name in database")
                                    error("Empty RNode target device name")
                                }
                            }
                        }

                        InterfaceConfig.RNode(
                            name = entity.name,
                            enabled = entity.enabled,
                            targetDeviceName = targetDeviceName,
                            targetDeviceAddress = targetDeviceAddress,
                            connectionMode = connectionMode,
                            tcpHost = tcpHost,
                            tcpPort = tcpPort,
                            usbDeviceId = usbDeviceId,
                            usbVendorId = usbVendorId,
                            usbProductId = usbProductId,
                            frequency = json.optLong("frequency", 915000000),
                            bandwidth = json.optInt("bandwidth", 125000),
                            txPower = json.optInt("tx_power", 7),
                            spreadingFactor = json.optInt("spreading_factor", 7),
                            codingRate = json.optInt("coding_rate", 5),
                            stAlock = if (json.has("st_alock")) json.getDouble("st_alock") else null,
                            ltAlock = if (json.has("lt_alock")) json.getDouble("lt_alock") else null,
                            mode = json.optString("mode", "full"),
                            networkName = json.optString("network_name", "").ifEmpty { null },
                            passphrase = json.optString("passphrase", "").ifEmpty { null },
                            enableFramebuffer = json.optBoolean("enable_framebuffer", true),
                            networkRestriction = parseRestriction(json, defaultForType = NetworkRestriction.ANY),
                        )
                    }

                    "UDP" -> {
                        val rawListenIp = json.optString("listen_ip", "0.0.0.0")
                        val listenPort = json.optInt("listen_port", 4242)
                        val rawForwardIp = json.optString("forward_ip", "255.255.255.255")
                        val forwardPort = json.optInt("forward_port", 4242)

                        // Validate IPs (strips scheme prefixes like http://)
                        val listenIp =
                            when (val listenIpResult = InputValidator.validateHostname(rawListenIp)) {
                                is ValidationResult.Error -> {
                                    Log.e(TAG, "Invalid listen IP in database: $rawListenIp - ${listenIpResult.reason}")
                                    error("Invalid listen IP: $rawListenIp")
                                }
                                is ValidationResult.Success -> listenIpResult.value
                            }

                        val forwardIp =
                            when (val forwardIpResult = InputValidator.validateHostname(rawForwardIp)) {
                                is ValidationResult.Error -> {
                                    Log.e(TAG, "Invalid forward IP in database: $rawForwardIp - ${forwardIpResult.reason}")
                                    error("Invalid forward IP: $rawForwardIp")
                                }
                                is ValidationResult.Success -> forwardIpResult.value
                            }

                        // Validate ports
                        if (listenPort !in 1..65535) {
                            Log.e(TAG, "Invalid listen port in database: $listenPort")
                            error("Invalid listen port: $listenPort")
                        }
                        if (forwardPort !in 1..65535) {
                            Log.e(TAG, "Invalid forward port in database: $forwardPort")
                            error("Invalid forward port: $forwardPort")
                        }

                        InterfaceConfig.UDP(
                            name = entity.name,
                            enabled = entity.enabled,
                            listenIp = listenIp,
                            listenPort = listenPort,
                            forwardIp = forwardIp,
                            forwardPort = forwardPort,
                            mode = json.optString("mode", "full"),
                            networkRestriction = parseRestriction(json, defaultForType = NetworkRestriction.ANY),
                        )
                    }

                    "AndroidBLE" -> {
                        // Get device name from JSON, empty string is valid (omits from advertisement)
                        val deviceName = json.optString("device_name", "")

                        // Validate device name only if not empty
                        // Empty device names are allowed - they omit the name from BLE advertisement
                        if (deviceName.isNotBlank()) {
                            when (val nameResult = InputValidator.validateDeviceName(deviceName)) {
                                is ValidationResult.Error -> {
                                    Log.e(TAG, "Invalid device name in database: $deviceName - ${nameResult.reason}")
                                    error("Invalid device name: $deviceName")
                                }
                                else -> {}
                            }
                        }

                        InterfaceConfig.AndroidBLE(
                            name = entity.name,
                            enabled = entity.enabled,
                            deviceName = deviceName,
                            maxConnections = json.optInt("max_connections", 7),
                            mode = json.optString("mode", "full"),
                            blePowerPreset = json.optString("ble_power_preset", "balanced"),
                            bleDiscoveryIntervalMs = json.optLong("ble_discovery_interval_ms", 5000L),
                            bleDiscoveryIntervalIdleMs = json.optLong("ble_discovery_interval_idle_ms", 30000L),
                            bleScanDurationMs = json.optLong("ble_scan_duration_ms", 10000L),
                            bleAdvertisingRefreshIntervalMs = json.optLong("ble_advertising_refresh_interval_ms", 60_000L),
                            networkRestriction = parseRestriction(json, defaultForType = NetworkRestriction.ANY),
                        )
                    }

                    "TCPServer" -> {
                        val rawListenIp = json.optString("listen_ip", "0.0.0.0")
                        val listenPort = json.optInt("listen_port", 4242)

                        // Validate listen IP (strips scheme prefixes like http://)
                        val listenIp =
                            when (val listenIpResult = InputValidator.validateHostname(rawListenIp)) {
                                is ValidationResult.Error -> {
                                    Log.e(TAG, "Invalid listen IP in database: $rawListenIp - ${listenIpResult.reason}")
                                    error("Invalid listen IP: $rawListenIp")
                                }
                                is ValidationResult.Success -> listenIpResult.value
                            }

                        // Validate port
                        if (listenPort !in 1..65535) {
                            Log.e(TAG, "Invalid listen port in database: $listenPort")
                            error("Invalid listen port: $listenPort")
                        }

                        InterfaceConfig.TCPServer(
                            name = entity.name,
                            enabled = entity.enabled,
                            listenIp = listenIp,
                            listenPort = listenPort,
                            mode = json.optString("mode", "full"),
                            networkName = json.optString("network_name", "").ifEmpty { null },
                            passphrase = json.optString("passphrase", "").ifEmpty { null },
                            networkRestriction = parseRestriction(json, defaultForType = NetworkRestriction.ANY),
                        )
                    }

                    else -> {
                        Log.e(TAG, "Unknown interface type in database: ${entity.type}")
                        throw IllegalArgumentException("Unknown interface type: ${entity.type}")
                    }
                }
            } catch (e: JSONException) {
                Log.e(TAG, "Corrupted JSON in database for interface '${entity.name}': ${e.message}", e)
                error("Corrupted interface configuration for '${entity.name}': ${e.message}")
            }

        /**
         * Find an RNode interface configured for a specific USB device ID.
         * Used to check if a USB device is already configured when it's plugged in.
         * @deprecated Use findRNodeByUsbVidPid instead - device IDs are runtime IDs that change
         */
        suspend fun findRNodeByUsbDeviceId(usbDeviceId: Int): InterfaceEntity? = interfaceDao.findRNodeByUsbDeviceId(usbDeviceId)

        /**
         * Find an RNode interface by USB Vendor ID and Product ID.
         * This is the preferred method for matching USB devices since VID/PID are stable
         * hardware identifiers, unlike device IDs which are runtime IDs that can change.
         */
        suspend fun findRNodeByUsbVidPid(
            vendorId: Int,
            productId: Int,
        ): InterfaceEntity? {
            Log.d(TAG, "findRNodeByUsbVidPid: looking for VID=$vendorId (0x${vendorId.toString(16)}), PID=$productId (0x${productId.toString(16)})")
            val result = interfaceDao.findRNodeByUsbVidPid(vendorId, productId)
            if (result != null) {
                Log.d(TAG, "findRNodeByUsbVidPid: FOUND '${result.name}' configJson=${result.configJson}")
            } else {
                Log.d(TAG, "findRNodeByUsbVidPid: NOT FOUND - no matching RNode interface in database")
            }
            return result
        }

        /**
         * Get an interface by ID (one-shot query, not Flow).
         * Useful for intent handling where we need immediate result.
         */
        suspend fun getInterfaceByIdOnce(id: Long): InterfaceEntity? = interfaceDao.getInterfaceByIdOnce(id)

        /**
         * Find an interface by name.
         * Used to look up the database ID when navigating from the network status screen.
         */
        suspend fun findInterfaceByName(name: String): InterfaceEntity? = interfaceDao.findInterfaceByName(name)

        /**
         * Parse the optional `network_restriction` field, falling back to the type-specific
         * default when missing or unrecognised. Pre-`network_restriction` rows are unaffected.
         */
        private fun parseRestriction(
            json: JSONObject,
            defaultForType: NetworkRestriction,
        ): NetworkRestriction {
            val raw = json.optString("network_restriction", "")
            if (raw.isEmpty()) return defaultForType
            return NetworkRestriction.fromValue(raw) ?: defaultForType
        }

        companion object {
            private const val TAG = "InterfaceRepository"
        }
    }
