package network.columba.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import network.columba.app.ui.R

/**
 * Material 3 bottom sheet that explains Bluetooth permission requirements
 * and provides an action to request permissions.
 *
 * The shared layout lives in [PermissionRationaleSheet]; this wrapper only
 * resolves the Bluetooth icon and strings.
 *
 * @param onDismiss Callback when the bottom sheet is dismissed
 * @param onRequestPermissions Callback when user grants permission request
 * @param sheetState The state of the bottom sheet
 * @param rationale Optional custom rationale text (defaults to BlePermissionManager rationale)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlePermissionBottomSheet(
    onDismiss: () -> Unit,
    onRequestPermissions: () -> Unit,
    sheetState: SheetState,
    rationale: String = getDefaultRationale(),
    primaryActionLabel: String? = null,
) {
    PermissionRationaleSheet(
        icon = Icons.Default.Bluetooth,
        title = stringResource(R.string.ble_perm_title),
        rationale = rationale,
        notNowLabel = stringResource(R.string.ble_perm_not_now),
        actionLabel = primaryActionLabel ?: stringResource(R.string.ble_ctrl_grant_permissions),
        onDismiss = onDismiss,
        onAction = onRequestPermissions,
        sheetState = sheetState,
    )
}

/**
 * Default rationale text explaining why Bluetooth permissions are needed.
 * Matches the rationale provided by BlePermissionManager.
 */
@Composable
private fun getDefaultRationale(): String {
    return stringResource(R.string.ble_perm_rationale)
}
