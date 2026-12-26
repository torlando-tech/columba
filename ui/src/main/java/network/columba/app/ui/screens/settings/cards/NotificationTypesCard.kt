package network.columba.app.ui.screens.settings.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R

/**
 * Per-type notification preference section shown inside the expanded
 * [NotificationSettingsCard] body.
 *
 * Rendered as a flat column rather than a nested `Card`: the body of a
 * `CollapsibleSettingsCard` is already a `surfaceVariant` container. `masterEnabled`
 * disables every row while the master notification switch is off.
 */
@Composable
fun NotificationTypesCard(
    masterEnabled: Boolean,
    receivedMessage: Boolean,
    onReceivedMessageToggle: (Boolean) -> Unit,
    receivedMessageFavorite: Boolean,
    onReceivedMessageFavoriteToggle: (Boolean) -> Unit,
    heardAnnounce: Boolean,
    onHeardAnnounceToggle: (Boolean) -> Unit,
    announceDirectOnly: Boolean,
    onAnnounceDirectOnlyToggle: (Boolean) -> Unit,
    announceExcludeTcp: Boolean,
    onAnnounceExcludeTcpToggle: (Boolean) -> Unit,
    bleConnected: Boolean,
    onBleConnectedToggle: (Boolean) -> Unit,
    bleDisconnected: Boolean,
    onBleDisconnectedToggle: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_notification_types_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )

        Text(
            text = stringResource(R.string.settings_notification_types_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Divider(modifier = Modifier.padding(vertical = 4.dp))

        NotificationTypeItem(
            icon = Icons.Default.Mail,
            title = stringResource(R.string.settings_notif_type_received_message),
            description = stringResource(R.string.settings_notif_desc_received_message),
            enabled = masterEnabled,
            checked = receivedMessage,
            onCheckedChange = onReceivedMessageToggle,
        )

        NotificationTypeItem(
            icon = Icons.Default.Star,
            title = stringResource(R.string.settings_notif_type_saved_peer),
            description = stringResource(R.string.settings_notif_desc_saved_peer),
            enabled = masterEnabled,
            checked = receivedMessageFavorite,
            onCheckedChange = onReceivedMessageFavoriteToggle,
        )

        NotificationTypeItem(
            icon = Icons.Default.Sensors,
            title = stringResource(R.string.settings_notif_type_heard_announce),
            description = stringResource(R.string.settings_notif_desc_heard_announce),
            enabled = masterEnabled,
            checked = heardAnnounce,
            onCheckedChange = onHeardAnnounceToggle,
        )

        // Announce sub-options (only shown when heard announce is enabled)
        if (heardAnnounce) {
            NotificationTypeItem(
                icon = Icons.Default.NearMe,
                title = stringResource(R.string.settings_notif_type_direct_only),
                description = stringResource(R.string.settings_notif_desc_direct_only),
                enabled = masterEnabled,
                checked = announceDirectOnly,
                onCheckedChange = onAnnounceDirectOnlyToggle,
                indented = true,
            )

            NotificationTypeItem(
                icon = Icons.Default.WifiOff,
                title = stringResource(R.string.settings_notif_type_exclude_tcp),
                description = stringResource(R.string.settings_notif_desc_exclude_tcp),
                enabled = masterEnabled,
                checked = announceExcludeTcp,
                onCheckedChange = onAnnounceExcludeTcpToggle,
                indented = true,
            )
        }

        NotificationTypeItem(
            icon = Icons.Default.Bluetooth,
            title = stringResource(R.string.settings_notif_type_ble_connected),
            description = stringResource(R.string.settings_notif_desc_ble_connected),
            enabled = masterEnabled,
            checked = bleConnected,
            onCheckedChange = onBleConnectedToggle,
        )

        NotificationTypeItem(
            icon = Icons.Default.BluetoothDisabled,
            title = stringResource(R.string.settings_notif_type_ble_disconnected),
            description = stringResource(R.string.settings_notif_desc_ble_disconnected),
            enabled = masterEnabled,
            checked = bleDisconnected,
            onCheckedChange = onBleDisconnectedToggle,
        )
    }
}

@Composable
fun NotificationTypeItem(
    icon: ImageVector,
    title: String,
    description: String,
    enabled: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    indented: Boolean = false,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .padding(start = if (indented) 36.dp else 0.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint =
                    if (enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                    },
                modifier = Modifier.size(24.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color =
                        if (enabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        },
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(
                            alpha = if (enabled) 0.7f else 0.38f,
                        ),
                )
            }
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}
