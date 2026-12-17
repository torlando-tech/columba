package network.columba.app.viewmodel

import network.columba.app.data.repository.OfflineMapRegion

/**
 * Result of checking for updates for a region.
 */
@androidx.compose.runtime.Immutable
data class UpdateCheckResult(
    val regionId: Long,
    val currentVersion: String?,
    val latestVersion: String?,
    val isChecking: Boolean = false,
    val error: UiMessage? = null,
) {
    val hasUpdate: Boolean
        get() = latestVersion != null && currentVersion != null && latestVersion != currentVersion
}

/**
 * UI state for the Offline Maps screen.
 */
@androidx.compose.runtime.Immutable
data class OfflineMapsState(
    val regions: List<OfflineMapRegion> = emptyList(),
    val totalStorageBytes: Long = 0L,
    val isLoading: Boolean = true,
    val isDeleting: Boolean = false,
    val isImporting: Boolean = false,
    val importSuccessMessage: UiMessage? = null,
    val errorMessage: UiMessage? = null,
    val updateCheckResults: Map<Long, UpdateCheckResult> = emptyMap(),
    val latestTileVersion: String? = null,
) {
    /**
     * Get a human-readable total storage string.
     */
    fun getTotalStorageString(): String =
        when {
            totalStorageBytes < 1024 -> "$totalStorageBytes B"
            totalStorageBytes < 1024 * 1024 -> "${totalStorageBytes / 1024} KB"
            totalStorageBytes < 1024 * 1024 * 1024 -> "${totalStorageBytes / (1024 * 1024)} MB"
            else -> "%.1f GB".format(totalStorageBytes / (1024.0 * 1024.0 * 1024.0))
        }
}
