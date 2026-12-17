package network.columba.app.viewmodel

import androidx.compose.runtime.Immutable

/**
 * Download wizard step.
 */
enum class DownloadWizardStep {
    /** Select the center location */
    LOCATION,

    /** Select radius and zoom range */
    RADIUS,

    /** Confirm and start download */
    CONFIRM,

    /** Download in progress */
    DOWNLOADING,
}

/**
 * Radius option for offline map download.
 */
enum class RadiusOption(
    val km: Int,
    val label: String,
) {
    SMALL(5, "5 km"),
    MEDIUM(10, "10 km"),
    LARGE(25, "25 km"),
    EXTRA_LARGE(50, "50 km"),
    HUGE(100, "100 km"),
}

/**
 * Download progress tracking for MapLibre OfflineManager.
 */
@Immutable
data class DownloadProgress(
    val progress: Float = 0f,
    val completedResources: Long = 0L,
    val requiredResources: Long = 0L,
    val isComplete: Boolean = false,
    val errorMessage: UiMessage? = null,
    val statusMessage: UiMessage? = null, // Shown during post-download finalization (e.g., style caching)
)

/**
 * Address search result for display in the UI.
 */
@Immutable
data class AddressSearchResult(
    val displayName: UiMessage,
    val latitude: Double,
    val longitude: Double,
)

/**
 * UI state for the offline map download wizard.
 */
@Immutable
data class OfflineMapDownloadState(
    val step: DownloadWizardStep = DownloadWizardStep.LOCATION,
    val centerLatitude: Double? = null,
    val centerLongitude: Double? = null,
    val radiusOption: RadiusOption = RadiusOption.MEDIUM,
    val minZoom: Int = 0,
    val maxZoom: Int = 14,
    val name: String = "",
    val estimatedTileCount: Long = 0L,
    val estimatedSizeBytes: Long = 0L,
    val downloadProgress: DownloadProgress? = null,
    val isComplete: Boolean = false,
    val errorMessage: UiMessage? = null,
    val createdRegionId: Long? = null,
    val maplibreRegionId: Long? = null,
    // Address search fields
    val addressQuery: String = "",
    val addressSearchResults: List<AddressSearchResult> = emptyList(),
    val isSearchingAddress: Boolean = false,
    val addressSearchError: UiMessage? = null,
    val isGeocoderAvailable: Boolean = true, // Checked on init
    val httpEnabled: Boolean = true, // HTTP map source enabled (needed for downloads)
    val httpAutoDisabled: Boolean = false, // True when HTTP was auto-disabled after download
    val styleCacheWarning: UiMessage? = null, // Non-null when style caching failed but tiles were saved
    val updateRegionId: Long? = null, // Non-null when updating an existing region (delete old on complete)
) {
    /**
     * Check if the location is set.
     */
    val hasLocation: Boolean
        get() = centerLatitude != null && centerLongitude != null

    /**
     * Check if the name is valid.
     */
    val hasValidName: Boolean
        get() = name.isNotBlank()

    /**
     * Get a human-readable estimated size string.
     */
    fun getEstimatedSizeString(): String =
        when {
            estimatedSizeBytes < 1024 -> "$estimatedSizeBytes B"
            estimatedSizeBytes < 1024 * 1024 -> "${estimatedSizeBytes / 1024} KB"
            estimatedSizeBytes < 1024 * 1024 * 1024 -> "${estimatedSizeBytes / (1024 * 1024)} MB"
            else -> "%.1f GB".format(estimatedSizeBytes / (1024.0 * 1024.0 * 1024.0))
        }
}
