package network.columba.app.ui.screens

import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import network.columba.app.R
import network.columba.app.data.model.SignalQuality
import network.columba.app.ui.components.BluetoothPermissionController
import network.columba.app.ui.components.QrCodeImage
import network.columba.app.ui.components.ServiceRestartBanner
import network.columba.app.ui.components.rememberBluetoothPermissionController
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.util.rememberLifecycleTickerMillis
import network.columba.app.util.IdentityQrCodeUtils
import network.columba.app.viewmodel.BleConnectionsUiState
import network.columba.app.viewmodel.DebugInfo
import network.columba.app.viewmodel.DebugViewModel
import network.columba.app.viewmodel.InterfaceInfo
import network.columba.app.viewmodel.TestAnnounceResult
import network.columba.app.viewmodel.UiMessage
import network.columba.app.viewmodel.messageResource
import kotlinx.coroutines.launch

/**
 * Network Status Screen
 * Shows network monitoring information: BLE connections, interfaces, Reticulum status, test tools.
 * Identity features moved to MyIdentityScreen for clear separation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdentityScreen(
    onBackClick: () -> Unit = {},
    settingsViewModel: network.columba.app.viewmodel.SettingsViewModel,
    viewModel: DebugViewModel = hiltViewModel(),
    bleConnectionsViewModel: network.columba.app.viewmodel.BleConnectionsViewModel = hiltViewModel(),
    onNavigateToBleStatus: () -> Unit = {},
    onNavigateToInterfaceStats: (Long) -> Unit = {},
    onNavigateToInterfaceManagement: () -> Unit = {},
) {
    val context = LocalContext.current
    val debugInfo by viewModel.debugInfo.collectAsState()
    val networkStatus by viewModel.networkStatus.collectAsState()
    val testResult by viewModel.testAnnounceResult.collectAsState()
    val bleConnectionsState by bleConnectionsViewModel.uiState.collectAsState()
    val isRestarting by viewModel.isRestarting.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()

    // Keep this screen's data live while it is visible. The python backend never
    // emits debugInfoFlow (only the kotlin backend does), so this periodic refresh
    // is what keeps the interface online-state up to date on that flavor. This was
    // previously driven by the removed Reticulum Info card; lifting it here preserves
    // the same live behavior for the remaining cards.
    val refreshTick = rememberLifecycleTickerMillis(periodMs = 1_000L)
    LaunchedEffect(refreshTick) {
        viewModel.refreshDebugInfo()
    }

    // Bluetooth enable launcher
    val bluetoothEnableLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            // Bluetooth state will be updated automatically via flow
            Log.d("IdentityScreen", "Bluetooth enable result: ${result.resultCode}")
        }

    val btController: BluetoothPermissionController =
        rememberBluetoothPermissionController(
            onEnableRequested = { _ ->
                bleConnectionsViewModel.getEnableBluetoothIntent()?.let { intent ->
                    bluetoothEnableLauncher.launch(intent)
                }
            },
            onOpenSettingsRequested = { ctx ->
                val intent = bleConnectionsViewModel.getBluetoothSettingsIntent()
                ctx.startActivity(intent)
            },
        )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.identity_network_status)) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
            )
        },
    ) { paddingValues ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .consumeWindowInsets(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // BLE Connections Card
            BleConnectionsCard(
                uiState = bleConnectionsState,
                onViewDetails = onNavigateToBleStatus,
                onEnableBluetooth = btController.onEnableClick,
                onOpenBluetoothSettings = btController.onOpenSettingsClick,
                isSharedInstance = settingsState.isSharedInstance,
                sharedInstanceOnline = settingsState.sharedInstanceOnline,
            )

            // Status Card
            StatusCard(
                isLoading = debugInfo.isLoading,
                initialized = debugInfo.initialized,
                networkStatus = networkStatus,
                error = debugInfo.error,
            )

            // Service Control Card
            ServiceControlCard(
                onShutdown = { viewModel.shutdownService() },
                onRestart = { viewModel.restartService() },
                isSharedInstance = settingsState.isSharedInstance,
                sharedInstanceOnline = settingsState.sharedInstanceOnline,
            )

            if (isRestarting) {
                ServiceRestartBanner()
            }

            // Interfaces Card
            InterfacesCard(
                interfaces = debugInfo.interfaces,
                viewModel = viewModel,
                onNavigateToInterfaceStats = onNavigateToInterfaceStats,
                onNavigateToInterfaceManagement = onNavigateToInterfaceManagement,
            )

            // Test Actions Card
            TestActionsCard(
                onTestAnnounce = { viewModel.createTestAnnounce() },
                testResult = testResult,
                onClearResult = { viewModel.clearTestResult() },
            )

            // Bottom spacing for navigation bar (fixed height since M3 NavigationBar consumes the insets)
            Spacer(modifier = Modifier.height(100.dp))
        }
    }

    // (restart banner is shown inline in the Column above)
}

@Composable
fun StatusCard(
    isLoading: Boolean = false,
    initialized: Boolean,
    networkStatus: String,
    error: UiMessage?,
) {
    val context = LocalContext.current
    val isConnecting = networkStatus == "CONNECTING"

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    when {
                        isLoading || isConnecting -> MaterialTheme.colorScheme.tertiaryContainer
                        initialized && error == null -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.errorContainer
                    },
            ),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector =
                        when {
                            isLoading || isConnecting -> Icons.Default.Refresh
                            initialized && error == null -> Icons.Default.CheckCircle
                            else -> Icons.Default.Warning
                        },
                    contentDescription = null,
                    tint =
                        when {
                            isLoading || isConnecting -> MaterialTheme.colorScheme.onTertiaryContainer
                            initialized && error == null -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onErrorContainer
                        },
                )
                Text(
                    text = stringResource(R.string.identity_reticulum_status),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            Divider()

            InfoRow(
                label = stringResource(R.string.identity_initialized),
                value =
                    if (isLoading) {
                        stringResource(R.string.identity_loading)
                    } else if (initialized) {
                        stringResource(R.string.identity_yes)
                    } else {
                        stringResource(R.string.identity_no)
                    },
            )
            InfoRow(
                label = stringResource(R.string.identity_network_status),
                value =
                    if (isLoading) {
                        stringResource(R.string.identity_loading)
                    } else {
                        networkStatus.ifEmpty { stringResource(R.string.debug_network_status_unknown) }
                    },
            )

            if (isLoading || isConnecting) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = if (isLoading) stringResource(R.string.identity_fetching_service_status) else stringResource(R.string.identity_reconnecting_service),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }

            if (error != null) {
                Text(
                    text = stringResource(R.string.error_prefix, error.resolve(context)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
                                RoundedCornerShape(8.dp),
                            ).padding(8.dp),
                )
            }
        }
    }
}

@Composable
fun InterfacesCard(
    interfaces: List<InterfaceInfo>,
    viewModel: DebugViewModel? = null,
    onNavigateToInterfaceStats: (Long) -> Unit = {},
    onNavigateToInterfaceManagement: () -> Unit = {},
) {
    var selectedInterface by remember { mutableStateOf<InterfaceInfo?>(null) }
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.identity_network_interfaces_count, interfaces.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(
                    onClick = onNavigateToInterfaceManagement,
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = stringResource(R.string.identity_manage_interfaces),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Divider()

            if (interfaces.isEmpty()) {
                Text(
                    text = stringResource(R.string.identity_no_interfaces_configured),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                interfaces.forEach { iface ->
                    // RNode interfaces are clickable to navigate to stats screen.
                    // Use the canonical classifier so this captures every
                    // observed RNode variant (RNodeInterface,
                    // RNodeMultiInterface, ColumbaRNodeInterface, KISS-framed
                    // RNode, ...) — see `InterfaceType.fromName`.
                    val isRNode = network.columba.app.data.model.InterfaceType.fromName(iface.type) ==
                        network.columba.app.data.model.InterfaceType.RNODE
                    InterfaceRow(
                        iface = iface,
                        onClick =
                            when {
                                // RNode interfaces navigate to stats screen
                                isRNode && viewModel != null -> {
                                    {
                                        coroutineScope.launch {
                                            val interfaceId = viewModel.findInterfaceIdByName(iface.name)
                                            if (interfaceId != null) {
                                                onNavigateToInterfaceStats(interfaceId)
                                            }
                                        }
                                    }
                                }
                                // Offline/failed interfaces show error dialog
                                !iface.online || iface.error != null -> {
                                    { selectedInterface = iface }
                                }
                                else -> null
                            },
                        showChevron = isRNode,
                    )
                }
            }
        }
    }

    // Error dialog for offline/failed interfaces
    selectedInterface?.let { iface ->
        val hasFailed = iface.error != null

        ScrollableAlertDialog(
            onDismissRequest = { selectedInterface = null },
            icon = {
                Icon(
                    if (hasFailed) Icons.Default.Error else Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text(stringResource(if (hasFailed) R.string.identity_interface_failed else R.string.identity_interface_offline)) },
            text = {
                Column {
                    Text(
                        text = iface.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (hasFailed) {
                        Text(
                            text = stringResource(R.string.identity_interface_failed_to_start),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = iface.error ?: stringResource(R.string.identity_unknown_error),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.identity_interface_conflict),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.identity_interface_offline_desc),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.identity_interface_offline_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { selectedInterface = null }) {
                    Text(stringResource(R.string.identity_ok))
                }
            },
        )
    }
}

@Composable
fun InterfaceRow(
    iface: InterfaceInfo,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = false,
) {
    val hasFailed = iface.error != null

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    MaterialTheme.colorScheme.surfaceVariant,
                    RoundedCornerShape(8.dp),
                ).then(
                    if (onClick != null) {
                        Modifier.clickable(onClick = onClick)
                    } else {
                        Modifier
                    },
                ).padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = iface.type,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = iface.name,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector =
                    when {
                        iface.online -> Icons.Default.CheckCircle
                        hasFailed -> Icons.Default.Error
                        else -> Icons.Default.Warning
                    },
                contentDescription =
                    when {
                        iface.online -> stringResource(R.string.identity_iface_online)
                        hasFailed -> stringResource(R.string.identity_iface_failed_details)
                        else -> stringResource(R.string.identity_iface_offline_details)
                    },
                tint =
                    when {
                        iface.online -> MaterialTheme.colorScheme.primary
                        hasFailed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.tertiary
                    },
            )
            if (showChevron) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.identity_view_details),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun TestActionsCard(
    onTestAnnounce: () -> Unit,
    testResult: TestAnnounceResult?,
    onClearResult: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.identity_test_actions),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            Divider()

            Button(
                onClick = onTestAnnounce,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Send, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.identity_send_test_announce))
            }

            if (testResult != null) {
                if (testResult.success) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    stringResource(R.string.identity_test_announce_sent),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (testResult.hexHash != null) {
                                Text(
                                    stringResource(R.string.identity_test_announce_hash, testResult.hexHash),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            TextButton(onClick = onClearResult) {
                                Text(stringResource(R.string.identity_dismiss))
                            }
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    stringResource(R.string.identity_error_sending_announce),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (testResult.error != null) {
                                Text(
                                    testResult.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            TextButton(onClick = onClearResult) {
                                Text(stringResource(R.string.identity_dismiss))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun UserIdentityCard(
    displayName: String,
    identityHash: String?,
    destinationHash: String?,
    onClick: () -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            ),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text = stringResource(R.string.identity_qr_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Default.QrCode,
                    contentDescription = stringResource(R.string.identity_view_qr_code),
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }

            Divider()

            InfoRow(label = stringResource(R.string.identity_display_name), value = displayName)

            if (destinationHash != null) {
                InfoRow(
                    label = stringResource(R.string.identity_destination),
                    value =
                        IdentityQrCodeUtils.formatHashForDisplay(
                            hash = destinationHash.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),
                        ),
                    monospace = true,
                )
            }

            Text(
                text = stringResource(R.string.identity_tap_to_view_details),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun InfoRow(
    label: String,
    value: String,
    monospace: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun BleConnectionsCard(
    uiState: BleConnectionsUiState,
    onViewDetails: () -> Unit,
    onEnableBluetooth: () -> Unit = {},
    onOpenBluetoothSettings: () -> Unit = {},
    isSharedInstance: Boolean = false,
    sharedInstanceOnline: Boolean = true,
) {
    // BLE is only disabled when actively connected to shared instance
    // If shared instance went offline, Columba is using its own instance and BLE works
    val bleDisabled = isSharedInstance && sharedInstanceOnline

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.identity_ble_connections),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            Divider()

            if (bleDisabled) {
                Text(
                    text = stringResource(R.string.identity_ble_shared_disabled),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                when (uiState) {
                    is BleConnectionsUiState.Loading -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.identity_loading_connections),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    is BleConnectionsUiState.Success -> {
                        if (uiState.totalConnections == 0) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Bluetooth,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.identity_bluetooth_on),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.identity_no_active_ble_connections),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = onOpenBluetoothSettings,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.identity_bluetooth_settings))
                                }
                            }
                        } else {
                            // Summary stats
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .background(
                                            MaterialTheme.colorScheme.surfaceVariant,
                                            RoundedCornerShape(8.dp),
                                        ).padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = uiState.totalConnections.toString(),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = stringResource(R.string.identity_total),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = uiState.centralConnections.toString(),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = stringResource(R.string.identity_central),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = uiState.peripheralConnections.toString(),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = stringResource(R.string.identity_peripheral),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            // Signal quality indicator
                            val avgSignalQuality =
                                if (uiState.connections.isNotEmpty()) {
                                    val avgRssi =
                                        uiState.connections
                                            .map { it.rssi }
                                            .average()
                                            .toInt()
                                    when {
                                        avgRssi > -50 -> SignalQuality.EXCELLENT
                                        avgRssi > -70 -> SignalQuality.GOOD
                                        avgRssi > -85 -> SignalQuality.FAIR
                                        else -> SignalQuality.POOR
                                    }
                                } else {
                                    SignalQuality.GOOD
                                }

                            val (signalText, signalColor) =
                                when (avgSignalQuality) {
                                    SignalQuality.EXCELLENT ->
                                        stringResource(R.string.identity_signal_excellent) to MaterialTheme.colorScheme.primary
                                    SignalQuality.GOOD -> stringResource(R.string.identity_signal_good) to MaterialTheme.colorScheme.primary
                                    SignalQuality.FAIR -> stringResource(R.string.identity_signal_fair) to MaterialTheme.colorScheme.tertiary
                                    SignalQuality.POOR -> stringResource(R.string.identity_signal_poor) to MaterialTheme.colorScheme.error
                                }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = signalColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = signalText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = signalColor,
                                    )
                                }
                                TextButton(onClick = onViewDetails) {
                                    Text(stringResource(R.string.identity_view_details_caps))
                                    Icon(
                                        imageVector = Icons.Default.ArrowForward,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }

                    is BleConnectionsUiState.Error -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.error_prefix,
                                    uiState.detail ?: stringResource(uiState.reason.messageResource()),
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    is BleConnectionsUiState.PermissionsRequired -> {
                        Text(
                            text = stringResource(R.string.identity_ble_permissions_required),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is BleConnectionsUiState.BluetoothDisabled -> {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BluetoothDisabled,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.identity_bluetooth_off),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Button(
                                onClick = onEnableBluetooth,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Bluetooth,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.identity_turn_on))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full-screen dialog showing complete identity details and QR code.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdentityDetailsDialog(
    displayName: String,
    identityHash: String?,
    destinationHash: String?,
    qrCodeData: String?,
    onDismiss: () -> Unit,
    onShareClick: () -> Unit,
    onNavigateToQrScanner: () -> Unit = {},
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(R.string.identity_qr_title)) },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.identity_qr_close),
                                )
                            }
                        },
                        colors =
                            TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                    )
                },
            ) { paddingValues ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    // Display Name
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    // QR Code
                    if (qrCodeData != null) {
                        QrCodeImage(
                            data = qrCodeData,
                            size = 280.dp,
                        )

                        Text(
                            text = stringResource(R.string.identity_qr_scan_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // Action Buttons Row
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        // Share Button
                        Button(
                            onClick = onShareClick,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.identity_share))
                        }

                        // Scan QR Button
                        OutlinedButton(
                            onClick = onNavigateToQrScanner,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.QrCodeScanner,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.identity_scan))
                        }
                    }

                    Divider()

                    // Identity Hash
                    if (identityHash != null) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.identity_hash),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = identityHash,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboardManager.setText(AnnotatedString(identityHash))
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = stringResource(R.string.identity_copy),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Destination Hash
                    if (destinationHash != null) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.identity_destination_hash_lxmf),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = destinationHash,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboardManager.setText(AnnotatedString(destinationHash))
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = stringResource(R.string.identity_copy),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(32.dp))
                }
            }
        }
    }
}

/**
 * Service control card with shutdown and restart buttons.
 * Disabled when using a shared instance since Columba doesn't own the service.
 */
