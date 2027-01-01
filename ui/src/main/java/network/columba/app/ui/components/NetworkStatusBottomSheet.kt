package network.columba.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import network.columba.app.data.model.InterfaceType
import network.columba.app.service.SyncProgress
import network.columba.app.ui.R
import network.columba.app.viewmodel.InterfaceManagementState
import network.columba.app.viewmodel.NetworkReadiness
import network.columba.app.viewmodel.NetworkStatusUiState
import network.columba.app.viewmodel.OfflineMessagesStatus
import network.columba.app.viewmodel.RelayFailure
import network.columba.app.viewmodel.RelaySelection
import network.columba.app.viewmodel.TransportInterfaceInfo
import network.columba.app.viewmodel.isDisconnectedTcpClient

/**
 * Read-only network status sheet. The caller owns all refresh and navigation actions; this
 * composable only projects the supplied state into localized, user-facing rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkStatusBottomSheet(
    state: NetworkStatusUiState,
    interfaceState: InterfaceManagementState,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onCheckNow: () -> Unit = {},
    onManageInterfaces: () -> Unit = {},
    onManageRelays: () -> Unit = {},
    onConnectionDiagnostics: () -> Unit = {},
    manageInterfacesEnabled: Boolean = true,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = { WindowInsets(0) },
        modifier = Modifier.systemBarsPadding(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.network_status_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.network_status_close),
                    )
                }
            }

            val readiness = readinessText(state.readiness)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = readiness.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = readiness.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val relayName = state.relayName?.takeIf { it.isNotBlank() }
            val relaySelection = relaySelectionText(state.relaySelection)
            if (relayName != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.network_status_relay_named, relayName),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = relaySelection,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = relaySelection,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when (val progress = state.syncProgress) {
                is SyncProgress.InProgress -> {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.network_status_sync_in_progress),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val fraction = progress.progress.coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.network_status_sync_percent,
                                (fraction * 100).toInt(),
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SyncProgress.Starting -> {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.network_status_sync_in_progress),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> Unit
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            Text(
                text = stringResource(R.string.network_status_connections),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )

            // A snapshot from an older service state is not current connection evidence. Keep
            // configured rows visible, but do not turn those snapshots into online/offline claims.
            val liveStatusAvailable =
                state.readiness == NetworkReadiness.READY && !interfaceState.isLoading
            if (interfaceState.isLoading) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.network_status_connections_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (interfaceState.interfaces.isEmpty() && interfaceState.transportInterfaces.isEmpty()) {
                if (!interfaceState.isLoading) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.network_status_connections_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                interfaceState.interfaces.forEach { entity ->
                    val live =
                        interfaceState.transportInterfaces.firstOrNull {
                            it.name == entity.name
                        }
                    val online = live?.isOnline ?: interfaceState.interfaceOnlineStatus[entity.name]
                    val peerCount =
                        interfaceState.transportInterfaces.count {
                            it.parentName == entity.name
                        }
                    NetworkStatusConnectionRow(
                        name = entity.name,
                        type = entity.type,
                        enabled = entity.enabled,
                        online = online,
                        live = live,
                        peerCount = peerCount,
                        liveStatusAvailable = liveStatusAvailable,
                    )
                }

                // AutoInterface, BLE and shared-instance transports can create rows which have no
                // database entity. Include those rows too, rather than hiding live transport state.
                interfaceState.transportInterfaces.forEach { info ->
                    val configured =
                        interfaceState.interfaces.any {
                            it.name == info.name
                        }
                    if (!configured) {
                        val peerCount =
                            interfaceState.transportInterfaces.count {
                                it.parentName == info.name
                            }
                        NetworkStatusConnectionRow(
                            name = info.name,
                            type = info.type,
                            enabled = true,
                            online = info.isOnline,
                            live = info,
                            peerCount = peerCount,
                            liveStatusAvailable = liveStatusAvailable,
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            val offlineMessages = offlineMessageText(state)
            NetworkStatusDetailRow(
                label = stringResource(R.string.network_status_offline_messages),
                value = offlineMessages.title,
                detail = offlineMessages.detail,
                onClick = onManageRelays,
            )
            if (state.hasFailureWithCooldown() && state.autoRetrieveEnabled == true) {
                NetworkStatusDetailRow(
                    label = stringResource(R.string.network_status_offline_cooldown),
                    value = stringResource(R.string.network_status_offline_cooldown_detail),
                )
            }
            NetworkStatusDetailRow(
                label = stringResource(R.string.network_status_auto_retrieval),
                value = settingValue(state.autoRetrieveEnabled),
                detail = intervalText(state.retrievalIntervalSeconds),
            )
            NetworkStatusDetailRow(
                label = stringResource(R.string.network_status_auto_select),
                value = settingValue(state.autoSelectEnabled),
            )
            state.lastAttemptAtMs?.let { timestamp ->
                NetworkStatusDetailRow(
                    label = stringResource(R.string.network_status_last_attempt),
                    value = formatTimestamp(timestamp),
                )
            }
            state.lastConfirmedAtMs?.let { timestamp ->
                NetworkStatusDetailRow(
                    label = stringResource(R.string.network_status_last_confirmed),
                    value = formatTimestamp(timestamp),
                )
            }
            state.nextCheckAtMs?.takeIf {
                state.status != OfflineMessagesStatus.CHECKING && state.autoRetrieveEnabled == true
            }?.let { timestamp ->
                NetworkStatusDetailRow(
                    label = stringResource(R.string.network_status_next_check),
                    value = formatTimestamp(timestamp),
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            Button(
                onClick = onCheckNow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.network_status_check_now))
            }
            TextButton(
                onClick = onManageInterfaces,
                modifier = Modifier.fillMaxWidth(),
                enabled = manageInterfacesEnabled,
            ) {
                Text(text = stringResource(R.string.network_status_manage_connections))
            }
            if (!manageInterfacesEnabled) {
                Text(
                    text = stringResource(R.string.settings_network_interfaces_shared_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onManageRelays,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.network_status_manage_relays))
            }
            TextButton(
                onClick = onConnectionDiagnostics,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.network_status_connection_diagnostics))
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun NetworkStatusConnectionRow(
    name: String,
    type: String,
    enabled: Boolean,
    online: Boolean?,
    live: TransportInterfaceInfo?,
    peerCount: Int,
    liveStatusAvailable: Boolean,
) {
    val isTcp = type.contains("TCP", ignoreCase = true)
    val isListening =
        type.contains("SERVER", ignoreCase = true) ||
            type.contains("LISTEN", ignoreCase = true) ||
            live?.statusReason?.contains("listen", ignoreCase = true) == true
    val hasActivity = live != null && (live.rxBytes > 0 || live.txBytes > 0)
    val status =
        when {
            !enabled -> ConnectionStatus.DISABLED
            !liveStatusAvailable || online == null -> ConnectionStatus.UNKNOWN
            online == true && live != null && isListening && peerCount == 0 && !hasActivity ->
                ConnectionStatus.LISTENING
            online == true && live != null &&
                isDisconnectedTcpClient(InterfaceType.fromName(type), live.canSend) ->
                ConnectionStatus.DISCONNECTED
            online == true && live != null && (peerCount > 0 || hasActivity) ->
                ConnectionStatus.CONNECTED
            online == true -> ConnectionStatus.ONLINE
            isTcp -> ConnectionStatus.DISCONNECTED
            else -> ConnectionStatus.OFFLINE
        }
    val showLiveDetails = enabled && liveStatusAvailable && online != null
    val statusColor =
        if (
            status == ConnectionStatus.ONLINE ||
            status == ConnectionStatus.CONNECTED ||
            status == ConnectionStatus.LISTENING
        ) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

    ListItem(
        headlineContent = {
            Text(text = name, style = MaterialTheme.typography.titleSmall)
        },
        supportingContent = {
            Column {
                Text(
                    text = connectionStatusLabel(status),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = statusColor,
                )
                if (type.isNotBlank()) {
                    Text(
                        text = type,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (showLiveDetails) {
                    live?.statusReason?.takeIf { it.isNotBlank() }?.let { reason ->
                        Text(
                            text = reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when {
                        peerCount > 0 ->
                            Text(
                                text =
                                    pluralStringResource(
                                        R.plurals.network_status_peers_reported,
                                        peerCount,
                                        peerCount,
                                    ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        live == null ->
                            Text(
                                text = stringResource(R.string.network_status_activity_unavailable),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        !hasActivity && status != ConnectionStatus.LISTENING ->
                            Text(
                                text = stringResource(R.string.network_status_no_activity),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                    }
                }
            }
        },
        colors =
            ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
    )
}

@Composable
private fun NetworkStatusDetailRow(
    label: String,
    value: String,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = {
            Text(text = label, style = MaterialTheme.typography.titleSmall)
        },
        supportingContent = {
            Column {
                Text(text = value, style = MaterialTheme.typography.bodyMedium)
                if (detail != null) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        colors =
            ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        modifier =
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = 2.dp),
    )
}

@Composable
private fun readinessText(readiness: NetworkReadiness): StatusText =
    when (readiness) {
        NetworkReadiness.UNKNOWN ->
            StatusText(
                stringResource(R.string.network_status_readiness_unknown),
                stringResource(R.string.network_status_readiness_unknown_detail),
            )
        NetworkReadiness.INITIALIZING ->
            StatusText(
                stringResource(R.string.network_status_readiness_initializing),
                stringResource(R.string.network_status_readiness_initializing_detail),
            )
        NetworkReadiness.CONNECTING ->
            StatusText(
                stringResource(R.string.network_status_readiness_connecting),
                stringResource(R.string.network_status_readiness_connecting_detail),
            )
        NetworkReadiness.READY ->
            StatusText(
                stringResource(R.string.network_status_readiness_ready),
                stringResource(R.string.network_status_readiness_ready_detail),
            )
        NetworkReadiness.ERROR ->
            StatusText(
                stringResource(R.string.network_status_readiness_error),
                stringResource(R.string.network_status_readiness_error_detail),
            )
        NetworkReadiness.SHUTDOWN ->
            StatusText(
                stringResource(R.string.network_status_readiness_shutdown),
                stringResource(R.string.network_status_readiness_shutdown_detail),
            )
    }

private fun NetworkStatusUiState.hasFailureWithCooldown(): Boolean =
    coolingDown &&
        failure != RelayFailure.NONE &&
        (status == OfflineMessagesStatus.FAILURE || status == OfflineMessagesStatus.COOLDOWN)

@Composable
private fun offlineMessageText(state: NetworkStatusUiState): StatusText {
    if (state.hasFailureWithCooldown()) return failureText(state.failure)
    val effectiveStatus =
        when {
            state.status == OfflineMessagesStatus.CHECKING -> OfflineMessagesStatus.CHECKING
            state.status == OfflineMessagesStatus.DISABLED -> OfflineMessagesStatus.DISABLED
            state.status == OfflineMessagesStatus.FAILURE -> OfflineMessagesStatus.FAILURE
            state.coolingDown && state.autoRetrieveEnabled == false -> OfflineMessagesStatus.DISABLED
            state.coolingDown -> OfflineMessagesStatus.COOLDOWN
            state.status == OfflineMessagesStatus.UNKNOWN && state.autoRetrieveEnabled == false ->
                OfflineMessagesStatus.DISABLED
            else -> state.status
        }
    return when (effectiveStatus) {
        OfflineMessagesStatus.UNKNOWN ->
            StatusText(
                stringResource(R.string.network_status_offline_unknown),
                stringResource(R.string.network_status_offline_unknown_detail),
            )
        OfflineMessagesStatus.CHECKING ->
            StatusText(
                stringResource(R.string.network_status_offline_checking),
                stringResource(R.string.network_status_offline_checking_detail),
            )
        OfflineMessagesStatus.SUCCESS ->
            StatusText(
                stringResource(R.string.network_status_offline_success),
                stringResource(R.string.network_status_offline_success_detail),
            )
        OfflineMessagesStatus.WAITING_FOR_CANDIDATE ->
            StatusText(
                stringResource(R.string.network_status_offline_waiting),
                stringResource(R.string.network_status_offline_waiting_detail),
            )
        OfflineMessagesStatus.NO_CANDIDATE ->
            StatusText(
                stringResource(R.string.network_status_offline_no_candidate),
                stringResource(R.string.network_status_offline_no_candidate_detail),
            )
        OfflineMessagesStatus.COOLDOWN ->
            StatusText(
                stringResource(R.string.network_status_offline_cooldown),
                if (state.autoRetrieveEnabled == true) {
                    stringResource(R.string.network_status_offline_cooldown_detail)
                } else {
                    stringResource(R.string.network_status_failure_generic_detail)
                },
            )
        OfflineMessagesStatus.DISABLED ->
            StatusText(
                stringResource(R.string.network_status_offline_disabled),
                stringResource(R.string.network_status_offline_disabled_detail),
            )
        OfflineMessagesStatus.FAILURE -> failureText(state.failure)
    }
}

@Composable
private fun failureText(failure: RelayFailure): StatusText =
    when (failure) {
        RelayFailure.TIMEOUT ->
            StatusText(
                stringResource(R.string.network_status_failure_timeout),
                stringResource(R.string.network_status_failure_timeout_detail),
            )
        RelayFailure.ACCESS_DENIED ->
            StatusText(
                stringResource(R.string.network_status_failure_access_denied),
                stringResource(R.string.network_status_failure_access_denied_detail),
            )
        RelayFailure.IDENTITY_MISSING ->
            StatusText(
                stringResource(R.string.network_status_failure_identity_missing),
                stringResource(R.string.network_status_failure_identity_missing_detail),
            )
        RelayFailure.TRANSFER_FAILED ->
            StatusText(
                stringResource(R.string.network_status_failure_transfer_failed),
                stringResource(R.string.network_status_failure_transfer_failed_detail),
            )
        RelayFailure.NO_PATH ->
            StatusText(
                stringResource(R.string.network_status_failure_no_path),
                stringResource(R.string.network_status_failure_no_path_detail),
            )
        RelayFailure.NO_LINK ->
            StatusText(
                stringResource(R.string.network_status_failure_no_link),
                stringResource(R.string.network_status_failure_no_link_detail),
            )
        RelayFailure.NONE, RelayFailure.UNKNOWN ->
            StatusText(
                stringResource(R.string.network_status_offline_failure),
                stringResource(R.string.network_status_failure_generic_detail),
            )
    }

@Composable
private fun relaySelectionText(selection: RelaySelection): String =
    when (selection) {
        RelaySelection.UNKNOWN -> stringResource(R.string.network_status_relay_unknown)
        RelaySelection.AUTOMATIC -> stringResource(R.string.network_status_relay_automatic)
        RelaySelection.MANUAL -> stringResource(R.string.network_status_relay_manual)
        RelaySelection.PREFERRED -> stringResource(R.string.network_status_relay_preferred)
        RelaySelection.WAITING_FOR_CANDIDATE ->
            stringResource(R.string.network_status_relay_waiting)
        RelaySelection.NONE -> stringResource(R.string.network_status_relay_none)
    }

@Composable
private fun settingValue(enabled: Boolean?): String =
    when (enabled) {
        true -> stringResource(R.string.network_status_setting_enabled)
        false -> stringResource(R.string.network_status_setting_disabled)
        null -> stringResource(R.string.network_status_setting_unknown)
    }

@Composable
private fun intervalText(seconds: Int?): String? {
    if (seconds == null) return null
    return if (seconds % 60 == 0) {
        val minutes = seconds / 60
        pluralStringResource(
            R.plurals.network_status_interval_minutes,
            minutes,
            minutes,
        )
    } else {
        pluralStringResource(
            R.plurals.network_status_interval_seconds,
            seconds,
            seconds,
        )
    }
}

@Composable
private fun connectionStatusLabel(status: ConnectionStatus): String =
    when (status) {
        ConnectionStatus.DISABLED -> stringResource(R.string.network_status_connection_disabled)
        ConnectionStatus.UNKNOWN -> stringResource(R.string.network_status_connection_unknown)
        ConnectionStatus.ONLINE -> stringResource(R.string.network_status_online)
        ConnectionStatus.CONNECTED -> stringResource(R.string.network_status_connected)
        ConnectionStatus.LISTENING ->
            stringResource(R.string.network_status_listening_no_peers)
        ConnectionStatus.DISCONNECTED ->
            stringResource(R.string.network_status_tcp_disconnected)
        ConnectionStatus.OFFLINE -> stringResource(R.string.network_status_offline)
    }

private fun formatTimestamp(timestampMs: Long): String =
    DateFormat
        .getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        .format(Date(timestampMs))

private enum class ConnectionStatus {
    DISABLED,
    UNKNOWN,
    ONLINE,
    CONNECTED,
    LISTENING,
    DISCONNECTED,
    OFFLINE,
}

private data class StatusText(
    val title: String,
    val detail: String,
)
