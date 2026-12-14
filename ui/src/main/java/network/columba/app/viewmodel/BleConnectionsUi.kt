package network.columba.app.viewmodel

import androidx.annotation.StringRes
import network.columba.app.data.model.BleConnectionInfo
import network.columba.app.ui.R

// MIGRATED from app/src/main/java/network/columba/app/viewmodel/BleConnectionsViewModel.kt
// (hoist commit): pure UI state types consumed by IdentityScreen, now :ui-resident.
// The ViewModel stays :app-resident.

/**
 * Fallback classification for BLE connection errors. The UI shows
 * [BleConnectionsUiState.Error.detail] verbatim when present (upstream or
 * exception text), otherwise the localized string for the reason.
 */
enum class BleConnectionsErrorReason {
    UNKNOWN,
    REFRESH_FAILED,
}

@StringRes
fun BleConnectionsErrorReason.messageResource(): Int =
    when (this) {
        BleConnectionsErrorReason.UNKNOWN -> R.string.error_unknown
        BleConnectionsErrorReason.REFRESH_FAILED -> R.string.ble_failed_to_refresh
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
