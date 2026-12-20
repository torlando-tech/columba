package network.columba.app.rns.host.flasher

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Information about available firmware for a board.
 */
data class FirmwareInfo(
    val board: RNodeBoard,
    val version: String,
    val frequencyBand: FrequencyBand,
    val downloadUrl: String,
    val sha256: String,
    val releaseDate: String,
    val releaseNotes: String?,
    val fileSize: Long,
)

/**
 * Repository for managing firmware packages.
 */
class FirmwareRepository(
    private val context: Context,
) {
    companion object {
        private const val TAG = "Columba:FirmwareRepo"
        private const val FIRMWARE_DIR = "firmware"

        // Bundled firmware versions (update when new firmware is released)
        val BUNDLED_FIRMWARE =
            mapOf(
                RNodeBoard.RAK4631 to "1.78",
                RNodeBoard.HELTEC_V3 to "1.78",
                RNodeBoard.TBEAM to "1.78",
            )
    }

    private fun firmwareDir(source: FirmwareSource): File = File(context.filesDir, "$FIRMWARE_DIR/${source.id}").also { it.mkdirs() }

    /**
     * Get all downloaded firmware packages for a specific source.
     */
    fun getDownloadedFirmware(source: FirmwareSource): List<FirmwarePackage> =
        firmwareDir(source).listFiles()?.filter { it.extension == "zip" }?.mapNotNull { file ->
            parseFirmwareFile(file)
        } ?: emptyList()

    /**
     * Get firmware packages for a specific board and source.
     */
    fun getFirmwareForBoard(
        source: FirmwareSource,
        board: RNodeBoard,
    ): List<FirmwarePackage> = getDownloadedFirmware(source).filter { it.board == board }

    /**
     * Get the latest firmware package for a board from a specific source.
     */
    fun getLatestFirmware(
        source: FirmwareSource,
        board: RNodeBoard,
        frequencyBand: FrequencyBand,
    ): FirmwarePackage? =
        getFirmwareForBoard(source, board)
            .filter { it.frequencyBand == frequencyBand }
            .maxByOrNull { it.version }

    /**
     * Check if firmware update is available for a device (checks the official source).
     */
    fun isUpdateAvailable(deviceInfo: RNodeDeviceInfo): Boolean {
        val currentVersion = deviceInfo.firmwareVersion ?: return false
        val latestPackage =
            getLatestFirmware(
                FirmwareSource.Official,
                deviceInfo.board,
                FrequencyBand.fromModelCode(deviceInfo.model),
            ) ?: return false

        return compareVersions(latestPackage.version, currentVersion) > 0
    }

    /**
     * Save a downloaded firmware package for a specific source.
     */
    fun saveFirmware(
        source: FirmwareSource,
        board: RNodeBoard,
        version: String,
        frequencyBand: FrequencyBand,
        data: ByteArray,
        sha256: String? = null,
    ): FirmwarePackage? {
        val filename = "${board.firmwarePrefix}${frequencyBand.modelSuffix}_v$version.zip"
        val file = File(firmwareDir(source), filename)

        return try {
            file.writeBytes(data)

            // Verify hash if provided
            if (sha256 != null) {
                val actualHash = FirmwarePackage.calculateSha256(file)
                if (!actualHash.equals(sha256, ignoreCase = true)) {
                    Log.e(TAG, "SHA256 mismatch for $filename")
                    file.delete()
                    return null
                }
            }

            FirmwarePackage(
                board = board,
                version = version,
                frequencyBand = frequencyBand,
                platform = board.platform,
                zipFile = file,
                sha256 = sha256,
                releaseDate = null,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save firmware", e)
            null
        }
    }

    /**
     * Delete downloaded firmware for a specific source, or all sources if null.
     */
    fun clearCache(source: FirmwareSource? = null) {
        if (source != null) {
            firmwareDir(source).listFiles()?.forEach { it.delete() }
        } else {
            listOf(
                FirmwareSource.Official,
                FirmwareSource.MicroReticulum,
                FirmwareSource.CommunityEdition,
                FirmwareSource.Custom,
            ).forEach { src -> firmwareDir(src).listFiles()?.forEach { it.delete() } }
        }
    }

    /**
     * Get total size of all cached firmware across all sources.
     */
    fun getCacheSize(): Long =
        listOf(
            FirmwareSource.Official,
            FirmwareSource.MicroReticulum,
            FirmwareSource.CommunityEdition,
            FirmwareSource.Custom,
        ).sumOf { src -> firmwareDir(src).listFiles()?.sumOf { it.length() } ?: 0L }

    private fun parseFirmwareFile(file: File): FirmwarePackage? {
        val name = file.nameWithoutExtension

        // Parse filename: {prefix}_{band}_v{version}
        val board =
            RNodeBoard.entries.find { name.startsWith(it.firmwarePrefix) }
                ?: return null

        val frequencyBand = FrequencyBand.fromFilename(name)

        val versionMatch = Regex("_v([\\d.]+)$").find(name)
        val version = versionMatch?.groupValues?.get(1) ?: "unknown"

        return FirmwarePackage(
            board = board,
            version = version,
            frequencyBand = frequencyBand,
            platform = board.platform,
            zipFile = file,
            sha256 = null,
            releaseDate = null,
        )
    }

    private fun compareVersions(
        v1: String,
        v2: String,
    ): Int {
        val parts1 = v1.split(".").map { it.toIntOrNull() ?: 0 }
        val parts2 = v2.split(".").map { it.toIntOrNull() ?: 0 }

        val maxLen = maxOf(parts1.size, parts2.size)
        for (i in 0 until maxLen) {
            val p1 = parts1.getOrElse(i) { 0 }
            val p2 = parts2.getOrElse(i) { 0 }
            if (p1 != p2) return p1.compareTo(p2)
        }
        return 0
    }
}
