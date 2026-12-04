package network.columba.app.ui.screens.settings.cards

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import network.columba.app.R
import network.columba.app.ui.components.CollapsibleSettingsCard

/**
 * Network settings card for viewing status and managing interfaces.
 *
 * @param isExpanded Whether the card is currently expanded
 * @param onExpandedChange Callback when expansion state changes
 * @param onViewStatus Callback when "View Network Status" is clicked
 * @param onManageInterfaces Callback when "Manage Interfaces" is clicked
 * @param onBleConnections Callback when "BLE Connections" is clicked
 * @param isSharedInstance When true, interface management is disabled because
 *                         Columba is connected to a shared RNS instance
 * @param sharedInstanceOnline Whether the shared instance is currently reachable.
 *                             When false and isSharedInstance is true, Columba has
 *                             switched to its own instance and interfaces can be managed.
 */
@Composable
fun NetworkCard(
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onViewStatus: () -> Unit,
    onManageInterfaces: () -> Unit,
    onBleConnections: () -> Unit = {},
    isSharedInstance: Boolean = false,
    sharedInstanceOnline: Boolean = true,
) {
    // Interface management is only disabled when actively using a shared instance
    // If shared instance went offline, we're now using our own instance
    val interfacesDisabled = isSharedInstance && sharedInstanceOnline
    CollapsibleSettingsCard(
        title = stringResource(R.string.settings_network_title),
        icon = Icons.Default.Sensors,
        isExpanded = isExpanded,
        onExpandedChange = onExpandedChange,
    ) {
        // Description for Network Status
        Text(
            text = stringResource(R.string.settings_network_status_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Description for Manage Interfaces (changes when using shared instance)
        Text(
            text =
                if (interfacesDisabled) {
                    stringResource(R.string.settings_network_interfaces_shared_hint)
                } else {
                    stringResource(R.string.settings_network_interfaces_description)
                },
            style = MaterialTheme.typography.bodyMedium,
            color =
                if (interfacesDisabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
        )

        // Primary action - View Network Status (always enabled)
        Button(
            onClick = onViewStatus,
            modifier = Modifier.fillMaxWidth(),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                ),
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.settings_network_view_status))
        }

        // Secondary action - Manage Interfaces (disabled when using shared instance)
        OutlinedButton(
            onClick = onManageInterfaces,
            modifier = Modifier.fillMaxWidth(),
            enabled = !interfacesDisabled,
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.settings_network_manage_interfaces))
        }

        // Secondary action - BLE Connections (status view; always enabled)
        OutlinedButton(
            onClick = onBleConnections,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Default.Bluetooth,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.settings_network_ble_connections))
        }

        // PROOF MUTANT (issue 144 discriminator — do not merge): a row beneath the card's tail action,
        // sized to keep the content inside the band the layer-C fixtures hand it.
        Box(modifier = Modifier.fillMaxWidth().height(120.dp))
    }
}
