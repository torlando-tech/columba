@file:Suppress("TooManyFunctions", "SwallowedException")

package network.columba.app.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SignalCellularOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import network.columba.app.R
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.data.model.InterfaceType
import network.columba.app.rns.api.model.NetworkRestriction
import network.columba.app.rns.host.ble.util.BlePermissionManager
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.ui.components.BlePermissionBottomSheet
import network.columba.app.ui.components.InterfaceConfigDialog
import network.columba.app.ui.components.InterfaceConfigImportDialog
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.ui.components.RNodeBatteryIndicator
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.components.interfaceTypeIconData
import network.columba.app.viewmodel.InterfaceImportViewModel
import network.columba.app.viewmodel.InterfaceManagementViewModel

/**
 * Screen for managing Reticulum network interfaces.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InterfaceManagementScreen(
    onNavigateBack: () -> Unit,
    onNavigateToRNodeWizard: (interfaceId: Long?) -> Unit = {},
    onNavigateToRNodePairingRepair: (interfaceId: Long) -> Unit = {},
    onNavigateToTcpClientWizard: (interfaceId: Long?) -> Unit = {},
    onNavigateToInterfaceStats: (interfaceId: Long) -> Unit = {},
    onNavigateToDiscoveredInterfaces: () -> Unit = {},
    viewModel: InterfaceManagementViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val configState by viewModel.configState.collectAsState()
    val importViewModel: InterfaceImportViewModel = hiltViewModel()
    val importState by importViewModel.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    viewModel.refreshExternalPendingChanges()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // State for delete confirmation dialog
    var interfaceToDelete by remember { mutableStateOf<InterfaceEntity?>(null) }

    // State for long-press context menu (Edit / Copy / Share / Delete)
    var contextMenuInterface by remember { mutableStateOf<InterfaceEntity?>(null) }

    // Portable config snippet for the interface whose context menu is open.
    // Null for device-bound interfaces (BLE / Bluetooth RNode), which hide the
    // copy/share actions rather than offering an unusable snippet.
    val contextMenuExportText =
        remember(contextMenuInterface) {
            contextMenuInterface?.let { viewModel.exportConfigText(it) }
        }

    // State for error dialog
    var errorDialogInterface by remember { mutableStateOf<InterfaceEntity?>(null) }

    // State for interface type selection
    var showTypeSelector by remember { mutableStateOf(false) }

    // State for the "Apply & Restart" confirmation dialog — shown on backends
    // that can't hot-reload interfaces (Python), where applying restarts the
    // RNS stack. Hot-reload backends apply directly without it.
    var showApplyRestartConfirm by remember { mutableStateOf(false) }

    // Permission state
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val permissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { permissions ->
            // After permissions granted, dismiss the request
            viewModel.dismissBlePermissionRequest()
            // Update permission state
            val hasPermissions = BlePermissionManager.hasAllPermissions(context)
            viewModel.updateBlePermissions(hasPermissions)
        }

    // Check BLE permissions on composition and when returning to screen
    LaunchedEffect(key1 = Unit, key2 = state.showBlePermissionRequest) {
        val hasPermissions = BlePermissionManager.hasAllPermissions(context)
        viewModel.updateBlePermissions(hasPermissions)
    }

    // Show permission bottom sheet when needed
    LaunchedEffect(state.showBlePermissionRequest) {
        if (state.showBlePermissionRequest) {
            // Bottom sheet will be shown below
        }
    }

    // Import result toast + surface the Apply button when the backend could
    // not hot-reload the freshly imported interfaces.
    LaunchedEffect(importState.resultMessage) {
        importState.resultMessage?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            importViewModel.consumeResult()
        }
    }
    LaunchedEffect(importState.importGeneration) {
        if (importState.importGeneration > 0) {
            viewModel.refreshExternalPendingChanges()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.iface_mgmt_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    // Show the apply action when there are pending changes. On a
                    // hot-reload backend (both kotlin and, since RNS 1.5.5, python)
                    // changes mostly apply live, so this only surfaces after a sync
                    // failure and applies directly (a full restart — the safe
                    // superset, which also covers any parameter edits that the
                    // live path doesn't reload).
                    if (state.hasPendingChanges) {
                        val hotReload = LocalCapabilities.current.interfaces.hotReloadInterfaces
                        Button(
                            onClick = {
                                if (hotReload) {
                                    viewModel.applyChanges()
                                } else {
                                    showApplyRestartConfirm = true
                                }
                            },
                            enabled = !state.isApplyingChanges,
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                ),
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (hotReload) stringResource(R.string.iface_mgmt_apply_changes) else stringResource(R.string.iface_mgmt_apply_restart))
                        }
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showTypeSelector = true },
                containerColor = MaterialTheme.colorScheme.primary,
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.iface_mgmt_add_interface))
            }
        },
    ) { paddingValues ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
        ) {
            if (state.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // Summary Card
                    Card(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                            ),
                    ) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceAround,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "${state.enabledCount}",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    stringResource(R.string.iface_cfg_enabled),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "${state.totalCount}",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    stringResource(R.string.iface_total),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            // Show Discovered count when discovery is enabled and has interfaces
                            if (state.isDiscoveryEnabled && state.discoveredInterfaceCount > 0) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        "${state.discoveredInterfaceCount}",
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        stringResource(R.string.iface_mgmt_discovered),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }

                    // Discovered Interfaces Card - always show to allow navigation to discovery settings
                    DiscoveredInterfacesSummaryCard(
                        totalCount = state.discoveredInterfaceCount,
                        availableCount = state.discoveredAvailableCount,
                        unknownCount = state.discoveredUnknownCount,
                        staleCount = state.discoveredStaleCount,
                        isDiscoveryEnabled = state.isDiscoveryEnabled,
                        onClick = onNavigateToDiscoveredInterfaces,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    // Interfaces List
                    if (state.interfaces.isEmpty()) {
                        EmptyInterfacesView()
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = fabClearance()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.interfaces.forEach { iface ->
                                val isOnline = state.interfaceOnlineStatus[iface.name]
                                val statusReason =
                                    effectiveRuntimeStatusReason(
                                        statusReason =
                                            state.transportInterfaces
                                                .firstOrNull { it.name == iface.name }
                                                ?.statusReason,
                                        interfaceId = iface.id,
                                        hasPendingChanges = state.hasPendingChanges,
                                        pendingInterfaceIds = state.pendingInterfaceIds,
                                    )
                                // Count spawned peers for this interface
                                val spawnedPeers =
                                    state.transportInterfaces.filter {
                                        it.parentName == iface.name
                                    }

                                item(key = "iface_${iface.id}") {
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        InterfaceCard(
                                            interfaceEntity = iface,
                                            onClick = { onNavigateToInterfaceStats(iface.id) },
                                            onClickLabel = stringResource(R.string.view_interface_details),
                                            onLongClick = { contextMenuInterface = iface },
                                            onLongClickLabel = stringResource(R.string.interface_actions),
                                            onToggle = { enabled ->
                                                val hasPermissions = BlePermissionManager.hasAllPermissions(context)
                                                viewModel.toggleInterface(iface.id, enabled, hasPermissions)
                                            },
                                            bluetoothState = state.bluetoothState,
                                            blePermissionsGranted = state.blePermissionsGranted,
                                            currentTransport = state.currentTransport,
                                            isOnline = isOnline,
                                            rnodeBattery = state.rnodeBatteryByInterface[iface.name],
                                            statusReason = statusReason,
                                            peerCount = spawnedPeers.size,
                                            onErrorClick = { errorDialogInterface = iface },
                                            onRepairPairing = {
                                                onNavigateToRNodePairingRepair(iface.id)
                                            },
                                            onRequestPermissions =
                                                if (iface.isBleInterface()) {
                                                    { viewModel.requestBlePermission() }
                                                } else {
                                                    null
                                                },
                                        )
                                        InterfaceCardContextMenu(
                                            expanded = contextMenuInterface?.id == iface.id,
                                            onDismiss = { contextMenuInterface = null },
                                            onEdit = {
                                                contextMenuInterface = null
                                                when (iface.type) {
                                                    "RNode" -> onNavigateToRNodeWizard(iface.id)
                                                    "TCPClient" -> onNavigateToTcpClientWizard(iface.id)
                                                    else -> viewModel.showEditDialog(iface)
                                                }
                                            },
                                            onCopyConfig =
                                                contextMenuExportText?.let { configText ->
                                                    {
                                                        copyInterfaceConfig(context, iface.name, configText)
                                                        contextMenuInterface = null
                                                    }
                                                },
                                            onShareConfig =
                                                contextMenuExportText?.let { configText ->
                                                    {
                                                        shareInterfaceConfig(context, iface.name, configText)
                                                        contextMenuInterface = null
                                                    }
                                                },
                                            onDelete = {
                                                interfaceToDelete = iface
                                                contextMenuInterface = null
                                            },
                                        )
                                    }
                                }

                                // Spawned sub-interfaces indented below parent
                                for ((index, peer) in spawnedPeers.withIndex()) {
                                    item(key = "peer_${iface.id}_$index") {
                                        SpawnedPeerCard(info = peer)
                                    }
                                }
                            }

                            // Shared-instance runtime interfaces (host + connected app
                            // clients) are spawned by RNS when hosting is enabled; they
                            // are not DB-configured, so they never match an InterfaceCard
                            // row. Surface the host and its clients as their own group.
                            val sharedInstanceHost =
                                state.transportInterfaces.firstOrNull {
                                    InterfaceType.fromName(it.type) == InterfaceType.SHARED_INSTANCE &&
                                        it.parentName.isNullOrBlank()
                                }
                            if (sharedInstanceHost != null) {
                                val sharedInstanceClients =
                                    state.transportInterfaces.filter {
                                        InterfaceType.fromName(it.type) == InterfaceType.SHARED_INSTANCE &&
                                            !it.parentName.isNullOrBlank()
                                    }
                                item(key = "shared_instance_host") {
                                    SharedInstanceHostCard(
                                        host = sharedInstanceHost,
                                        clientCount = sharedInstanceClients.size,
                                    )
                                }
                                sharedInstanceClients.forEachIndexed { index, client ->
                                    item(key = "shared_instance_client_$index") {
                                        SpawnedPeerCard(info = client)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Success/Error Messages
            AnimatedVisibility(
                visible = state.successMessage != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
            ) {
                state.successMessage?.let { message ->
                    SuccessMessage(message.resolve(context)) {
                        viewModel.clearSuccess()
                    }
                }
            }

            AnimatedVisibility(
                visible = state.errorMessage != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
            ) {
                state.errorMessage?.let { message ->
                    ErrorMessage(message.resolve(context)) {
                        viewModel.clearError()
                    }
                }
            }

            AnimatedVisibility(
                visible = state.infoMessage != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
            ) {
                state.infoMessage?.let { message ->
                    InfoMessage(message.resolve(context)) {
                        viewModel.clearInfo()
                    }
                }
            }
        }
    }

    // Add/Edit Dialog
    if (state.showAddDialog) {
        InterfaceConfigDialog(
            configState = configState,
            isEditing = state.editingInterface != null,
            onDismiss = { viewModel.hideDialog() },
            onSave = { viewModel.saveInterface() },
            onConfigUpdate = { newState -> viewModel.updateConfigState { newState } },
        )
    }

    // Delete Confirmation Dialog
    interfaceToDelete?.let { iface ->
        DeleteConfirmationDialog(
            interfaceName = iface.name,
            onConfirm = {
                viewModel.deleteInterface(iface.id)
                interfaceToDelete = null
            },
            onDismiss = { interfaceToDelete = null },
        )
    }

    // Interface Error Dialog
    errorDialogInterface?.let { iface ->
        val isOnline = state.interfaceOnlineStatus[iface.name]
        val errorMessage =
            iface.getErrorMessage(
                state.bluetoothState,
                state.blePermissionsGranted,
                isOnline,
            )
        if (errorMessage != null) {
            InterfaceErrorDialog(
                interfaceName = iface.name,
                errorMessage = errorMessage,
                onDismiss = { errorDialogInterface = null },
            )
        }
    }

    // Apply Changes Blocking Dialog
    if (state.isApplyingChanges) {
        ApplyChangesDialog()
    }

    // Apply Error Dialog
    state.applyChangesError?.let { error ->
        ApplyErrorDialog(
            errorMessage = error.resolve(context),
            onDismiss = { viewModel.clearApplyError() },
        )
    }

    // Bluetooth permission bottom sheet
    if (state.showBlePermissionRequest) {
        BlePermissionBottomSheet(
            onDismiss = { viewModel.dismissBlePermissionRequest() },
            onRequestPermissions = {
                viewModel.dismissBlePermissionRequest()
                val permissions = BlePermissionManager.getRequiredPermissions()
                permissionLauncher.launch(permissions.toTypedArray())
            },
            sheetState = sheetState,
        )
    }

    // Paste/import config dialog (also reachable from in-chat suggestions).
    if (importState.isOpen) {
        InterfaceConfigImportDialog(
            state = importState,
            onDismiss = importViewModel::close,
            onTextChange = importViewModel::updateText,
            onToggle = importViewModel::toggle,
            onImport = importViewModel::importSelected,
        )
    }

    // Interface type selection dialog
    if (showTypeSelector) {
        InterfaceTypeSelector(
            onPasteConfig = {
                showTypeSelector = false
                importViewModel.open()
            },
            onTypeSelected = { type ->
                showTypeSelector = false
                when (type) {
                    "RNode" -> onNavigateToRNodeWizard(null)
                    "TCPClient" -> onNavigateToTcpClientWizard(null)
                    "TCPServer" -> {
                        viewModel.showAddDialog()
                        viewModel.updateConfigState {
                            it.copy(type = type, name = "TCP Server", mode = "full")
                        }
                    }
                    else -> {
                        viewModel.showAddDialog()
                        viewModel.updateConfigState { it.copy(type = type) }
                    }
                }
            },
            onDismiss = { showTypeSelector = false },
        )
    }

    // "Apply & Restart" confirmation — shown on backends that can't hot-reload
    // interfaces (Python). applyChanges() rewrites the RNS config and restarts
    // the stack, so warn before the brief disconnect.
    if (showApplyRestartConfirm) {
        ScrollableAlertDialog(
            onDismissRequest = { showApplyRestartConfirm = false },
            title = { Text(stringResource(R.string.iface_mgmt_apply_restart)) },
            text = {
                Text(stringResource(R.string.iface_mgmt_apply_restart_message))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showApplyRestartConfirm = false
                        viewModel.applyChanges()
                    },
                ) {
                    Text(stringResource(R.string.iface_mgmt_apply_restart))
                }
            },
            dismissButton = {
                TextButton(onClick = { showApplyRestartConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

internal fun effectiveRuntimeStatusReason(
    statusReason: String?,
    interfaceId: Long,
    hasPendingChanges: Boolean,
    pendingInterfaceIds: Set<Long>,
): String? = statusReason.takeUnless { hasPendingChanges && interfaceId in pendingInterfaceIds }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InterfaceCard(
    interfaceEntity: InterfaceEntity,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onToggle: (Boolean) -> Unit,
    bluetoothState: Int,
    blePermissionsGranted: Boolean,
    currentTransport: CurrentTransport = CurrentTransport.NONE,
    isOnline: Boolean? = null,
    rnodeBattery: Int? = null,
    statusReason: String? = null,
    peerCount: Int = 0,
    onErrorClick: (() -> Unit)? = null,
    onRequestPermissions: (() -> Unit)? = null,
    onRepairPairing: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val toggleEnabled = interfaceEntity.shouldToggleBeEnabled(bluetoothState, blePermissionsGranted)
    val errorMessage = interfaceEntity.getErrorMessage(bluetoothState, blePermissionsGranted, isOnline)
    val online = isOnline == true && interfaceEntity.enabled
    val pairingRequired =
        interfaceEntity.enabled &&
            interfaceEntity.type == "RNode" &&
            statusReason == "pairing_required"
    val statusColor =
        when {
            online -> Color(0xFF4CAF50)
            pairingRequired -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        }
    val restrictionView = interfaceEntity.restrictionView(currentTransport)
    // Whether the card's right-column status reads "Restricted" instead of "Offline".
    // Only applies when the runtime filter would actually drop this interface — i.e.
    // Blocked (current transport excludes) or NoNetwork (no default route at all).
    val isRestrictedDormant = interfaceEntity.enabled &&
        (
            restrictionView is InterfaceRestrictionView.Blocked ||
                restrictionView is InterfaceRestrictionView.NoNetwork
        )
    // RNode battery is only shown when we have a live reading on a connected RNode.
    // The backend reports null when the RNode is offline / has no frame yet, so this
    // flag doubles as the "is the reading trustworthy" gate (matches the notification).
    val battery = if (online && interfaceEntity.type == "RNode") rnodeBattery else null

    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(
                    when {
                        onClick != null && onLongClick != null ->
                            Modifier.combinedClickable(
                                onClickLabel = onClickLabel,
                                onClick = onClick,
                                onLongClick = onLongClick,
                                onLongClickLabel = onLongClickLabel,
                            )
                        onClick != null ->
                            Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick)
                        onLongClick != null ->
                            Modifier.combinedClickable(
                                onClickLabel = onClickLabel,
                                onClick = {},
                                onLongClick = onLongClick,
                                onLongClickLabel = onLongClickLabel,
                            )
                        else -> Modifier
                    },
                ),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Type icon with online status color. Reuses the canonical
            // interface-type → icon mapping shared with announce cards
            // (see PeerCard.interfaceTypeIconData) so there's one source of truth.
            val typeLabel = getInterfaceTypeLabel(context, interfaceEntity.type)
            val iconData = interfaceTypeIconData(InterfaceType.fromName(interfaceEntity.type))
            Icon(
                imageVector = iconData?.imageVector ?: Icons.Default.SettingsInputAntenna,
                contentDescription = stringResource(R.string.iface_mgmt_card_type_desc, typeLabel),
                tint = statusColor,
                modifier = Modifier.size(32.dp),
            )

            Spacer(modifier = Modifier.width(16.dp))

            // Name, type, target
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = interfaceEntity.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = typeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val description = getInterfaceDescription(context, interfaceEntity)
                if (description.isNotEmpty()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Network-restriction indicator — only renders when the interface honours
                // the restriction (i.e. NotApplicable hides). The chip variant carries the
                // tone/icon decision; the rendering site stays branch-free here.
                if (restrictionView !is InterfaceRestrictionView.NotApplicable) {
                    Spacer(modifier = Modifier.height(4.dp))
                    InterfaceRestrictionChip(restrictionView)
                }
                // Error / permission prompt
                val needsPermission = !blePermissionsGranted && interfaceEntity.isBleInterface()
                if (needsPermission) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.iface_mgmt_ble_permission_required),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (onRequestPermissions != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            TextButton(
                                onClick = onRequestPermissions,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(stringResource(R.string.iface_grant), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                } else if (pairingRequired) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.rnode_pairing_required),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (onRepairPairing != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            TextButton(onClick = onRepairPairing) {
                                Text(stringResource(R.string.repair_rnode_pairing))
                            }
                        }
                    }
                } else if (interfaceEntity.enabled && errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = if (onErrorClick != null) Modifier.clickable(onClick = onErrorClick) else Modifier,
                    )
                }
            }

            // RNode battery in its own column, between the name/type block and the
            // status/toggle column. The row is center-vertical, so this adds no
            // vertical height. Rendered only when there's a live reading on a
            // connected RNode (see `battery`).
            battery?.let { percent ->
                Spacer(modifier = Modifier.width(16.dp))
                RNodeBatteryIndicator(
                    percent = percent,
                    fontSize = 14.sp,
                    textStyle = MaterialTheme.typography.labelMedium,
                )
                Spacer(modifier = Modifier.width(16.dp))
            }

            // Right column: status + peer count + toggle
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text =
                        when {
                            !interfaceEntity.enabled -> stringResource(R.string.iface_disabled)
                            online -> stringResource(R.string.iface_online)
                            isRestrictedDormant -> stringResource(R.string.interface_status_restricted)
                            else -> stringResource(R.string.iface_offline)
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color =
                        when {
                            !interfaceEntity.enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                            online -> Color(0xFF4CAF50)
                            // "Restricted" is informational, not error - the user configured this. Keep
                            // the muted tone instead of error-red so the card doesn't read as malfunctioning.
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        },
                )
                if (peerCount > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.iface_peer_count, peerCount, peerCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = interfaceEntity.enabled,
                    onCheckedChange = onToggle,
                    enabled = toggleEnabled,
                )
            }
        }
    }
}

/**
 * Compact card for a spawned sub-interface (AutoInterface peer, BLE peer, TCP client).
 * Indented to show hierarchy under the parent interface.
 */
