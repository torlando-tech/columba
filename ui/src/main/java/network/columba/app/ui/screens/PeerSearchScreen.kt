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
import network.columba.app.viewmodel.PeerSearchConnectedInterface
import network.columba.app.viewmodel.PeerSearchHashKind
import network.columba.app.viewmodel.PeerSearchQueryState
import network.columba.app.viewmodel.PeerSearchUiState
import java.util.Locale

/**
 * Shared peer-search screen behind "New message" and "New call": a smart field
 * resolving names and 32-char hex hashes, with recents above it and a bounded
 * network search as the fallback. [recentsSlot] renders flow-specific recents
 * (empty by default); [onScanQrClick] is null when the flow has no QR action;
 * [onMatchSelected] intercepts name-match taps (the call flow confirms instead
 * of navigating); [onCallAnyway] adds the not-found card's call-anyway action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeerSearchScreen(
    uiState: PeerSearchUiState,
    strings: PeerSearchStrings,
    onBackClick: () -> Unit,
    onQueryChange: (String) -> Unit,
    onPeerSelected: (Announce) -> Unit,
    onSearchNetwork: (String) -> Unit,
    onScanQrClick: (() -> Unit)? = null,
    onMatchSelected: ((Announce) -> Unit)? = null,
    onCallAnyway: (() -> Unit)? = null,
    recentsSlot: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(strings.title),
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
                    onScanQrClick?.let { onScanQr ->
                        IconButton(onClick = onScanQr) {
                            Icon(
                                imageVector = Icons.Default.QrCode2,
                                contentDescription = stringResource(R.string.chats_qr_code),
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
        val queryState = uiState.queryState
        val isNoMatches = queryState is PeerSearchQueryState.NameMatches && queryState.announces.isEmpty()
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .then(if (isNoMatches) Modifier else Modifier.verticalScroll(rememberScrollState()))
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            recentsSlot()

            OutlinedTextField(
                value = uiState.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(strings.fieldPlaceholder)) },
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

            if (queryState is PeerSearchQueryState.Idle) {
                Text(
                    text = stringResource(strings.fieldHint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when (val state = queryState) {
                PeerSearchQueryState.Idle -> Unit

                is PeerSearchQueryState.NameMatches -> {
                    if (state.announces.isEmpty()) {
                        SearchNoResultsState(
                            titleRes = strings.noMatchesTitle,
                            query = uiState.query,
                            onClearSearch = { onQueryChange("") },
                            modifier = Modifier.weight(1f),
                            footer = {
                                PeerSearchReachabilityHelp(
                                    connectedInterfaces = uiState.connectedInterfaces,
                                    strings = strings,
                                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
                                )
                            },
                        )
                    } else {
                        Text(
                            text = stringResource(strings.matchesLabel, state.announces.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.announces.forEach { announce ->
                                PeerSearchPreviewRow(
                                    announce = announce,
                                    onClick = { onMatchSelected?.invoke(announce) ?: onPeerSelected(announce) },
                                )
                            }
                        }
                    }
                }

                is PeerSearchQueryState.HashResolved -> {
                    PeerSearchResolvedCard(
                        kind = state.kind,
                        announce = state.announce,
                        strings = strings,
                        onPrimaryAction = { onPeerSelected(state.announce) },
                    )
                }

                is PeerSearchQueryState.HashNotFound -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(stringResource(strings.notFoundTitle))
                            if (state.networkSearched) {
                                Text(
                                    text = stringResource(strings.notFoundAfterNetwork),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = { onSearchNetwork(state.hash) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(strings.searchNetwork))
                            }
                            val callAnywayLabel = strings.callAnyway
                            if (onCallAnyway != null && callAnywayLabel != null) {
                                OutlinedButton(
                                    onClick = onCallAnyway,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(callAnywayLabel))
                                }
                            }
                        }
                    }
                    PeerSearchReachabilityHelp(
                        connectedInterfaces = uiState.connectedInterfaces,
                        strings = strings,
                    )
                }

                PeerSearchQueryState.NetworkRequesting -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(strings.searchingNetwork))
                    }
                }

                is PeerSearchQueryState.NetworkRequestFailed -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(stringResource(strings.networkFailedTitle))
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
                                Text(stringResource(strings.tryAgain))
                            }
                        }
                    }
                    PeerSearchReachabilityHelp(
                        connectedInterfaces = uiState.connectedInterfaces,
                        strings = strings,
                    )
                }
            }
        }
    }
}

@Composable
private fun PeerSearchPreviewRow(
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
private fun PeerSearchReachabilityHelp(
    connectedInterfaces: List<PeerSearchConnectedInterface>?,
    strings: PeerSearchStrings,
    modifier: Modifier = Modifier,
) {
    val connectedText =
        when {
            connectedInterfaces == null -> stringResource(strings.connectedInterfacesUnavailable)
            connectedInterfaces.isEmpty() -> stringResource(strings.noConnectedInterfaces)
            else -> {
                val labels = connectedInterfaces.map { "${it.name} (${it.type})" }.distinct()
                stringResource(strings.connectedInterfaces, labels.joinToString(", "))
            }
        }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(strings.reachabilityHelp),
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
private fun PeerSearchResolvedCard(
    kind: PeerSearchHashKind,
    announce: Announce,
    strings: PeerSearchStrings,
    onPrimaryAction: () -> Unit,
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
                            if (kind == PeerSearchHashKind.IDENTITY_HASH) {
                                strings.badgeIdentity
                            } else {
                                strings.badgeDestination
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
                        text = resolvedPeerName(announce, strings),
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
            Button(onClick = onPrimaryAction, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(strings.primaryAction))
            }
        }
    }
}

@Composable
private fun resolvedPeerName(
    announce: Announce,
    strings: PeerSearchStrings,
): String {
    if (announce.peerName.isNotBlank()) return announce.peerName
    val excerpt = announce.destinationHash.take(8)
    val fallbackFormat = strings.peerNameFallback ?: return excerpt
    return stringResource(fallbackFormat, excerpt.uppercase(Locale.ROOT))
}
