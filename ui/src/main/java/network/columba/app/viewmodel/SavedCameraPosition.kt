package network.columba.app.viewmodel

import androidx.compose.runtime.Immutable

/**
 * Saved camera position for restoring viewport across tab switches.
 */
@Immutable
data class SavedCameraPosition(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
)