@Composable
fun SpawnedPeerCard(info: network.columba.app.viewmodel.TransportInterfaceInfo) {
    val statusColor = if (info.isOnline) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)

    Card(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val iconData = interfaceTypeIconData(InterfaceType.fromName(info.type))
            Icon(
                imageVector = iconData?.imageVector ?: Icons.Default.CheckCircle,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(20.dp),
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = info.name,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Text(
                text = if (info.isOnline) stringResource(R.string.iface_online) else stringResource(R.string.iface_offline),
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
            )
        }
    }
}

/**
 * Top-level card for the RNS shared-instance host (`LocalServerInterface`), spawned at
 * runtime when hosting is enabled. It has no DB-configured [InterfaceEntity] row of its
 * own, so it is rendered here rather than via [InterfaceCard]. [clientCount] is the
 * number of apps currently connected to our instance (the spawned `LocalClientInterface`s).
 */
@Composable
fun SharedInstanceHostCard(
    host: network.columba.app.viewmodel.TransportInterfaceInfo,
    clientCount: Int,
) {
    val statusColor =
        if (host.isOnline) {
            Color(0xFF4CAF50)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        }
    val iconData = interfaceTypeIconData(InterfaceType.fromName(host.type))
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = iconData?.imageVector ?: Icons.Default.SettingsInputAntenna,
                contentDescription = stringResource(R.string.iface_shared_instance_host),
                tint = statusColor,
                modifier = Modifier.size(32.dp),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = host.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = pluralStringResource(R.plurals.iface_apps_connected, clientCount, clientCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (host.isOnline) stringResource(R.string.iface_online) else stringResource(R.string.iface_offline),
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
            )
        }
    }
}

