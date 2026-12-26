package network.columba.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import network.columba.app.data.repository.Announce
import network.columba.app.ui.R
import network.columba.app.ui.components.ProfileIcon
import network.columba.app.ui.components.SearchNoResultsState
import network.columba.app.util.formatTimeSince
import network.columba.app.viewmodel.NewMessageConnectedInterface
import network.columba.app.viewmodel.NewMessageHashKind
import network.columba.app.viewmodel.NewMessageQueryState
import network.columba.app.viewmodel.NewMessageUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewMessageScreen(
    uiState: NewMessageUiState,
    onBackClick: () -> Unit,
    onQueryChange: (String) -> Unit,
    onPeerSelected: (Announce) -> Unit,
    onSearchNetwork: (String) -> Unit,
    onScanQrClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.new_message_title),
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
                    IconButton(onClick = onScanQrClick) {
                        Icon(
                            imageVector = Icons.Default.QrCode2,
                            contentDescription = stringResource(R.string.chats_qr_code),
                        )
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
        val queryState = uiState.queryState
        val isNoMatches = queryState is NewMessageQueryState.NameMatches && queryState.announces.isEmpty()
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .then(if (isNoMatches) Modifier else Modifier.verticalScroll(rememberScrollState()))
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = uiState.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.new_message_field_placeholder)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.search_app_bar_clear_search),
                            )
                        }
                    }
                },
                singleLine = true,
            )

            if (queryState is NewMessageQueryState.Idle) {
                Text(
                    text = stringResource(R.string.new_message_field_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when (val state = queryState) {
                NewMessageQueryState.Idle -> Unit

                is NewMessageQueryState.NameMatches -> {
                    if (state.announces.isEmpty()) {
                        SearchNoResultsState(
                            titleRes = R.string.new_message_no_announces,
                            query = uiState.query,
                            onClearSearch = { onQueryChange("") },
                            modifier = Modifier.weight(1f),
                            footer = {
                                NewMessageReachabilityHelp(
                                    connectedInterfaces = uiState.connectedInterfaces,
                                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
                                )
                            },
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.new_message_announces_matches, state.announces.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.announces.forEach { announce ->
                                NewMessagePreviewRow(
                                    announce = announce,
                                    onClick = { onPeerSelected(announce) },
                                )
                            }
                        }
                    }
                }

                is NewMessageQueryState.HashResolved -> {
                    NewMessageResolvedCard(
                        kind = state.kind,
                        announce = state.announce,
                        onStartConversation = { onPeerSelected(state.announce) },
                    )
                }

                is NewMessageQueryState.HashNotFound -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(stringResource(R.string.new_message_not_found))
                            if (state.networkSearched) {
                                Text(
                                    text = stringResource(R.string.new_message_not_found_network),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = { onSearchNetwork(state.hash) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.new_message_search_network))
                            }
                        }
                    }
                    NewMessageReachabilityHelp(connectedInterfaces = uiState.connectedInterfaces)
                }

                NewMessageQueryState.NetworkRequesting -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.new_message_searching_network))
                    }
                }

                is NewMessageQueryState.NetworkRequestFailed -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(stringResource(R.string.new_message_network_failed))
                            state.message?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = { onSearchNetwork(state.hash) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.new_message_try_again))
                            }
                        }
                    }
                    NewMessageReachabilityHelp(connectedInterfaces = uiState.connectedInterfaces)
                }
            }
        }
    }
}

@Composable
private fun NewMessagePreviewRow(
    announce: Announce,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProfileIcon(
            iconName = announce.iconName,
            foregroundColor = announce.iconForegroundColor,
            backgroundColor = announce.iconBackgroundColor,
            size = 40.dp,
            fallbackHash = announce.publicKey,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = announce.peerName.ifBlank { announce.destinationHash.take(8) },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = announceSubtitle(announce),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun announceSubtitle(announce: Announce): String {
    val context = LocalContext.current
    val hash = announce.destinationHash.take(8)
    return if (announce.lastSeenTimestamp > 0L) {
        "$hash… · ${formatTimeSince(context, announce.lastSeenTimestamp)}"
    } else {
        "$hash…"
    }
}

@Composable
private fun NewMessageReachabilityHelp(
    connectedInterfaces: List<NewMessageConnectedInterface>?,
    modifier: Modifier = Modifier,
) {
    val connectedText =
        when {
            connectedInterfaces == null -> stringResource(R.string.new_message_connected_interfaces_unavailable)
            connectedInterfaces.isEmpty() -> stringResource(R.string.new_message_no_connected_interfaces)
            else -> {
                val labels = connectedInterfaces.map { "${it.name} (${it.type})" }.distinct()
                stringResource(R.string.new_message_connected_interfaces, labels.joinToString(", "))
            }
        }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.new_message_reachability_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = connectedText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NewMessageResolvedCard(
    kind: NewMessageHashKind,
    announce: Announce,
    onStartConversation: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Text(
                    text =
                        stringResource(
                            if (kind == NewMessageHashKind.IDENTITY_HASH) {
                                R.string.new_message_badge_identity
                            } else {
                                R.string.new_message_badge_destination
                            },
                        ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProfileIcon(
                    iconName = announce.iconName,
                    foregroundColor = announce.iconForegroundColor,
                    backgroundColor = announce.iconBackgroundColor,
                    size = 56.dp,
                    fallbackHash = announce.publicKey,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = announce.peerName.ifBlank { announce.destinationHash.take(8) },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = announceSubtitle(announce),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(onClick = onStartConversation, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.new_message_start_conversation))
            }
        }
    }
}
