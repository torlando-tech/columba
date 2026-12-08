package network.columba.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import network.columba.app.R
import network.columba.app.ui.components.NodeTypeBadge
import network.columba.app.ui.components.ProfileIcon
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.util.getInterfaceInfo
import network.columba.app.util.formatTimeSince
import network.columba.app.viewmodel.AnnounceStreamViewModel
import network.columba.app.viewmodel.NomadNetAutoIdentifyViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AnnounceDetailScreen(
    destinationHash: String,
    onBackClick: () -> Unit,
    onStartChat: (destinationHash: String, peerName: String) -> Unit,
    onViewAnnounce: (destinationHash: String) -> Unit,
    onBrowseNode: (destinationHash: String) -> Unit = {},
    viewModel: AnnounceStreamViewModel = hiltViewModel(),
    autoIdentifyViewModel: NomadNetAutoIdentifyViewModel = hiltViewModel(),
) {
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val autoIdentifyNodes by autoIdentifyViewModel.autoIdentifyNodes.collectAsState()

    // Observe specific announce reactively (not search in list)
    val announce by viewModel.getAnnounceFlow(destinationHash).collectAsState(initial = null)
    val interfaceSightingsFlow =
        remember(destinationHash, viewModel) {
            viewModel.getRecentInterfaceSightings(destinationHash)
        }
    val interfaceSightings by interfaceSightingsFlow.collectAsState(initial = emptyList())

    // Separately observe contact status for star button
    val isContact by viewModel.isContactFlow(destinationHash).collectAsState(initial = false)

    // Observe if this contact is the current relay
    val isMyRelay by viewModel.isMyRelayFlow(destinationHash).collectAsState(initial = false)

    // Observe if this node is already in the preferred (priority) relay list
    val isPreferredRelay by viewModel.isPreferredRelayFlow(destinationHash).collectAsState(initial = false)

    // Cross-linked announces (e.g., telephony <-> messaging for the same identity)
    val linkedAnnounces by viewModel.getLinkedAnnouncesFlow(destinationHash).collectAsState(initial = emptyList())

    // Dialog state for remove confirmation
    var showRemoveDialog by remember { mutableStateOf(false) }

    // Dialog state for relay unset confirmation
    var showUnsetRelayDialog by remember { mutableStateOf(false) }

    // Block dialog state
    var showBlockDialog by remember { mutableStateOf(false) }
    val isTransportEnabled by viewModel.isTransportEnabled.collectAsState(initial = false)

    // One-shot snackbar for the auto-identify toggle. [autoIdentifyToggleCount]
    // increments on each user toggle; the effect below skips the initial 0 and
    // reads [autoIdentifyToggleEnabled] at that moment.
    var autoIdentifyToggleCount by remember { mutableStateOf(0) }
    var autoIdentifyToggleEnabled by remember { mutableStateOf(false) }
    // Resolve the (constant) labels in composable context; the suspend
    // LaunchedEffect body cannot call stringResource itself.
    val autoIdentifyEnabledMsg = stringResource(R.string.nomadnet_auto_identify_enabled_snackbar)
    val autoIdentifyDisabledMsg = stringResource(R.string.nomadnet_auto_identify_disabled_snackbar)
    LaunchedEffect(autoIdentifyToggleCount) {
        if (autoIdentifyToggleCount == 0) return@LaunchedEffect
        snackbarHostState.showSnackbar(
            if (autoIdentifyToggleEnabled) autoIdentifyEnabledMsg else autoIdentifyDisabledMsg,
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.announce_node_details_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    // Favorite toggle button (show even if announce is null but is a contact)
                    if (announce != null || isContact) {
                        IconButton(
                            onClick = {
                                if (isContact) {
                                    // Show appropriate confirmation dialog when removing
                                    if (isMyRelay) {
                                        showUnsetRelayDialog = true
                                    } else {
                                        showRemoveDialog = true
                                    }
                                } else {
                                    // Add directly without confirmation
                                    viewModel.toggleContact(destinationHash)
                                }
                            },
                        ) {
                            Icon(
                                imageVector = if (isContact) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = if (isContact) stringResource(R.string.announce_remove_from_saved) else stringResource(R.string.announce_save_peer),
                                tint =
                                    if (isContact) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                            )
                        }
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
            )
        },
    ) { paddingValues ->
        if (announce == null) {
            // Show error state if announce not found
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.announce_node_not_found),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onBackClick) {
                        Text(stringResource(R.string.announce_go_back))
                    }
                }
            }
        } else {
            // Bind to local variable for smart-casting (delegated properties don't smart-cast)
            // Safe to use !! here because we're in the else block of announce == null check
            val announceNonNull = announce!!
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .verticalScroll(rememberScrollState())
                        // The outer bottom nav bar is visible on this screen, so
                        // clear its height (same 88.dp convention as other
                        // nav-visible screens) for the last card.
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Identicon header
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ProfileIcon(
                            iconName = announceNonNull.iconName,
                            foregroundColor = announceNonNull.iconForegroundColor,
                            backgroundColor = announceNonNull.iconBackgroundColor,
                            size = 96.dp,
                            fallbackHash = announceNonNull.publicKey,
                        )

                        Text(
                            text = announceNonNull.peerName,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        NodeTypeBadge(nodeType = announceNonNull.nodeType)
                    }
                }

                // Only show "Start Chat" button for LXMF delivery peers (not audio calls)
                if (announceNonNull.aspect == "lxmf.delivery") {
                    Button(
                        onClick = {
                            onStartChat(announceNonNull.destinationHash, announceNonNull.peerName)
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Chat,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.announce_start_chat),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Show "Set as My Relay" button for propagation nodes
                if (announceNonNull.nodeType == "PROPAGATION_NODE") {
                    Button(
                        onClick = {
                            viewModel.setAsMyRelay(announceNonNull.destinationHash)
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor =
                                    if (isMyRelay) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.secondary
                                    },
                            ),
                        enabled = !isMyRelay,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Hub,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isMyRelay) stringResource(R.string.announce_current_relay) else stringResource(R.string.announce_set_as_my_relay),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    // "Add to priority list" for relays: lets the user keep a node in the
                    // transport-aware preferred list without making it the active relay.
                    Button(
                        onClick = {
                            viewModel.addToPriorityList(announceNonNull.destinationHash, announceNonNull.peerName)
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor =
                                    if (isPreferredRelay) {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                            ),
                        enabled = !isPreferredRelay,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isPreferredRelay) stringResource(R.string.announce_in_priority_list) else stringResource(R.string.announce_add_to_priority_list),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Cross-link buttons: show when telephony and messaging destinations share an identity
                if (linkedAnnounces.isNotEmpty()) {
                    when (announceNonNull.aspect) {
                        "lxst.telephony" -> {
                            val linkedPeer = linkedAnnounces.firstOrNull { it.aspect == "lxmf.delivery" }
                            if (linkedPeer != null) {
                                Button(
                                    onClick = { onViewAnnounce(linkedPeer.destinationHash) },
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(56.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.tertiary,
                                        ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Chat,
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.announce_view_messaging_destination),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        "lxmf.delivery" -> {
                            val linkedPhone = linkedAnnounces.firstOrNull { it.aspect == "lxst.telephony" }
                            if (linkedPhone != null) {
                                Button(
                                    onClick = { onViewAnnounce(linkedPhone.destinationHash) },
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(56.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.tertiary,
                                        ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Call,
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.announce_view_telephony_destination),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }

                // Show "Browse Site" button for NomadNet content nodes
                if (announceNonNull.aspect == "nomadnetwork.node") {
                    Button(
                        onClick = {
                            onBrowseNode(announceNonNull.destinationHash)
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                            ),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Hub,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.announce_browse_site),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Auto-identify toggle for NomadNet content nodes. Lets the
                // user opt this site into "always identify" so services that
                // require identification keep working without a tap. The
                // switch reflects the same persisted set the browser dialog
                // uses, so the two surfaces stay in sync.
                if (announceNonNull.aspect == "nomadnetwork.node") {
                    AutoIdentifyCard(
                        enabled = destinationHash in autoIdentifyNodes,
                        onToggle = { newValue ->
                            autoIdentifyViewModel.setAutoIdentifyForNode(destinationHash, newValue)
                            autoIdentifyToggleEnabled = newValue
                            autoIdentifyToggleCount++
                        },
                    )
                }

                // Block button
                androidx.compose.material3.OutlinedButton(
                    onClick = { showBlockDialog = true },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors =
                        ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                ) {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.announce_block),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                // Information cards
                InfoCard(
                    icon = Icons.Default.Fingerprint,
                    title = stringResource(R.string.announce_destination_hash),
                    content = announceNonNull.destinationHash,
                    isMonospace = true,
                    onLongClick = {
                        clipboardManager.setText(AnnotatedString(announceNonNull.destinationHash))
                    },
                )

                InfoCard(
                    icon = Icons.Default.Router,
                    title = stringResource(R.string.announce_network_distance),
                    content = pluralStringResource(R.plurals.announce_hops_count, announceNonNull.hops, announceNonNull.hops),
                    subtitle =
                        when {
                            announceNonNull.hops <= 1 -> stringResource(R.string.announce_signal_excellent)
                            announceNonNull.hops <= 3 -> stringResource(R.string.announce_signal_good)
                            else -> stringResource(R.string.announce_signal_weak)
                        },
                )

                // Show transfer size limit for propagation nodes
                val transferLimit = announceNonNull.propagationTransferLimitKb
                if (announceNonNull.nodeType == "PROPAGATION_NODE" && transferLimit != null) {
                    InfoCard(
                        icon = Icons.Default.Storage,
                        title = stringResource(R.string.announce_transfer_size_limit),
                        content = formatSizeLimit(transferLimit),
                        subtitle = stringResource(R.string.announce_transfer_size_limit_sub),
                    )
                }

                // Show the current Reticulum-selected path separately from
                // the stable 30-day interface history used by list filters.
                // The Python layer now provides the full interface name including user-configured names
                // (e.g., "TCPInterface[Sideband Server/192.168.1.100:4965]")
                // getInterfaceInfo() extracts the friendly name from this string
                val currentInterfaceName =
                    announceNonNull.receivingInterface ?: announceNonNull.receivingInterfaceType
                currentInterfaceName?.let { interfaceName ->
                    val interfaceInfo = getInterfaceInfo(interfaceName)
                    InfoCard(
                        icon = interfaceInfo.icon,
                        title = stringResource(R.string.announce_current_path),
                        content = interfaceInfo.text,
                        subtitle = stringResource(R.string.announce_current_path_sub, interfaceInfo.subtitle),
                    )
                }

                if (interfaceSightings.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.announce_seen_via),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(
                        text = stringResource(R.string.announce_seen_via_sub),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    interfaceSightings.forEach { sighting ->
                        val rawInterface = sighting.receivingInterface ?: sighting.interfaceType.storageName
                        val interfaceInfo = getInterfaceInfo(rawInterface)
                        InfoCard(
                            icon = interfaceInfo.icon,
                            title = sighting.interfaceType.displayLabel,
                            content = interfaceInfo.text,
                            subtitle =
                                pluralStringResource(
                                    R.plurals.announce_sighting_subtitle,
                                    sighting.hops,
                                    formatTimeSince(context, sighting.lastSeenTimestamp),
                                    sighting.hops,
                                ),
                        )
                    }
                }

                // Show aspect information
                InfoCard(
                    icon = Icons.Default.Label,
                    title = stringResource(R.string.announce_destination_aspect),
                    content = announceNonNull.aspect ?: stringResource(R.string.announce_aspect_unknown),
                    subtitle =
                        when (announceNonNull.aspect) {
                            "lxmf.delivery" -> stringResource(R.string.announce_aspect_lxmf_delivery)
                            "lxst.telephony" -> stringResource(R.string.announce_aspect_lxst_telephony)
                            "lxmf.propagation" -> stringResource(R.string.announce_aspect_propagation)
                            "nomadnetwork.node" -> stringResource(R.string.announce_aspect_nomadnet)
                            null -> stringResource(R.string.announce_aspect_none)
                            else -> stringResource(R.string.announce_aspect_other)
                        },
                    isMonospace = true,
                )

                InfoCard(
                    icon = Icons.Default.AccessTime,
                    title = stringResource(R.string.announce_last_seen),
                    content = formatTimeSince(context, announceNonNull.lastSeenTimestamp),
                    subtitle = formatFullTimestamp(announceNonNull.lastSeenTimestamp),
                )

                // Display stamp cost for propagation nodes (with flexibility)
                if (announceNonNull.nodeType == "PROPAGATION_NODE") {
                    announceNonNull.stampCost?.let { cost ->
                        val flexText = announceNonNull.stampCostFlexibility?.let { " (\u00B1$it)" }.orEmpty()
                        InfoCard(
                            icon = Icons.Default.Lock,
                            title = stringResource(R.string.announce_stamp_cost),
                            content = "$cost$flexText",
                            subtitle = stringResource(R.string.announce_stamp_cost_sub),
                        )
                    }
                    announceNonNull.peeringCost?.let { cost ->
                        InfoCard(
                            icon = Icons.Default.Share,
                            title = stringResource(R.string.announce_peering_cost),
                            content = cost.toString(),
                            subtitle = stringResource(R.string.announce_peering_cost_sub),
                        )
                    }
                } else {
                    // Display stamp cost for regular peers
                    announceNonNull.stampCost?.let { cost ->
                        InfoCard(
                            icon = Icons.Default.Lock,
                            title = stringResource(R.string.announce_stamp_cost),
                            content = cost.toString(),
                            subtitle = stringResource(R.string.announce_stamp_cost_sub),
                        )
                    }
                }
            }
        }
    }

    // Show remove confirmation dialog
    if (showRemoveDialog) {
        RemoveContactConfirmationDialog(
            contactName = announce?.peerName ?: stringResource(R.string.announce_this_contact),
            onConfirm = {
                viewModel.toggleContact(destinationHash)
                showRemoveDialog = false
            },
            onDismiss = {
                showRemoveDialog = false
            },
        )
    }

    // Block user dialog
    if (showBlockDialog) {
        BlockUserDialog(
            peerName = announce?.peerName ?: stringResource(R.string.announce_this_peer),
            isTransportEnabled = isTransportEnabled,
            onConfirm = { deleteMessages, blackholeEnabled ->
                val ann = announce
                if (ann != null) {
                    viewModel.blockPeer(
                        destinationHash = ann.destinationHash,
                        peerName = ann.peerName,
                        publicKey = ann.publicKey,
                        blackholeEnabled = blackholeEnabled,
                    )
                }
                showBlockDialog = false
                onBackClick()
            },
            onDismiss = { showBlockDialog = false },
        )
    }

    // Show unset relay confirmation dialog
    if (showUnsetRelayDialog) {
        UnsetRelayConfirmationDialog(
            relayName = announce?.peerName ?: stringResource(R.string.announce_this_relay),
            onAutoSelect = {
                viewModel.unsetRelayAndDelete(destinationHash, autoSelectNew = true)
                showUnsetRelayDialog = false
            },
            onRemoveOnly = {
                viewModel.unsetRelayAndDelete(destinationHash, autoSelectNew = false)
                showUnsetRelayDialog = false
            },
            onDismiss = {
                showUnsetRelayDialog = false
            },
        )
    }
}

@Composable
private fun RemoveContactConfirmationDialog(
    contactName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.PersonRemove,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = {
            Text(stringResource(R.string.announce_remove_contact_title))
        },
        text = {
            Text(stringResource(R.string.announce_remove_contact_body, contactName))
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
            ) {
                Text(stringResource(R.string.announce_remove))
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
private fun UnsetRelayConfirmationDialog(
    relayName: String,
    onAutoSelect: () -> Unit,
    onRemoveOnly: () -> Unit,
    onDismiss: () -> Unit,
) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Filled.Hub,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
            )
        },
        title = {
            Text(stringResource(R.string.announce_unset_relay_title))
        },
        text = {
            Text(stringResource(R.string.announce_unset_relay_body, relayName))
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End,
            ) {
                TextButton(onClick = onAutoSelect) {
                    Text(stringResource(R.string.announce_remove_and_autoselect))
                }
                TextButton(onClick = onRemoveOnly) {
                    Text(stringResource(R.string.announce_remove_only))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}

/**
 * Interactive card for the per-node auto-identify toggle, styled to match
 * the [InfoCard] information cards on the Node Details screen. The switch
 * label and subtitle make the privacy consequence explicit rather than a
 * bare on/off.
 */
@Composable
private fun AutoIdentifyCard(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Icon, matching InfoCard's leading-icon treatment.
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Fingerprint,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }

            // Content
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.nomadnet_node_detail_auto_identify_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(R.string.nomadnet_node_detail_auto_identify_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InfoCard(
    icon: ImageVector,
    title: String,
    content: String,
    subtitle: String? = null,
    isMonospace: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(
                    if (onLongClick != null) {
                        Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = onLongClick,
                        )
                    } else {
                        Modifier
                    },
                ),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Icon
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }

            // Content
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )

                Text(
                    text = content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default,
                    fontWeight = FontWeight.Medium,
                )

                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun formatFullTimestamp(timestamp: Long): String {
    val date = java.util.Date(timestamp)
    val format = java.text.SimpleDateFormat("MMM dd, yyyy 'at' HH:mm:ss", java.util.Locale.getDefault())
    return format.format(date)
}

@Suppress("MagicNumber")
private fun formatSizeLimit(sizeKb: Int): String =
    when {
        sizeKb >= 1024 -> {
            val sizeMb = sizeKb / 1024.0
            if (sizeMb == sizeMb.toLong().toDouble()) {
                "${sizeMb.toLong()} MB"
            } else {
                "%.1f MB".format(sizeMb)
            }
        }
        else -> "$sizeKb KB"
    }