@Composable
fun EmptyInterfacesView() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.iface_mgmt_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.iface_mgmt_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * DropdownMenu shown on long-press of an [InterfaceCard], offering Edit / Delete.
 * Anchored to the card via its parent Box; the caller controls [expanded].
 */
@Composable
fun InterfaceCardContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopyConfig: (() -> Unit)? = null,
    onShareConfig: (() -> Unit)? = null,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 3.dp,
    ) {
        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = null,
                )
            },
            text = { Text(stringResource(R.string.edit_interface)) },
            onClick = onEdit,
        )

        if (onCopyConfig != null) {
            DropdownMenuItem(
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                    )
                },
                text = { Text(stringResource(R.string.copy_interface_config)) },
                onClick = onCopyConfig,
            )
        }

        if (onShareConfig != null) {
            DropdownMenuItem(
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = null,
                    )
                },
                text = { Text(stringResource(R.string.share_interface_config)) },
                onClick = onShareConfig,
            )
        }

        HorizontalDivider()

        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.delete_interface),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            onClick = onDelete,
        )
    }
}

@Composable
fun DeleteConfirmationDialog(
    interfaceName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.iface_mgmt_delete_title)) },
        text = {
            Text(stringResource(R.string.iface_mgmt_delete_message, interfaceName))
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
            ) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
