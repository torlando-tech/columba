package network.columba.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import network.columba.app.data.repository.Announce
import kotlinx.coroutines.launch
import network.columba.app.ui.R
import network.columba.app.ui.components.PropagationNodeReorderList
import network.columba.app.ui.components.localizedHashErrorText
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.util.DestinationHashValidator
import network.columba.app.viewmodel.PropagationNodesUiState

/**
 * Dedicated M3 screen for managing the preferred propagation-node list (ticket 05).
 *
 * Centralizes all propagation-node selection: the ordered, transport-aware priority
 * list (drag to reorder, per-node transport chip, remove, set-active-now), the
 * currently-active relay, and the two add affordances (from live announces / by
 * destination hash). Reached from the "Message Delivery & Retrieval" settings card.
 *
 * The screen is a pure render of [state]; the transport
 * switcher, list, and active indicator are all derived from the policy writer that
 * ticket 03 wired, so this screen only *sets* intent — it never owns the relay.
 *
 * @param state The pure UI state emitted by [network.columba.app.viewmodel.PropagationNodesViewModel].
 * @param onBackClick Pop the nav back stack (return to Settings).
 * @param onLoadSavedRelayCandidates Loads the "Saved relays" add-tab candidates (one-shot).
 * @param onLoadTopCandidates Loads the "From announces" add-tab candidates (one-shot).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PropagationNodesScreen(
    state: PropagationNodesUiState,
    onBackClick: () -> Unit = {},
    onReorder: (orderedDestinationHashes: List<String>) -> Unit = {},
    onRestrictionChange: (destinationHash: String, networkRestriction: String) -> Unit = { _, _ -> },
    onRemove: (destinationHash: String) -> Unit = {},
    onSetActiveNow: (destinationHash: String) -> Unit = {},
    onImportCurrentRelay: () -> Unit = {},
    onAddFromAnnounce: (announce: Announce) -> Unit = {},
    onAddByHash: (destinationHash: String, nickname: String?) -> Unit = { _, _ -> },
    onLoadSavedRelayCandidates: suspend () -> List<Announce> = { emptyList() },
    onLoadTopCandidates: suspend () -> List<Announce> = { emptyList() },
) {
    var showAddDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.propagation_nodes_title)) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Filled.ArrowBack,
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
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                modifier = Modifier.testTag("prop_node_add_fab"),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.propagation_add_node),
                )
            }
        },
    ) { paddingValues ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ActiveRelayHeader(
                activeName = state.activeName,
                activeHash = state.activeHash,
            )

            if (state.list.isEmpty()) {
                EmptyPropagationsState(
                    canImportCurrent = state.canImportCurrent,
                    onImportCurrent = onImportCurrentRelay,
                )
            } else {
                // The list owns the remaining vertical space and scrolls, so lower rows
                // (and their actions) stay reachable once the list exceeds the screen.
                // The active-relay header above stays pinned (it is outside this scroll
                // region). Drag-to-reorder still works: the per-row pointerInput consumes
                // vertical motion once a drag is active, and the handle is small enough
                // that the surrounding scroll only engages for non-drag vertical drags.
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                ) {
                    PropagationNodeReorderList(
                        items = state.list,
                        onReorder = onReorder,
                        onRestrictionChange = onRestrictionChange,
                        onRemove = onRemove,
                        onSetActiveNow = onSetActiveNow,
                    )
                    // The add FAB floats over this list: reserve its clearance so the last row's
                    // actions come to rest above the button instead of under it.
                    Spacer(modifier = Modifier.height(fabClearance()))
                }
            }
        }
    }

    if (showAddDialog) {
        AddPropagationNodeDialog(
            existingHashes = state.list.map { it.destinationHash }.toSet(),
            onAddFromAnnounce = onAddFromAnnounce,
            onAddByHash = onAddByHash,
            onDismiss = {
                showAddDialog = false
            },
            scope = scope,
            loadSavedRelayCandidates = onLoadSavedRelayCandidates,
            loadTopCandidates = onLoadTopCandidates,
        )
    }
}

@Composable
private fun ActiveRelayHeader(
    activeName: String?,
    activeHash: String?,
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("prop_node_active_header"),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (activeHash != null) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Public,
                contentDescription = null,
                tint =
                    if (activeHash != null) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
            Column {
                Text(
                    text = stringResource(R.string.propagation_currently_active),
                    style = MaterialTheme.typography.labelMedium,
                    color =
                        if (activeHash != null) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                Text(
                    text = activeName ?: stringResource(R.string.propagation_none_auto_selecting),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("prop_node_active_name"),
                    color =
                        if (activeHash != null) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                if (activeHash != null) {
                    Text(
                        text = activeHash.take(12),
                        style = MaterialTheme.typography.bodySmall,
                        color =
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyPropagationsState(
    canImportCurrent: Boolean,
    onImportCurrent: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Public,
            contentDescription = null,
            modifier = Modifier.size(56.dp).testTag("prop_node_empty_icon"),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.propagation_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.propagation_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (canImportCurrent) {
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(
                onClick = onImportCurrent,
                modifier = Modifier.testTag("prop_node_import_current"),
            ) {
                Text(stringResource(R.string.propagation_import_current))
            }
        }
    }
}

@Composable
private fun AddPropagationNodeDialog(
    existingHashes: Set<String>,
    onAddFromAnnounce: (network.columba.app.data.repository.Announce) -> Unit,
    onAddByHash: (destinationHash: String, nickname: String?) -> Unit,
    onDismiss: () -> Unit,
    scope: kotlinx.coroutines.CoroutineScope,
    loadSavedRelayCandidates: suspend () -> List<Announce>,
    loadTopCandidates: suspend () -> List<Announce>,
) {
    var tab by remember { mutableStateOf(0) } // 0 = saved relays, 1 = announces, 2 = by hash
    var savedCandidates by remember { mutableStateOf<List<network.columba.app.data.repository.Announce>?>(null) }
    var candidates by remember { mutableStateOf<List<network.columba.app.data.repository.Announce>?>(null) }
    var hashInput by remember { mutableStateOf("") }
    var nicknameInput by remember { mutableStateOf("") }

    // Load candidates once on first show. Saved relays is the default tab (the user's own
    // starred relays), so load it eagerly; announces is loaded lazily when that tab is opened.
    remember {
        scope.launch {
            savedCandidates = loadSavedRelayCandidates()
        }
    }
    fun ensureAnnouncesLoaded() {
        if (candidates == null) {
            scope.launch { candidates = loadTopCandidates() }
        }
    }

    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.propagation_add_node)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                    ) {
                        Text(stringResource(R.string.propagation_tab_saved_relays))
                    }
                    SegmentedButton(
                        selected = tab == 1,
                        onClick = { tab = 1; ensureAnnouncesLoaded() },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                    ) {
                        Text(stringResource(R.string.propagation_tab_from_announces))
                    }
                    SegmentedButton(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                    ) {
                        Text(stringResource(R.string.propagation_tab_by_hash))
                    }
                }

                if (tab == 0) {
                    CandidateList(
                        list = savedCandidates,
                        emptyMessage = stringResource(R.string.propagation_no_saved_relays),
                        alreadyAdded = { hash -> hash in existingHashes },
                        onPick = { candidate ->
                            onAddFromAnnounce(candidate)
                            onDismiss()
                        },
                    )
                } else if (tab == 1) {
                    CandidateList(
                        list = candidates,
                        emptyMessage = stringResource(R.string.propagation_no_announces),
                        alreadyAdded = { hash -> hash in existingHashes },
                        onPick = { candidate ->
                            onAddFromAnnounce(candidate)
                            onDismiss()
                        },
                    )
                } else {
                    // Validate the destination hash with the same validator the rest of the
                    // app uses, and surface its error inline. The stored value is the
                    // normalized (lowercase) hash from the validator, so a mixed-case entry
                    // cannot create a contact that the relay-search path can't find, and a
                    // non-hex entry can never reach hexToByteArray() and kill the sync.
                    val hashValidation = DestinationHashValidator.validate(hashInput)
                    OutlinedTextField(
                        value = hashInput,
                        onValueChange = { hashInput = it },
                        label = { Text(stringResource(R.string.propagation_destination_hash_hex)) },
                        supportingText = {
                            Text(
                                text =
                                    if (hashValidation is DestinationHashValidator.ValidationResult.Error) {
                                        localizedHashErrorText(hashValidation.reason, hashValidation.args)
                                    } else {
                                        DestinationHashValidator.getCharacterCount(hashInput)
                                    },
                                color =
                                    if (hashValidation is DestinationHashValidator.ValidationResult.Error) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = nicknameInput,
                        onValueChange = { nicknameInput = it },
                        label = { Text(stringResource(R.string.propagation_nickname_optional)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            val byHash = tab == 2
            val validation = DestinationHashValidator.validate(hashInput)
            val isValid = validation is DestinationHashValidator.ValidationResult.Valid
            val canConfirm =
                if (byHash) {
                    isValid && validation.normalizedHash !in existingHashes
                } else {
                    false // announces add on row tap
                }
            TextButton(
                onClick = {
                    if (canConfirm) {
                        onAddByHash((validation as DestinationHashValidator.ValidationResult.Valid).normalizedHash, nicknameInput.trim().ifEmpty { null })
                        onDismiss()
                    }
                },
                enabled = canConfirm,
            ) {
                Text(stringResource(R.string.propagation_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * Renders a candidate list (shared by the "Saved relays" and "From announces" tabs). Shows a
 * spinner while [list] is null, [emptyMessage] when it is empty, otherwise one tappable row per
 * candidate; rows already in [existingHashes] are dimmed and non-interactive.
 */
@Composable
private fun CandidateList(
    list: List<network.columba.app.data.repository.Announce>?,
    emptyMessage: String,
    alreadyAdded: (String) -> Boolean,
    onPick: (network.columba.app.data.repository.Announce) -> Unit,
) {
    if (list == null) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.propagation_loading), style = MaterialTheme.typography.bodyMedium)
        }
    } else if (list.isEmpty()) {
        Text(
            emptyMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            list.forEach { candidate ->
                val added = alreadyAdded(candidate.destinationHash)
                Surface(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .testTag("prop_node_candidate_${candidate.destinationHash}")
                            .then(
                                if (added) {
                                    Modifier
                                } else {
                                    Modifier.clickable { onPick(candidate) }
                                },
                            ),
                    color =
                        if (added) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text =
                                    candidate.peerName.ifEmpty { candidate.destinationHash.take(12) },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text =
                                    pluralStringResource(R.plurals.propagation_candidate_hops, candidate.hops, candidate.destinationHash.take(8), candidate.hops),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        if (added) {
                            Text(
                                stringResource(R.string.propagation_added),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
