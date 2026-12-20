package network.columba.app.rns.host.flasher

import android.content.Context
import android.util.Log
import network.columba.app.rns.host.R
import network.columba.app.rns.host.usb.KotlinUSBBridge
import network.columba.app.rns.host.usb.UsbDeviceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Unified RNode flasher interface.
 *
 * This class provides a high-level API for flashing RNode firmware to devices,
 * automatically selecting the appropriate flashing protocol based on the device type.
 *
 * Supported devices:
 * - nRF52-based: RAK4631, Heltec T114, T-Echo (uses Nordic DFU)
 * - ESP32-based: Heltec LoRa32, T-Beam, T-Deck, etc. (uses ESPTool)
 *
 * Usage:
 * ```kotlin
 * val flasher = RNodeFlasher(context)
 *
 * // List connected devices
 * val devices = flasher.getConnectedDevices()
 *
 * // Detect device info
 * val info = flasher.detectDevice(deviceId)
 *
 * // Flash firmware
 * flasher.flashFirmware(deviceId, firmwarePackage) { state ->
 *     when (state) {
 *         is FlashState.Progress -> updateProgressUI(state.percent, state.message)
 *         is FlashState.Complete -> showSuccess()
 *         is FlashState.Error -> showError(state.message)
 *     }
 * }
 * ```
 */