fun SuccessMessage(
    message: String,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) {
        delay(3000)
        onDismiss()
    }

    Card(
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
fun ErrorMessage(
    message: String,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) {
        delay(5000)
        onDismiss()
    }

    Card(
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
            ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
fun InfoMessage(
    message: String,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) {
        delay(3000)
        onDismiss()
    }

    Card(
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
            )
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/**
 * Blocking dialog shown while applying configuration changes.
 */
@Composable
fun ApplyChangesDialog() {
    ScrollableAlertDialog(
        onDismissRequest = { /* Cannot dismiss - blocking */ },
        icon = {
            CircularProgressIndicator(
                modifier = Modifier.size(48.dp),
            )
        },
        title = { Text(stringResource(R.string.iface_mgmt_applying_title)) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(R.string.iface_mgmt_applying_restarting),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.iface_mgmt_applying_seconds),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { /* No buttons - blocking */ },
    )
}

/**
 * Dialog shown when configuration apply fails.
 */
@Composable
fun ApplyErrorDialog(
    errorMessage: String,
    onDismiss: () -> Unit,
) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.Close,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.iface_mgmt_apply_failed_title)) },
        text = {
            Column {
                Text(stringResource(R.string.iface_mgmt_apply_failed_detail))
                Spacer(Modifier.height(8.dp))
                Text(
                    errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.iface_mgmt_apply_failed_saved),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.iface_ok))
            }
        },
    )
}

