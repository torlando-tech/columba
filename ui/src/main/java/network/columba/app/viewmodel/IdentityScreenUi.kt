package network.columba.app.viewmodel

// MIGRATED from app/src/main/java/network/columba/app/viewmodel/DebugViewModel.kt
// (hoist commit): pure UI state types consumed by IdentityScreen, now :ui-resident.
// The ViewModel stays :app-resident.

@androidx.compose.runtime.Immutable
data class DebugInfo(
    val isLoading: Boolean = true,
    val initialized: Boolean = false,
    val reticulumAvailable: Boolean = false,
    val storagePath: String = "",
    val interfaceCount: Int = 0,
    val interfaces: List<InterfaceInfo> = emptyList(),
    val error: UiMessage? = null,
    val transportEnabled: Boolean = false,
    val multicastLockHeld: Boolean = false,
    val wakeLockHeld: Boolean = false,
    // Process persistence debug info
    val heartbeatAgeSeconds: Long = -1,
    val healthCheckRunning: Boolean = false,
    val networkMonitorRunning: Boolean = false,
    val maintenanceRunning: Boolean = false,
    val lastLockRefreshAgeSeconds: Long = -1,
    val failedInterfaceCount: Int = 0,
)

@androidx.compose.runtime.Immutable
data class InterfaceInfo(
    val name: String,
    val type: String,
    val online: Boolean,
    // Error message if interface failed to initialize
    val error: String? = null,
)

@androidx.compose.runtime.Immutable
data class TestAnnounceResult(
    val success: Boolean,
    val hexHash: String? = null,
    val error: String? = null,
)
