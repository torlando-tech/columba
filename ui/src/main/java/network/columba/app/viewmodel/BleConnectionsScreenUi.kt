package network.columba.app.viewmodel

import network.columba.app.data.model.BleConnectionInfo

/**
 * Fallback classification for BLE connection errors. The UI shows
 * [BleConnectionsUiState.Error.detail] verbatim when present (upstream or
 * exception text), otherwise the localized string for the reason.
 */
enum class BleConnectionsErrorReason {
    UNKNOWN,
    REFRESH_FAILED,
}

/**
 * UI state for BLE connections screen.
 */
sealed class BleConnectionsUiState {
    object Loading : BleConnectionsUiState()

    data class Success(
        val connections: List<BleConnectionInfo>,
        val totalConnections: Int,
        val centralConnections: Int,
        val peripheralConnections: Int,
    ) : BleConnectionsUiState()

    data class Error(
        val detail: String?,
        val reason: BleConnectionsErrorReason = BleConnectionsErrorReason.UNKNOWN,
    ) : BleConnectionsUiState()

    object PermissionsRequired : BleConnectionsUiState()

    object BluetoothDisabled : BleConnectionsUiState()
}