/**
 * Get user-friendly label for interface type.
 */
internal fun getInterfaceTypeLabel(context: Context, type: String): String =
    when (type) {
        "AutoInterface" -> context.getString(R.string.iface_cfg_type_auto)
        "TCPClient" -> context.getString(R.string.iface_cfg_type_tcp_client)
        "TCPServer" -> context.getString(R.string.iface_cfg_type_tcp_server)
        "RNode" -> context.getString(R.string.iface_type_rnode_lora)
        "UDP" -> context.getString(R.string.iface_type_udp)
        "AndroidBLE" -> context.getString(R.string.rnode_wizard_conn_bt_le)
        else -> type
    }

// TODO: Nice-to-have: Show connected peer count for TCP Server interfaces.
//       TCPServerInterface.clients returns len(spawned_interfaces).
//       Implementation requires: Python → IPC → ViewModel → UI layers.

/**
 * Format an IP address with port, using brackets for IPv6.
 */
internal fun formatAddressWithPort(
    context: Context,
    ip: String?,
    port: Int,
    isIpv6: Boolean,
): String =
    when {
        ip == null -> context.getString(R.string.iface_no_network, port)
        isIpv6 || ip.contains(":") -> "[$ip]:$port"
        else -> "$ip:$port"
    }

/**
 * Get the device's local IP address, preferring Yggdrasil if available.
 * Returns a pair of (ipAddress, isYggdrasil).
 */