@Suppress("TooManyFunctions")
class RNodeFlasher(
    private val context: Context,
) {
    companion object {
        private const val TAG = "Columba:RNodeFlasher"

        // nRF52 EEPROM wipe timing (rnodeconf uses 18s for LittleFS format + reboot)
        private const val NRF52_EEPROM_WIPE_WAIT_MS = 18_000L
        private const val NRF52_RECONNECT_RETRIES = 5
        private const val NRF52_RECONNECT_DELAY_MS = 2_000L
        private const val PYXIS_DETECTION_TIMEOUT_MS = 1_500L
        private const val PYXIS_DETECTION_POLL_MS = 25L
        private const val PYXIS_DETECTION_MAX_BYTES = 4_096
    }

    private val usbBridge = KotlinUSBBridge.getInstance(context)
    private val detector = RNodeDetector(usbBridge)
    private val nordicDfuFlasher = NordicDFUFlasher(usbBridge)
    private val espToolFlasher = ESPToolFlasher(usbBridge)

    val firmwareRepository = FirmwareRepository(context)
    val firmwareDownloader = FirmwareDownloader()

    private val _flashState = MutableStateFlow<FlashState>(FlashState.Idle)
    val flashState: StateFlow<FlashState> = _flashState.asStateFlow()

    val tncModeController = TncModeController(usbBridge, detector, _flashState)

    private val pyxisFlashCore =
        PyxisFlashCore(
            findDevice = { deviceId -> usbBridge.getConnectedUsbDevices().find { it.deviceId == deviceId } },
            transport =
                PyxisEspToolTransport { request ->
                    espToolFlasher.flash(
                        firmwareZipStream = request.firmwareZipStream,
                        deviceId = request.deviceId,
                        board = request.board,
                        vendorId = request.vendorId,
                        productId = request.productId,
                        consoleImageStream = request.consoleImageStream,
                        verifyFlashWrites = request.verifyFlashWrites,
                        performBackupHardReset = request.performBackupHardReset,
                        flashSizeBytes = request.flashSizeBytes,
                        progressCallback = request.progressCallback,
                    )
                },
            emitState = { state -> _flashState.value = state },
        )

    private val pyxisDeviceDetector = PyxisDeviceDetector(::queryPyxisVersion)

    /**
     * Flash state for UI observation.
     */
    sealed class FlashState {
        data object Idle : FlashState()

        data class Detecting(
            val message: FlashText,
        ) : FlashState()

        data class Progress(
            val percent: Int,
            val message: FlashText,
        ) : FlashState()

        data class Provisioning(
            val message: FlashText,
        ) : FlashState()

        data class NeedsManualReset(
            val board: RNodeBoard,
            val message: FlashText,
            val firmwareHash: ByteArray? = null,
        ) : FlashState() {
            override fun equals(other: Any?): Boolean {
                if (this === other) return true
                if (other !is NeedsManualReset) return false
                if (board != other.board) return false
                if (message != other.message) return false
                if (firmwareHash != null) {
                    if (other.firmwareHash == null) return false
                    if (!firmwareHash.contentEquals(other.firmwareHash)) return false
                } else if (other.firmwareHash != null) {
                    return false
                }
                return true
            }

            override fun hashCode(): Int {
                var result = board.hashCode()
                result = 31 * result + message.hashCode()
                result = 31 * result + (firmwareHash?.contentHashCode() ?: 0)
                return result
            }
        }

        data class Complete(
            val deviceInfo: RNodeDeviceInfo?,
        ) : FlashState()

        data class Error(
            val message: FlashText,
            val recoverable: Boolean = true,
        ) : FlashState()
    }

    /**
     * Get list of connected USB devices that could be RNodes.
     */
    fun getConnectedDevices(): List<UsbDeviceInfo> = usbBridge.getConnectedUsbDevices()

    /**
     * Check if we have USB permission for a device.
     */
    fun hasPermission(deviceId: Int): Boolean = usbBridge.hasPermission(deviceId)

    /**
     * Request USB permission for a device.
     */
    fun requestPermission(
        deviceId: Int,
        callback: (Boolean) -> Unit,
    ) {
        usbBridge.requestPermission(deviceId, callback)
    }

    /** Query the production Pyxis VERSION command without entering the ROM bootloader. */
    suspend fun detectPyxisDevice(deviceId: Int): PyxisDeviceIdentity? {
        // Automatic attach classification must not trigger or race Android's USB
        // permission dialog. Without an existing grant, use the neutral ESP32-S3
        // action screen and let the selected workflow request permission.
        if (!usbBridge.hasPermission(deviceId)) return null
        return pyxisDeviceDetector.detect(deviceId)
    }

    private suspend fun queryPyxisVersion(deviceId: Int): String? =
        withContext(Dispatchers.IO) {
            var input: InputStream? = null
            var output: java.io.OutputStream? = null
            try {
                val streams =
                    usbBridge.openSerialStreams(
                        vendorId = null,
                        productId = null,
                        deviceId = deviceId,
                        baudRate = RNodeConstants.BAUD_RATE_DEFAULT,
                        // Detection must not toggle ESP32-S3 reset/boot control lines.
                        dtr = null,
                        rts = null,
                    )
                input = streams.first
                output = streams.second
                output.write("VERSION\n".encodeToByteArray())
                output.flush()

                val transcript = StringBuilder()
                val deadline = System.currentTimeMillis() + PYXIS_DETECTION_TIMEOUT_MS
                while (System.currentTimeMillis() < deadline && transcript.length < PYXIS_DETECTION_MAX_BYTES) {
                    while (input.available() > 0 && transcript.length < PYXIS_DETECTION_MAX_BYTES) {
                        val next = input.read()
                        if (next < 0) break
                        transcript.append(next.toChar())
                    }
                    if (PyxisDeviceDetector.parseIdentity(transcript.toString()) != null) {
                        return@withContext transcript.toString()
                    }
                    delay(PYXIS_DETECTION_POLL_MS)
                }
                transcript.toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Pyxis VERSION probe did not identify device $deviceId: ${e.message}")
                null
            } finally {
                try {
                    output?.close()
                } catch (_: Exception) {
                }
                try {
                    input?.close()
                } catch (_: Exception) {
                }
            }
        }

    /**
     * Detect if a connected device is an RNode and get its info.
     *
     * @param deviceId USB device ID to check
     * @return Device info if detected, null otherwise
     */
    suspend fun detectDevice(deviceId: Int): RNodeDeviceInfo? =
        withContext(Dispatchers.IO) {
            _flashState.value = FlashState.Detecting(flashText(R.string.flash_connecting_device))

            try {
                // Connect to device
                if (!usbBridge.connect(deviceId, RNodeConstants.BAUD_RATE_DEFAULT)) {
                    Log.e(TAG, "Failed to connect to device $deviceId")
                    _flashState.value = FlashState.Error(flashText(R.string.flash_connect_failed))
                    return@withContext null
                }

                _flashState.value = FlashState.Detecting(flashText(R.string.rnode_detecting))

                // Detect device
                val deviceInfo = detector.getDeviceInfo()

                if (deviceInfo != null) {
                    Log.i(TAG, "Detected RNode: ${deviceInfo.board.displayName}")
                    _flashState.value = FlashState.Idle
                } else {
                    Log.w(TAG, "Device is not an RNode or could not be detected")
                    _flashState.value = FlashState.Error(flashText(R.string.rnode_not_rnode))
                }

                // Disconnect after detection
                usbBridge.disconnect()

                deviceInfo
            } catch (e: Exception) {
                Log.e(TAG, "Device detection failed", e)
                _flashState.value = FlashState.Error(flashText(R.string.rnode_detection_failed, e.message ?: "null"))
                usbBridge.disconnect()
                null
            }
        }

    /**
     * Perform only the bounded RNode KISS identity handshake.
     *
     * Used for USB attachment routing where reading the complete device profile
     * would add unnecessary serial commands and latency.
     */
    suspend fun isRNodeDevice(deviceId: Int): Boolean =
        withContext(Dispatchers.IO) {
            try {
                if (!usbBridge.connect(
                        deviceId = deviceId,
                        baudRate = RNodeConstants.BAUD_RATE_DEFAULT,
                        dtr = null,
                        rts = null,
                    )
                ) {
                    return@withContext false
                }
                detector.isRNode()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "RNode identity detection failed", e)
                false
            } finally {
                usbBridge.disconnect()
            }
        }

    /**
     * Flash a validated Pyxis package without touching RNode or persistent partitions.
     *
     * This path writes only the package's boot_app0 and application images through
     * [ESPToolFlasher]. It intentionally skips RNode update indication, console/NVS/
     * LittleFS images, bootloader, partition table, reboot waits, and provisioning.
     */
    suspend fun flashPyxisFirmware(
        deviceId: Int,
        pyxisPackage: PyxisFirmwarePackage,
    ): Boolean =
        withContext(Dispatchers.IO) {
            pyxisFlashCore.flash(deviceId, pyxisPackage)
        }

    /**
     * Flash firmware to a device.
     *
     * @param deviceId USB device ID to flash
     * @param firmwarePackage Firmware package to flash
     * @param consoleImage Optional console image (SPIFFS) for ESP32 devices
     * @return true if flashing succeeded
     */
    suspend fun flashFirmware(
        deviceId: Int,
        firmwarePackage: FirmwarePackage,
        consoleImage: InputStream? = null,
    ): Boolean =
        withContext(Dispatchers.IO) {
            _flashState.value = FlashState.Progress(0, flashText(R.string.flash_starting))

            try {
                // Verify firmware integrity
                if (!firmwarePackage.verifyIntegrity()) {
                    _flashState.value = FlashState.Error(flashText(R.string.rnode_firmware_corrupted))
                    return@withContext false
                }

                // Check if device is ESP32-S3 native USB (needs manual reset after flashing)
                val deviceInfo = usbBridge.getConnectedUsbDevices().find { it.deviceId == deviceId }
                val isNativeUsb =
                    deviceInfo?.let {
                        ESPToolFlasher.isNativeUsbDevice(it.vendorId, it.productId)
                    } ?: false

                // Select flasher based on platform
                val success =
                    when (firmwarePackage.platform) {
                        RNodePlatform.NRF52 -> {
                            flashNrf52(deviceId, firmwarePackage)
                        }
                        RNodePlatform.ESP32 -> {
                            flashEsp32(deviceId, firmwarePackage, consoleImage)
                        }
                        else -> {
                            _flashState.value =
                                FlashState.Error(
                                    flashText(
                                        R.string.rnode_unsupported_platform,
                                        firmwarePackage.platform,
                                    ),
                                )
                            false
                        }
                    }

                if (success) {
                    // Calculate the firmware hash from the binary for provisioning
                    val firmwareHash = firmwarePackage.calculateFirmwareBinaryHash()

                    when (firmwarePackage.platform) {
                        RNodePlatform.NRF52 -> {
                            // nRF52 DFU already reboots the device after DFU Stop, and
                            // NordicDFUFlasher waits POST_DFU_SETTLE_MS for finalization.
                            // Just wait for USB re-enumeration to complete.
                            _flashState.value = FlashState.Progress(96, flashText(R.string.rnode_verifying))
                            kotlinx.coroutines.delay(3000L)
                        }
                        else -> {
                            // ESP32 needs a hard reset after flashing — wait for reboot.
                            // Native USB devices need more time for USB re-enumeration.
                            _flashState.value = FlashState.Progress(96, flashText(R.string.rnode_waiting_reboot))
                            val rebootDelay = if (isNativeUsb) 6000L else 5000L
                            kotlinx.coroutines.delay(rebootDelay)
                        }
                    }

                    // Provision the device (write EEPROM and set firmware hash)
                    // provisionDevice() handles USB re-enumeration with retries
                    val provisionSuccess =
                        provisionDevice(
                            deviceId,
                            firmwarePackage.board,
                            FrequencyBand.fromFilename(firmwarePackage.zipFile.name),
                            firmwareHash,
                            expectedFirmwareVersion = firmwarePackage.version,
                        )

                    if (!provisionSuccess) {
                        Log.w(TAG, "Provisioning failed, but flash was successful")
                        // Don't fail the whole operation — flash succeeded, and
                        // the device works without provisioning (Columba sends radio
                        // params at runtime). Override the Error state from provisionDevice().
                        _flashState.value = FlashState.Complete(null)
                    }
                }

                success
            } catch (e: Exception) {
                Log.e(TAG, "Flash failed", e)
                _flashState.value = FlashState.Error(flashText(R.string.flash_failed_error, e.message ?: "null"))
                false
            }
        }

    /**
     * Flash firmware to a device using auto-detection.
     *
     * @param deviceId USB device ID to flash
     * @param firmwareStream Firmware ZIP file stream
     * @param deviceInfo Pre-detected device info (optional, will detect if null)
     * @param consoleImage Optional console image for ESP32 devices
     * @return true if flashing succeeded
     */
    suspend fun flashFirmwareAutoDetect(
        deviceId: Int,
        firmwareStream: InputStream,
        deviceInfo: RNodeDeviceInfo? = null,
        consoleImage: InputStream? = null,
    ): Boolean =
        withContext(Dispatchers.IO) {
            _flashState.value = FlashState.Progress(0, flashText(R.string.rnode_preparing))

            try {
                // Detect device if not provided
                val info = deviceInfo ?: detectDevice(deviceId)

                if (info == null) {
                    _flashState.value = FlashState.Error(flashText(R.string.rnode_could_not_detect))
                    return@withContext false
                }

                // Check if device is ESP32-S3 native USB (needs manual reset after flashing)
                val usbDeviceInfo = usbBridge.getConnectedUsbDevices().find { it.deviceId == deviceId }
                val isNativeUsb =
                    usbDeviceInfo?.let {
                        ESPToolFlasher.isNativeUsbDevice(it.vendorId, it.productId)
                    } ?: false

                _flashState.value = FlashState.Progress(5, flashText(R.string.flash_starting))

                // Select flasher based on platform
                val success =
                    when (info.platform) {
                        RNodePlatform.NRF52 -> {
                            flashNrf52Direct(deviceId, firmwareStream)
                        }
                        RNodePlatform.ESP32 -> {
                            flashEsp32Direct(deviceId, firmwareStream, info.board, consoleImage)
                        }
                        else -> {
                            _flashState.value =
                                FlashState.Error(
                                    flashText(
                                        R.string.rnode_unsupported_platform,
                                        info.platform,
                                    ),
                                )
                            false
                        }
                    }

                if (success) {
                    // Wait for device reboot, then provision
                    _flashState.value = FlashState.Progress(96, flashText(R.string.rnode_waiting_reboot))

                    // Give device time to boot after hard reset
                    // Native USB devices need more time for USB re-enumeration
                    val rebootDelay = if (isNativeUsb) 6000L else 5000L
                    kotlinx.coroutines.delay(rebootDelay)

                    // Provision the device (write EEPROM and set firmware hash)
                    // provisionDevice() handles USB re-enumeration with retries
                    // Note: firmwareHash is null - will be obtained from device
                    val provisionSuccess =
                        provisionDevice(
                            deviceId,
                            info.board,
                            FrequencyBand.fromModelCode(info.model),
                            null,
                        )

                    if (!provisionSuccess) {
                        Log.w(TAG, "Provisioning failed, but flash was successful")
                        // Don't fail the whole operation — flash succeeded, and
                        // the device works without provisioning (Columba sends radio
                        // params at runtime). Override the Error state from provisionDevice().
                        _flashState.value = FlashState.Complete(null)
                    }
                }

                success
            } catch (e: Exception) {
                Log.e(TAG, "Flash failed", e)
                _flashState.value = FlashState.Error(flashText(R.string.flash_failed_error, e.message ?: "null"))
                false
            }
        }

    private suspend fun flashNrf52(
        deviceId: Int,
        firmwarePackage: FirmwarePackage,
    ): Boolean =
        nordicDfuFlasher.flash(
            firmwarePackage.getInputStream(),
            deviceId,
            createProgressCallback(),
        )

    private suspend fun flashNrf52Direct(
        deviceId: Int,
        firmwareStream: InputStream,
    ): Boolean =
        nordicDfuFlasher.flash(
            firmwareStream,
            deviceId,
            createProgressCallback(),
        )

    private suspend fun flashEsp32(
        deviceId: Int,
        firmwarePackage: FirmwarePackage,
        consoleImage: InputStream?,
    ): Boolean {
        // Get device info to pass VID/PID for native USB detection
        val deviceInfo = usbBridge.getConnectedUsbDevices().find { it.deviceId == deviceId }
        val vendorId = deviceInfo?.vendorId ?: 0
        val productId = deviceInfo?.productId ?: 0

        // For native USB devices (ESP32-S3), skip the firmware update indication.
        // These devices either:
        // 1. Don't have RNode firmware yet (so CMD_FW_UPD won't work)
        // 2. May already be in bootloader mode from manual entry (connecting would interfere)
        // For devices with USB-UART bridges (CP2102, CH343, etc.), try the indication.
        val isNativeUsb = ESPToolFlasher.isNativeUsbDevice(vendorId, productId)
        if (!isNativeUsb) {
            _flashState.value = FlashState.Progress(2, flashText(R.string.rnode_preparing_device))
            if (!prepareFirmwareUpdate(deviceId)) {
                Log.w(TAG, "Could not send firmware update indication, proceeding anyway")
            }
        } else {
            Log.d(TAG, "Skipping firmware update indication for native USB device")
        }

        return try {
            espToolFlasher.flash(
                firmwarePackage.getInputStream(),
                deviceId,
                firmwarePackage.board,
                vendorId,
                productId,
                consoleImage,
                createEspProgressCallback(),
            )
        } catch (e: ESPToolFlasher.ManualBootModeRequired) {
            _flashState.value = FlashState.Error(flashText(e.messageRes), recoverable = true)
            false
        }
    }

    private suspend fun flashEsp32Direct(
        deviceId: Int,
        firmwareStream: InputStream,
        board: RNodeBoard,
        consoleImage: InputStream?,
    ): Boolean {
        // Get device info to pass VID/PID for native USB detection
        val deviceInfo = usbBridge.getConnectedUsbDevices().find { it.deviceId == deviceId }
        val vendorId = deviceInfo?.vendorId ?: 0
        val productId = deviceInfo?.productId ?: 0

        // For native USB devices (ESP32-S3), skip the firmware update indication.
        // These devices either:
        // 1. Don't have RNode firmware yet (so CMD_FW_UPD won't work)
        // 2. May already be in bootloader mode from manual entry (connecting would interfere)
        // For devices with USB-UART bridges (CP2102, CH343, etc.), try the indication.
        val isNativeUsb = ESPToolFlasher.isNativeUsbDevice(vendorId, productId)
        if (!isNativeUsb) {
            _flashState.value = FlashState.Progress(2, flashText(R.string.rnode_preparing_device))
            if (!prepareFirmwareUpdate(deviceId)) {
                Log.w(TAG, "Could not send firmware update indication, proceeding anyway")
            }
        } else {
            Log.d(TAG, "Skipping firmware update indication for native USB device")
        }

        return try {
            espToolFlasher.flash(
                firmwareStream,
                deviceId,
                board,
                vendorId,
                productId,
                consoleImage,
                createEspProgressCallback(),
            )
        } catch (e: ESPToolFlasher.ManualBootModeRequired) {
            _flashState.value = FlashState.Error(flashText(e.messageRes), recoverable = true)
            false
        }
    }

    /**
     * Prepare the RNode for a firmware update by sending the CMD_FW_UPD command.
     *
     * This tells the running RNode firmware that a firmware update is about to begin.
     * For ESP32 devices, this enables the auto-reset functionality via DTR/RTS signals.
     *
     * Based on rnodeconf's indicate_firmware_update() function which is called before
     * invoking esptool.
     *
     * @param deviceId USB device ID
     * @return true if the command was sent successfully
     */
    private suspend fun prepareFirmwareUpdate(deviceId: Int): Boolean {
        return try {
            // Connect to send KISS command
            if (!usbBridge.connect(deviceId, RNodeConstants.BAUD_RATE_DEFAULT)) {
                Log.e(TAG, "Failed to connect for firmware update indication")
                return false
            }

            // Send the firmware update indication
            val success = detector.indicateFirmwareUpdate()

            // Disconnect - esptool will reconnect
            // Give the device a moment to process before disconnecting
            kotlinx.coroutines.delay(500)
            usbBridge.disconnect()

            // Additional delay to let the device fully prepare
            kotlinx.coroutines.delay(500)

            success
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send firmware update indication", e)
            usbBridge.disconnect()
            false
        }
    }

    private fun createProgressCallback(): NordicDFUFlasher.ProgressCallback =
        object : NordicDFUFlasher.ProgressCallback {
            override fun onProgress(
                percent: Int,
                message: FlashText,
            ) {
                _flashState.value = FlashState.Progress(percent, message)
            }

            override fun onError(error: FlashText) {
                _flashState.value = FlashState.Error(error)
            }

            override fun onComplete() {
                // Complete state is set by the main flash function
            }
        }

    private fun createEspProgressCallback(): ESPToolFlasher.ProgressCallback =
        object : ESPToolFlasher.ProgressCallback {
            override fun onProgress(
                percent: Int,
                stage: ESPToolFlasher.FlashStage,
                message: FlashText,
            ) {
                _flashState.value = FlashState.Progress(percent, message)
            }

            override fun onError(error: FlashText) {
                _flashState.value = FlashState.Error(error)
            }

            override fun onComplete() {
                // Complete state is set by the main flash function
            }
        }

    /**
     * Download and flash firmware for a board.
     *
     * @param deviceId USB device ID to flash
     * @param board Target board type
     * @param frequencyBand Frequency band
     * @param version Version to download (null for latest)
     * @param source Firmware source (GitHub repo) to download from
     * @return true if successful
     */
    suspend fun downloadAndFlash(
        deviceId: Int,
        board: RNodeBoard,
        frequencyBand: FrequencyBand,
        version: String? = null,
        source: FirmwareSource = FirmwareSource.Official,
    ): Boolean =
        withContext(Dispatchers.IO) {
            _flashState.value = FlashState.Progress(0, flashText(R.string.rnode_checking_firmware))

            try {
                // Get release info
                val release =
                    if (version != null) {
                        val releases = firmwareDownloader.getAvailableReleases(source)
                        releases?.find { it.version == version }
                    } else {
                        firmwareDownloader.getLatestRelease(source)
                    }

                if (release == null) {
                    _flashState.value = FlashState.Error(flashText(R.string.rnode_release_not_found))
                    return@withContext false
                }

                // Find firmware asset
                val asset = firmwareDownloader.findFirmwareAsset(release, board, frequencyBand)
                if (asset == null) {
                    _flashState.value =
                        FlashState.Error(
                            flashText(
                                R.string.rnode_no_firmware_found,
                                board.displayName,
                                frequencyBand.displayName,
                            ),
                        )
                    return@withContext false
                }

                _flashState.value = FlashState.Progress(5, flashText(R.string.rnode_downloading_firmware))

                // Download firmware
                var downloadedData: ByteArray? = null

                firmwareDownloader.downloadFirmware(
                    asset,
                    object : FirmwareDownloader.DownloadCallback {
                        override fun onProgress(
                            bytesDownloaded: Long,
                            totalBytes: Long,
                        ) {
                            val percent =
                                if (totalBytes > 0) {
                                    5 + ((bytesDownloaded * 15) / totalBytes).toInt()
                                } else {
                                    5
                                }
                            _flashState.value =
                                FlashState.Progress(
                                    percent,
                                    flashText(
                                        R.string.rnode_downloading_progress,
                                        bytesDownloaded / 1024,
                                        totalBytes / 1024,
                                    ),
                                )
                        }

                        override fun onComplete(data: ByteArray) {
                            downloadedData = data
                        }

                        override fun onError(error: FlashText) {
                            _flashState.value = FlashState.Error(error)
                        }
                    },
                )

                if (downloadedData == null) {
                    return@withContext false
                }

                // Save firmware
                _flashState.value = FlashState.Progress(20, flashText(R.string.rnode_saving_firmware))

                val firmwarePackage =
                    firmwareRepository.saveFirmware(
                        source,
                        board,
                        release.version,
                        frequencyBand,
                        downloadedData!!,
                    )

                if (firmwarePackage == null) {
                    _flashState.value = FlashState.Error(flashText(R.string.rnode_save_firmware_failed))
                    return@withContext false
                }

                // Flash firmware
                flashFirmware(deviceId, firmwarePackage)
            } catch (e: Exception) {
                Log.e(TAG, "Download and flash failed", e)
                _flashState.value = FlashState.Error(flashText(R.string.rnode_failed_error, e.message ?: "null"))
                false
            }
        }

    /**
     * Reset the flash state to idle.
     */
    fun resetState() {
        _flashState.value = FlashState.Idle
    }

    /**
     * Get console image input stream from assets.
     * The console image provides the web interface for ESP32-based RNodes.
     */
    fun getConsoleImageStream(): InputStream? =
        try {
            // Check for bundled console image
            val consoleFile = File(context.filesDir, "console_image.bin")
            if (consoleFile.exists()) {
                consoleFile.inputStream()
            } else {
                // Try to load from assets
                context.assets.open("firmware/console_image.bin")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Console image not available: ${e.message}")
            null
        }

    /**
     * Provision a freshly flashed device.
     *
     * After flashing, the device needs to be provisioned with:
     * 1. EEPROM device info (product, model, serial, checksum, blank signature)
     * 2. Firmware hash set to match the actual firmware
     *
     * This should be called after the device has been reset and is running the new firmware.
     *
     * @param deviceId USB device ID
     * @param board The board type that was flashed
     * @param band The frequency band for this device
     * @param firmwareHash The pre-calculated SHA256 hash of the firmware binary (optional)
     * @return true if provisioning succeeded
     */
    @Suppress("LoopWithTooManyJumpStatements", "LongMethod", "CyclomaticComplexMethod")
    suspend fun provisionDevice(
        deviceId: Int,
        board: RNodeBoard,
        band: FrequencyBand = FrequencyBand.BAND_868_915,
        firmwareHash: ByteArray? = null,
        expectedFirmwareVersion: String? = null,
    ): Boolean =
        withContext(Dispatchers.IO) {
            _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_waiting))

            try {
                // After reset, device may take time to re-enumerate and may have new device ID
                // Try multiple times with increasing delays
                var connected = false
                var actualDeviceId = deviceId
                val maxRetries = 5
                val retryDelayMs = 2000L

                for (attempt in 1..maxRetries) {
                    Log.d(TAG, "Provisioning connect attempt $attempt/$maxRetries")
                    _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_connecting, attempt))

                    // First try the original device ID
                    if (usbBridge.connect(deviceId, RNodeConstants.BAUD_RATE_DEFAULT)) {
                        connected = true
                        actualDeviceId = deviceId
                        break
                    }

                    // If that failed, the device may have re-enumerated with a new ID
                    // (e.g. nRF52 bootloader → application mode with different PID).
                    // Scan for any supported USB serial device with a different ID.
                    Log.d(TAG, "Original device ID failed, scanning for re-enumerated device...")
                    val devices = usbBridge.getConnectedUsbDevices()
                    val reEnumeratedDevice =
                        devices.find { it.deviceId != deviceId }

                    if (reEnumeratedDevice != null) {
                        Log.d(
                            TAG,
                            "Found device with new ID: ${reEnumeratedDevice.deviceId} " +
                                "(VID=0x${reEnumeratedDevice.vendorId.toString(16)}, " +
                                "PID=0x${reEnumeratedDevice.productId.toString(16)})",
                        )

                        // Android drops USB permissions on re-enumeration but shows
                        // UsbResolverActivity ("Open with Columba?") automatically.
                        // Don't request permission ourselves — just try to connect.
                        // If the user hasn't tapped the system dialog yet, connect()
                        // will fail and we'll retry on the next attempt.
                        if (usbBridge.connect(reEnumeratedDevice.deviceId, RNodeConstants.BAUD_RATE_DEFAULT)) {
                            connected = true
                            actualDeviceId = reEnumeratedDevice.deviceId
                            break
                        } else {
                            Log.d(TAG, "Connect failed (likely waiting for USB permission grant)")
                        }
                    }

                    // Wait before retrying
                    if (attempt < maxRetries) {
                        Log.d(TAG, "Waiting ${retryDelayMs}ms before retry...")
                        kotlinx.coroutines.delay(retryDelayMs)
                    }
                }

                if (!connected) {
                    Log.e(TAG, "Failed to connect for provisioning after $maxRetries attempts")
                    _flashState.value = FlashState.Error(flashText(R.string.rnode_prov_connect_failed))
                    return@withContext false
                }

                Log.i(TAG, "Connected to device $actualDeviceId for provisioning")

                // Small delay to let the device settle after boot
                kotlinx.coroutines.delay(1000)

                // Check if already provisioned
                _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_checking))
                val deviceInfo = detector.getDeviceInfo()

                if (deviceInfo?.isProvisioned == true) {
                    // Device is already provisioned - just set firmware hash if needed
                    // Note: "Missing Config" display is normal for host-controlled mode (Reticulum apps)
                    Log.i(TAG, "Device is already provisioned (configured: ${deviceInfo.isConfigured})")
                    if (!deviceInfo.isConfigured) {
                        Log.i(TAG, "Device shows 'Missing Config' - this is normal for Reticulum apps")
                    }

                    // Verify firmware version if expected version is known
                    val firmwareVersion = deviceInfo.firmwareVersion
                    if (expectedFirmwareVersion != null && firmwareVersion != null) {
                        if (firmwareVersion != expectedFirmwareVersion) {
                            Log.e(
                                TAG,
                                "Firmware version mismatch: expected=$expectedFirmwareVersion, " +
                                    "actual=$firmwareVersion",
                            )
                            _flashState.value =
                                FlashState.Error(
                                    flashText(
                                        R.string.rnode_prov_version_mismatch,
                                        firmwareVersion,
                                        expectedFirmwareVersion,
                                    ),
                                    recoverable = true,
                                )
                            usbBridge.disconnect()
                            return@withContext false
                        }
                        Log.i(TAG, "Firmware version verified: $firmwareVersion")
                    }

                    // Set firmware hash
                    _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_setting_hash))
                    val hashToSet = firmwareHash ?: detector.getFirmwareHash()
                    if (hashToSet != null) {
                        detector.setFirmwareHash(hashToSet)
                    }

                    // Verify firmware hash if expected hash is known
                    if (firmwareHash != null) {
                        val actualHash = detector.getFirmwareHash()
                        if (actualHash != null && !actualHash.contentEquals(firmwareHash)) {
                            Log.e(TAG, "Firmware hash mismatch after flash")
                            _flashState.value =
                                FlashState.Error(
                                    flashText(R.string.rnode_prov_hash_mismatch),
                                    recoverable = true,
                                )
                            usbBridge.disconnect()
                            return@withContext false
                        }
                        if (actualHash != null) {
                            Log.i(TAG, "Firmware hash verified successfully")
                        }
                    }

                    usbBridge.disconnect()
                    _flashState.value = FlashState.Complete(deviceInfo)
                    return@withContext true
                }

                // For nRF52 boards, wipe EEPROM first to initialize LittleFS.
                // The nRF52 emulates EEPROM using LittleFS on internal flash. After DFU,
                // the filesystem may be uninitialized, causing individual byte writes to
                // crash the device. The wipe formats LittleFS and triggers a hard reset.
                // rnodeconf always does this wipe before provisioning nRF52 devices.
                if (board.platform == RNodePlatform.NRF52) {
                    _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_preparing_eeprom))
                    if (!detector.wipeEeprom()) {
                        Log.e(TAG, "Failed to send EEPROM wipe command")
                        _flashState.value = FlashState.Error(flashText(R.string.rnode_prov_wipe_failed))
                        usbBridge.disconnect()
                        return@withContext false
                    }

                    // Device will hard-reset after wipe — disconnect and wait
                    usbBridge.disconnect()
                    _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_waiting_reset))
                    // nRF52 LittleFS format + reboot is slow (rnodeconf uses 18s)
                    kotlinx.coroutines.delay(NRF52_EEPROM_WIPE_WAIT_MS)

                    // Reconnect — device may have new ID after reboot
                    var reconnected = false
                    for (attempt in 1..NRF52_RECONNECT_RETRIES) {
                        _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_reconnecting, attempt))

                        if (usbBridge.connect(actualDeviceId, RNodeConstants.BAUD_RATE_DEFAULT)) {
                            reconnected = true
                            break
                        }

                        // Scan for re-enumerated device (new ID after reboot)
                        val devices = usbBridge.getConnectedUsbDevices()
                        val reEnumeratedDevice = devices.find { it.deviceId != actualDeviceId }
                        if (reEnumeratedDevice != null) {
                            if (usbBridge.connect(reEnumeratedDevice.deviceId, RNodeConstants.BAUD_RATE_DEFAULT)) {
                                actualDeviceId = reEnumeratedDevice.deviceId
                                reconnected = true
                                break
                            }
                        }

                        if (attempt < NRF52_RECONNECT_RETRIES) {
                            kotlinx.coroutines.delay(NRF52_RECONNECT_DELAY_MS)
                        }
                    }

                    if (!reconnected) {
                        Log.e(TAG, "Failed to reconnect after EEPROM wipe")
                        _flashState.value = FlashState.Error(flashText(R.string.rnode_prov_reconnect_failed))
                        return@withContext false
                    }

                    Log.i(TAG, "Reconnected to device $actualDeviceId after EEPROM wipe")
                    kotlinx.coroutines.delay(1000) // Let device settle
                }

                // Provision EEPROM
                _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_writing))
                if (!detector.provisionAndSetFirmwareHash(board, band, firmwareHash)) {
                    Log.e(TAG, "Provisioning failed")
                    _flashState.value = FlashState.Error(flashText(R.string.rnode_prov_failed))
                    usbBridge.disconnect()
                    return@withContext false
                }

                // Wait for writes to complete
                _flashState.value = FlashState.Provisioning(flashText(R.string.flash_finalizing))
                kotlinx.coroutines.delay(2000)

                // Reset device to apply changes
                _flashState.value = FlashState.Provisioning(flashText(R.string.flash_resetting_device))
                detector.resetDevice()
                usbBridge.disconnect()

                // Wait for device to reboot
                kotlinx.coroutines.delay(3000)

                // Verify provisioning — device may have re-enumerated with a new ID
                _flashState.value = FlashState.Provisioning(flashText(R.string.rnode_prov_verifying))
                var verifyConnected = false
                for (attempt in 1..3) {
                    if (usbBridge.connect(actualDeviceId, RNodeConstants.BAUD_RATE_DEFAULT)) {
                        verifyConnected = true
                        break
                    }
                    // Scan for re-enumerated device (new ID after reset)
                    val devices = usbBridge.getConnectedUsbDevices()
                    val reEnumerated = devices.find { it.deviceId != actualDeviceId }
                    if (reEnumerated != null &&
                        usbBridge.connect(reEnumerated.deviceId, RNodeConstants.BAUD_RATE_DEFAULT)
                    ) {
                        actualDeviceId = reEnumerated.deviceId
                        verifyConnected = true
                        break
                    }
                    kotlinx.coroutines.delay(2000)
                }
                if (!verifyConnected) {
                    // Device may have changed ports after reset, but provisioning likely succeeded
                    Log.w(TAG, "Could not reconnect to verify, but provisioning likely succeeded")
                    _flashState.value = FlashState.Complete(null)
                    return@withContext true
                }

                kotlinx.coroutines.delay(500)
                val verifiedInfo = detector.getDeviceInfo()

                // Verify firmware version if expected version is known
                val firmwareVersion = verifiedInfo?.firmwareVersion
                if (expectedFirmwareVersion != null && firmwareVersion != null) {
                    if (firmwareVersion != expectedFirmwareVersion) {
                        Log.e(
                            TAG,
                            "Firmware version mismatch after provisioning: " +
                                "expected=$expectedFirmwareVersion, " +
                                "actual=$firmwareVersion",
                        )
                        _flashState.value =
                            FlashState.Error(
                                flashText(
                                    R.string.rnode_prov_version_mismatch,
                                    firmwareVersion,
                                    expectedFirmwareVersion,
                                ),
                                recoverable = true,
                            )
                        usbBridge.disconnect()
                        return@withContext false
                    }
                    Log.i(TAG, "Firmware version verified: $firmwareVersion")
                }

                usbBridge.disconnect()

                if (verifiedInfo?.isProvisioned == true) {
                    Log.i(TAG, "Provisioning verified successfully")
                    _flashState.value = FlashState.Complete(verifiedInfo)
                    true
                } else {
                    Log.w(TAG, "Provisioning verification failed, but writes may have succeeded")
                    _flashState.value = FlashState.Complete(verifiedInfo)
                    true // Optimistic - EEPROM writes likely succeeded
                }
            } catch (e: Exception) {
                Log.e(TAG, "Provisioning failed", e)
                _flashState.value = FlashState.Error(flashText(R.string.rnode_prov_failed_error, e.message ?: "null"))
                usbBridge.disconnect()
                false
            }
        }

    /**
     * Signal that the user has manually reset the device after flashing.
     * This triggers the provisioning step.
     *
     * @param deviceId USB device ID
     * @param board The board type that was flashed
     * @param band The frequency band for this device
     * @param firmwareHash The pre-calculated SHA256 hash of the firmware binary (optional)
     */
    suspend fun onDeviceManuallyReset(
        deviceId: Int,
        board: RNodeBoard,
        band: FrequencyBand = FrequencyBand.BAND_868_915,
        firmwareHash: ByteArray? = null,
    ): Boolean {
        Log.i(TAG, "Device manually reset, starting provisioning (band=${band.displayName}, hash provided: ${firmwareHash != null})")
        return provisionDevice(deviceId, board, band, firmwareHash)
    }

    /**
     * Notify that flashing is complete but manual reset is required.
     * The UI should show instructions for the user to reset the device.
     */
    fun notifyNeedsManualReset(board: RNodeBoard) {
        _flashState.value =
            FlashState.NeedsManualReset(
                board,
                flashText(R.string.rnode_reset_instructions, board.displayName),
            )
    }
}