@Composable
private fun ServiceControlCard(
    onShutdown: () -> Unit,
    onRestart: () -> Unit,
    isSharedInstance: Boolean = false,
    sharedInstanceOnline: Boolean = true,
) {
    // Service control is only disabled when actively connected to shared instance
    // If shared instance went offline, Columba is using its own instance
    val controlDisabled = isSharedInstance && sharedInstanceOnline

    var showShutdownDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.List,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.identity_service_control),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (controlDisabled) {
                Text(
                    text = stringResource(R.string.identity_service_control_shared),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = stringResource(R.string.identity_service_control_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { showShutdownDialog = true },
                    modifier = Modifier.weight(1f),
                    enabled = !controlDisabled,
                ) {
                    Icon(Icons.Default.Close, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.identity_shutdown))
                }

                Button(
                    onClick = onRestart,
                    modifier = Modifier.weight(1f),
                    enabled = !controlDisabled,
                ) {
                    Icon(Icons.Default.Send, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.identity_restart))
                }
            }
        }
    }

    // Confirmation dialog
    if (showShutdownDialog) {
        ScrollableAlertDialog(
            onDismissRequest = { showShutdownDialog = false },
            title = { Text(stringResource(R.string.identity_shutdown_service_title)) },
            text = {
                Text(
                    stringResource(R.string.identity_shutdown_service_body),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showShutdownDialog = false
                        onShutdown()
                    },
                ) {
                    Text(stringResource(R.string.identity_shutdown))
                }
            },
            dismissButton = {
                TextButton(onClick = { showShutdownDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