@Suppress("NestedBlockDepth", "SwallowedException")
private fun getLocalIpAddress(): Pair<String?, Boolean> {
    var ipv4Address: String? = null
    var yggdrasilAddress: String? = null

    try {
        val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
        while (interfaces.hasMoreElements()) {
            val networkInterface = interfaces.nextElement()
            if (networkInterface.isLoopback || !networkInterface.isUp) continue
            val addresses = networkInterface.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address.isLoopbackAddress) continue

                if (address is java.net.Inet6Address) {
                    // Check for Yggdrasil address (200::/7 range - first byte is 0x02 or 0x03)
                    val bytes = address.address
                    if (bytes.size >= 1 && (bytes[0] == 0x02.toByte() || bytes[0] == 0x03.toByte())) {
                        yggdrasilAddress = address.hostAddress?.split("%")?.get(0) // Remove zone ID
                    }
                } else if (address is java.net.Inet4Address && ipv4Address == null) {
                    ipv4Address = address.hostAddress
                }
            }
        }
    } catch (e: Exception) {
        // Ignore errors
    }

    // Prefer Yggdrasil if available
    return if (yggdrasilAddress != null) {
        Pair(yggdrasilAddress, true)
    } else {
        Pair(ipv4Address, false)
    }
}

/**
 * Returns ONLY the per-type detail (host:port, connection method, etc.) that
 * goes on a line below the type label. Returns the empty string when there's
 * no useful detail beyond the type label itself — the caller drops the line
 * in that case to avoid visual repetition.
 */
@Suppress("CyclomaticComplexMethod") // flat when-per-type; splitting would scatter related JSON-parsing logic
private fun getInterfaceDescription(context: Context, interfaceEntity: InterfaceEntity): String {
    val json =
        try {
            org.json.JSONObject(interfaceEntity.configJson)
        } catch (_: Exception) {
            return ""
        }
    return when (interfaceEntity.type) {
        "AutoInterface" -> {
            val groupId = json.optString("group_id", "")
            val scope = json.optString("discovery_scope", "link")
            if (groupId.isNotBlank()) groupId else context.getString(R.string.iface_desc_scope, scope)
        }
        "TCPClient" -> {
            val host = json.optString("target_host", "")
            val port = json.optInt("target_port", 4242)
            if (host.isNotBlank()) "$host:$port" else ""
        }
        "TCPServer" -> {
            val listenPort = json.optInt("listen_port", 4242)
            val (localIp, isYggdrasil) = getLocalIpAddress()
            val addressDisplay = formatAddressWithPort(context, localIp, listenPort, isYggdrasil)
            if (isYggdrasil) {
                context.getString(R.string.iface_desc_tcp_server_yggdrasil, addressDisplay)
            } else {
                addressDisplay
            }
        }
        "RNode" -> {
            val connectionMode = json.optString("connection_mode", "classic")
            val deviceName = json.optString("target_device_name", "")
            val tcpHost = json.optString("tcp_host", "")
            val tcpPort = json.optInt("tcp_port", 7633)
            when (connectionMode) {
                "ble" ->
                    if (deviceName.isNotBlank()) {
                        context.getString(R.string.iface_desc_rnode_ble, deviceName)
                    } else {
                        context.getString(R.string.iface_desc_rnode_ble_bare)
                    }
                "classic" ->
                    if (deviceName.isNotBlank()) {
                        context.getString(R.string.iface_desc_rnode_bluetooth, deviceName)
                    } else {
                        context.getString(R.string.iface_desc_rnode_bluetooth_bare)
                    }
                "tcp" ->
                    if (tcpHost.isNotBlank()) {
                        context.getString(R.string.iface_desc_rnode_wifi, tcpHost, tcpPort)
                    } else {
                        context.getString(R.string.iface_desc_rnode_wifi_bare)
                    }
                "usb" -> context.getString(R.string.iface_desc_rnode_usb)
                else -> ""
            }
        }
        "UDP" -> {
            val listenIp = json.optString("listen_ip", "0.0.0.0")
            val listenPort = json.optInt("listen_port", 4242)
            "$listenIp:$listenPort"
        }
        "AndroidBLE" -> {
            val deviceName = json.optString("device_name", "")
            val maxConns = json.optInt("max_connections", 7)
            if (deviceName.isNotBlank()) {
                context.getString(R.string.iface_desc_ble_named, deviceName, maxConns)
            } else {
                context.getString(R.string.iface_desc_ble_max, maxConns)
            }
        }
        else -> ""
    }
}

