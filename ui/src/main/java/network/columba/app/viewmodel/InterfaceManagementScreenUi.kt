package network.columba.app.viewmodel

import android.bluetooth.BluetoothAdapter
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.ui.model.InterfaceConfigState

/**
 * State for the interface management screen.
 *
 * Hoisted to :ui (same package as the ViewModel that produces it, so consumers'
 * imports are unchanged) as part of the InterfaceManagementScreen extraction;
 * the ViewModel stays :app-resident.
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
    val canSend: Boolean?,
    val parentName: String?,
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
    val statusReason: String? = null,
)

/**
 * The InterfaceManagementScreen seam: every ViewModel call the screen's render makes,
 * plus the paste-config import dialog (driven by the :app-resident
 * InterfaceImportViewModel). Implemented in :app (MainActivity wiring) by delegating
 * to InterfaceManagementViewModel + InterfaceImportViewModel; the screen itself only
 * sees this interface so it stays a pure (state, actions) render.
 */
interface InterfaceManagementActions {
    /** Re-read pending changes edited on other screens (wizards) while we were away. */
    fun refreshExternalPendingChanges()

    /** Portable config snippet for the context-menu Copy/Share actions; null on render failure. */
    fun exportConfigText(interfaceEntity: InterfaceEntity): String?

    fun dismissBlePermissionRequest()

    fun updateBlePermissions(granted: Boolean)

    fun applyChanges()

    fun toggleInterface(
        id: Long,
        enabled: Boolean,
        hasPermissions: Boolean,
    )

    fun showEditDialog(interfaceEntity: InterfaceEntity)

    fun deleteInterface(id: Long)

    fun hideDialog()

    fun saveInterface()

    fun updateConfigState(update: (InterfaceConfigState) -> InterfaceConfigState)

    fun clearSuccess()

    fun clearError()

    fun clearInfo()

    fun clearApplyError()

    fun requestBlePermission()

    fun showAddDialog()

    // Paste-config import dialog (InterfaceImportViewModel).

    fun openImportDialog()

    fun closeImportDialog()

    fun updateImportText(text: String)

    fun toggleImportItem(index: Int)

    fun importSelected()

    fun consumeImportResult()
}
