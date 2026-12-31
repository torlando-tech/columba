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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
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
 * resolving names and 32-char hex hashes, with flow-specific recents below it
 * (hidden while the field has a query) and a bounded network search as the
 * fallback. [recentsSlot] renders the recents (empty by default);
 * [onScanQrClick] is null when the flow has no QR action;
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
    messageActions: MessageSearchActions? = null,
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

            // Recents sit below the field and vanish once the query is non-empty,
            // so typing reveals results without the redial list competing.
            if (uiState.query.isEmpty()) {
                messageActions?.let { MessageEntryActions(it, onScanQrClick) }
                recentsSlot()
            }

            when (val state = queryState) {
                PeerSearchQueryState.Idle -> Unit

                is PeerSearchQueryState.NameMatches -> {
                    if (state.announces.isEmpty()) {
                        SearchNoResultsState(
                            titleRes =
                                if (messageActions != null && looksLikeAddress(uiState.query)) {
                                    R.string.new_message_invalid_address
                                } else {
                                    strings.noMatchesTitle
                                },
                            query = uiState.query,
                            onClearSearch = { onQueryChange("") },
                            modifier = Modifier.weight(1f),
                            footer = {
                                PeerSearchReachabilityHelp(
                                    connectedInterfaces = uiState.connectedInterfaces,
                                    onConnections = messageActions?.onConnections,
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
                                    onClick = {
                                        when {
                                            onMatchSelected != null -> onMatchSelected(announce)
                                            messageActions != null -> onQueryChange(announce.destinationHash)
                                            else -> onPeerSelected(announce)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                is PeerSearchQueryState.HashResolved -> {
                    PeerSearchResolvedCard(
                        kind = state.kind,
                        announce = state.announce,
                        identityHash = state.identityHash,
                        lxmfAnnounce = state.lxmfAnnounce,
                        strings = strings,
                        confirmAddress = messageActions != null,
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
                                    text = stringResource(if (state.timedOut) R.string.new_message_timeout else strings.notFoundAfterNetwork),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = { onSearchNetwork(state.hash) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(if (messageActions != null && state.networkSearched) strings.tryAgain else strings.searchNetwork))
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
                        onConnections = messageActions?.onConnections,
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
                            Text(stringResource(if (state.timedOut) R.string.new_message_timeout else strings.networkFailedTitle))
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
                        onConnections = messageActions?.onConnections,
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
    PeerSearchResultRow(
        iconName = announce.iconName,
        iconForegroundColor = announce.iconForegroundColor,
        iconBackgroundColor = announce.iconBackgroundColor,
        fallbackHash = announce.publicKey,
        title = announce.peerName.ifBlank { announce.destinationHash.take(8) },
        subtitle = announceSubtitle(announce),
        onClick = onClick,
    )
}

/**
 * Result-styled row shared by peer-search matches and the New Call recents:
 * an identicon-backed avatar, a one-line name, an optional hash/time subtitle
 * and a trailing chevron, so both lists read alike.
 */
@Composable
internal fun PeerSearchResultRow(
    iconName: String?,
    iconForegroundColor: String?,
    iconBackgroundColor: String?,
    fallbackHash: ByteArray,
    title: String,
    subtitle: String?,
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
            iconName = iconName,
            foregroundColor = iconForegroundColor,
            backgroundColor = iconBackgroundColor,
            size = 40.dp,
            fallbackHash = fallbackHash,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun announceSubtitle(
    announce: Announce,
    hashOverride: String? = null,
): String {
    val context = LocalContext.current
    val hash = (hashOverride ?: announce.destinationHash).take(8)
    return if (announce.lastSeenTimestamp > 0L) {
        "$hash… · ${formatTimeSince(context, announce.lastSeenTimestamp)}"
    } else {
        "$hash…"
    }
}

@Composable
private fun PeerSearchReachabilityHelp(
    connectedInterfaces: List<PeerSearchConnectedInterface>?,
    onConnections: (() -> Unit)? = null,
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
        if (onConnections != null) {
            TextButton(onClick = onConnections) { Text(stringResource(R.string.new_message_check_connections)) }
        }
    }
}

@Composable
private fun PeerSearchResolvedCard(
    kind: PeerSearchHashKind,
    announce: Announce,
    identityHash: String?,
    lxmfAnnounce: Announce?,
    strings: PeerSearchStrings,
    confirmAddress: Boolean,
    onPrimaryAction: () -> Unit,
) {
    val isIdentity = kind == PeerSearchHashKind.IDENTITY_HASH
    // Identity cards present the identity's LXMF announce — peer icons and display names are
    // usually announced there — falling back to the resolved announce's own icon triple.
    val iconSource =
        lxmfAnnounce
            ?.takeIf { it.iconName != null && it.iconForegroundColor != null && it.iconBackgroundColor != null }
            ?: announce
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
                    iconName = iconSource.iconName,
                    foregroundColor = iconSource.iconForegroundColor,
                    backgroundColor = iconSource.iconBackgroundColor,
                    size = 56.dp,
                    fallbackHash =
                        if (isIdentity && identityHash != null) {
                            identityHash.callHistoryIdenticonBytes()
                        } else {
                            announce.publicKey
                        },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resolvedPeerName(lxmfAnnounce ?: announce, announce, identityHash, strings),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = announceSubtitle(announce, hashOverride = if (isIdentity) identityHash else null),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (confirmAddress) {
                Text(stringResource(R.string.new_message_verify_address), style = MaterialTheme.typography.bodyMedium)
                SelectionContainer {
                    Text(announce.destinationHash, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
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
    presentation: Announce,
    announce: Announce,
    identityHash: String?,
    strings: PeerSearchStrings,
): String {
    // Name priority: the LXMF representative first, then the resolved announce, then a hash
    // excerpt — the identity hash for identity cards, so the card matches its badge and query.
    val named = presentation.peerName.ifBlank { announce.peerName }
    if (named.isNotBlank()) return named
    val excerpt = (identityHash ?: announce.destinationHash).take(8)
    val fallbackFormat = strings.peerNameFallback
    return if (fallbackFormat != null) {
        stringResource(fallbackFormat, excerpt.uppercase(Locale.ROOT))
    } else {
        excerpt
    }
}

private fun looksLikeAddress(query: String): Boolean {
    val compact = query.trim().replace(" ", "")
    return compact.length >= 16 && compact.count { it.digitToIntOrNull(16) != null } >= compact.length - 2
}

@Composable
private fun MessageEntryActions(
    actions: MessageSearchActions,
    onScan: (() -> Unit)?,
) {
    Text(stringResource(R.string.new_message_ways), style = MaterialTheme.typography.labelLarge)
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 2.dp) {
        Column {
            if (onScan != null) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.first_chat_scan_qr)) },
                    leadingContent = { Icon(Icons.Default.QrCode2, null) },
                    modifier = Modifier.clickable(onClick = onScan),
                )
            }
            actions.onShare?.let { share ->
                ListItem(
                    headlineContent = { Text(stringResource(R.string.first_chat_share_address)) },
                    leadingContent = { Icon(Icons.Default.Share, null) },
                    modifier = Modifier.clickable(onClick = share),
                )
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.contacts_tab_my_contacts_title)) },
                leadingContent = { Icon(Icons.Default.Contacts, null) },
                modifier = Modifier.clickable(onClick = actions.onContacts),
            )
        }
    }
}