/**
 * Dialog for selecting interface type when adding a new interface.
 */
@Composable
fun InterfaceTypeSelector(
    onTypeSelected: (String) -> Unit,
    onDismiss: () -> Unit,
    onPasteConfig: () -> Unit = {},
) {
    var advancedExpanded by remember { mutableStateOf(false) }
    val rotationAngle by animateFloatAsState(
        targetValue = if (advancedExpanded) 90f else 0f,
        animationSpec = tween(150),
        label = "rotation",
    )

    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.iface_mgmt_select_type)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InterfaceTypeOption(
                    title = stringResource(R.string.iface_cfg_type_auto),
                    description = stringResource(R.string.iface_mgmt_type_auto_desc),
                    onClick = { onTypeSelected("AutoInterface") },
                )
                InterfaceTypeOption(
                    title = stringResource(R.string.iface_cfg_type_tcp_client),
                    description = stringResource(R.string.iface_mgmt_type_tcp_client_desc),
                    onClick = { onTypeSelected("TCPClient") },
                )
                InterfaceTypeOption(
                    title = stringResource(R.string.rnode_wizard_conn_bt_le),
                    description = stringResource(R.string.iface_mgmt_type_ble_desc),
                    onClick = { onTypeSelected("AndroidBLE") },
                )
                InterfaceTypeOption(
                    title = stringResource(R.string.iface_type_rnode_lora),
                    description = stringResource(R.string.iface_mgmt_type_rnode_desc),
                    onClick = { onTypeSelected("RNode") },
                )

                InterfaceTypeOption(
                    title = stringResource(R.string.interface_paste_config),
                    description = stringResource(R.string.interface_paste_config_description),
                    onClick = onPasteConfig,
                    isHighlighted = true,
                )

                // Collapsible Advanced section
                Card(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { advancedExpanded = !advancedExpanded },
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                        ),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.iface_advanced),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = stringResource(if (advancedExpanded) R.string.collapsible_card_collapse else R.string.collapsible_card_expand),
                            modifier = Modifier.rotate(rotationAngle),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                AnimatedVisibility(
                    visible = advancedExpanded,
                    enter = expandVertically(animationSpec = tween(150)),
                    exit = shrinkVertically(animationSpec = tween(100)),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        InterfaceTypeOption(
                            title = stringResource(R.string.iface_cfg_type_tcp_server),
                            description = stringResource(R.string.iface_mgmt_type_tcp_server_desc),
                            onClick = { onTypeSelected("TCPServer") },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun InterfaceTypeOption(
    title: String,
    description: String,
    onClick: () -> Unit,
    isHighlighted: Boolean = false,
) {
    Card(
        onClick = onClick,
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (isHighlighted) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
            ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color =
                    if (isHighlighted) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (isHighlighted) {
                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    },
            )
        }
    }
}

/**
 * Dialog to show detailed interface error information.
 */
@Composable
fun InterfaceErrorDialog(
    interfaceName: String,
    errorMessage: String,
    onDismiss: () -> Unit,
) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.iface_mgmt_interface_issue)) },
        text = {
            Column {
                Text(
                    text = interfaceName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.iface_ok))
            }
        },
    )
}

/**
 * Summary card for discovered interfaces from RNS 1.1.x discovery.
 * Tappable to navigate to the discovered interfaces detail screen.
 */
@Composable
fun DiscoveredInterfacesSummaryCard(
    totalCount: Int,
    availableCount: Int,
    unknownCount: Int,
    staleCount: Int,
    isDiscoveryEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (isDiscoveryEnabled) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint =
                            if (isDiscoveryEnabled) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                    Text(
                        text = stringResource(R.string.iface_discovery_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color =
                            if (isDiscoveryEnabled) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                if (isDiscoveryEnabled) {
                    if (totalCount > 0) {
                        Text(
                            text = stringResource(R.string.iface_mgmt_discovery_found, totalCount),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        // Status breakdown
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (availableCount > 0) {
                                StatusBadge(
                                    count = availableCount,
                                    label = stringResource(R.string.iface_mgmt_badge_available),
                                    dotColor = MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (unknownCount > 0) {
                                StatusBadge(
                                    count = unknownCount,
                                    label = stringResource(R.string.iface_mgmt_badge_unknown),
                                    dotColor = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                            if (staleCount > 0) {
                                StatusBadge(
                                    count = staleCount,
                                    label = stringResource(R.string.iface_mgmt_badge_stale),
                                    dotColor = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.iface_mgmt_discovery_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.iface_mgmt_discovery_configure),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.iface_view_details),
                tint =
                    if (isDiscoveryEnabled) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}

/**
 * Small static (non-interactive) pill rendering the interface's network-restriction state.
 * Three flavours:
 *
 * - [InterfaceRestrictionView.Allowed]: subtle `surfaceVariant` info chip — restriction
 *   applies but the current transport matches, so the interface is active.
 * - [InterfaceRestrictionView.Blocked]: `tertiaryContainer` chip — the runtime filter
 *   has dropped this interface because the current transport excludes it. Tertiary
 *   (not error) because the user configured this; an error tone would mis-signal severity.
 * - [InterfaceRestrictionView.NoNetwork]: `surfaceVariant` chip — no default route, IP
 *   interfaces are inactive regardless of restriction. Same rationale as Blocked for
 *   not using error.
 */
@Composable
private fun InterfaceRestrictionChip(view: InterfaceRestrictionView) {
    when (view) {
        is InterfaceRestrictionView.NotApplicable -> Unit
        is InterfaceRestrictionView.Allowed -> {
            val (icon, labelRes) =
                when (view.restriction) {
                    NetworkRestriction.WIFI_ONLY -> Icons.Default.Wifi to R.string.interface_restriction_wifi_only
                    NetworkRestriction.CELLULAR_ONLY ->
                        Icons.Default.SignalCellularAlt to R.string.interface_restriction_cellular_only
                    NetworkRestriction.ANY -> return // Defensive — Allowed(ANY) shouldn't reach here.
                }
            RestrictionChip(
                icon = icon,
                labelRes = labelRes,
                container = MaterialTheme.colorScheme.surfaceVariant,
                content = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is InterfaceRestrictionView.Blocked -> {
            val (icon, labelRes) =
                when (view.restriction) {
                    NetworkRestriction.WIFI_ONLY ->
                        Icons.Default.WifiOff to R.string.interface_restriction_wifi_only_paused
                    NetworkRestriction.CELLULAR_ONLY ->
                        Icons.Default.SignalCellularOff to R.string.interface_restriction_cellular_only_paused
                    NetworkRestriction.ANY -> return // Defensive — Blocked(ANY) shouldn't reach here.
                }
            // tertiaryContainer (not errorContainer) — a transport-restricted pause is
            // not a malfunction, the user configured this. error tone would mis-signal severity.
            RestrictionChip(
                icon = icon,
                labelRes = labelRes,
                container = MaterialTheme.colorScheme.tertiaryContainer,
                content = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
        is InterfaceRestrictionView.NoNetwork -> {
            // Match the icon to the configured restriction so a Cellular-only interface
            // doesn't show a Wi-Fi-off glyph (which reads as a Wi-Fi problem rather than a
            // missing default route). The label stays "No network · paused" either way.
            val icon =
                when (view.restriction) {
                    NetworkRestriction.CELLULAR_ONLY -> Icons.Default.SignalCellularOff
                    NetworkRestriction.WIFI_ONLY, NetworkRestriction.ANY -> Icons.Default.WifiOff
                }
            RestrictionChip(
                icon = icon,
                labelRes = R.string.interface_restriction_no_network,
                container = MaterialTheme.colorScheme.surfaceVariant,
                content = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RestrictionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    labelRes: Int,
    container: Color,
    content: Color,
) {
    // A static, non-interactive pill — deliberately NOT an AssistChip. The indicator is
    // purely informational, so it must not appear as an actionable control in the
    // accessibility tree (a chip with a no-op onClick announces as clickable to TalkBack
    // while doing nothing). The label text is the accessible name; the leading icon is
    // decorative (null contentDescription) because the label already names the indicator —
    // giving it a description would make TalkBack announce the same thing twice.
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = container,
        contentColor = content,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * Small status badge showing count with colored dot.
 */
@Composable
private fun StatusBadge(
    count: Int,
    label: String,
    dotColor: androidx.compose.ui.graphics.Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            modifier = Modifier.size(8.dp),
            shape = RoundedCornerShape(50),
            color = dotColor,
        ) {}
        Text(
            text = "$count $label",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
        )
    }
}

/**
 * Put a portable Reticulum config snippet on the clipboard so it can be
 * pasted into another Columba install (or any RNS config file).
 */
private fun copyInterfaceConfig(
    context: Context,
    interfaceName: String,
    configText: String,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(
        ClipData.newPlainText(context.getString(R.string.interface_config_clip_label, interfaceName), configText),
    )
    Toast.makeText(context, context.getString(R.string.interface_config_copied), Toast.LENGTH_SHORT).show()
}

/** Share a portable config snippet through the system share sheet. */
private fun shareInterfaceConfig(
    context: Context,
    interfaceName: String,
    configText: String,
) {
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Reticulum interface: $interfaceName")
            putExtra(Intent.EXTRA_TEXT, configText)
        }
    val chooser = Intent.createChooser(intent, context.getString(R.string.share_interface_config))
    if (context !is Activity) {
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}
