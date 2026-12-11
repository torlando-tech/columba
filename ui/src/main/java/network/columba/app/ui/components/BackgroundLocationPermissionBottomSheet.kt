package network.columba.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShareLocation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import network.columba.app.ui.R

/**
 * Material 3 bottom sheet that explains why background location ("Allow all the time")
 * is useful and lets the user choose whether to grant it.
 *
 * Shown after the user has already granted foreground location permission.
 * On Android 10+ (API 29+), background location must be requested separately.
 *
 * The shared layout lives in [PermissionRationaleSheet]; this wrapper only
 * resolves the background-location icon and strings.
 *
 * @param onDismiss Callback when the user declines (chooses "Not Now")
 * @param onRequestPermission Callback when the user agrees to grant background location
 * @param sheetState The state of the bottom sheet
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackgroundLocationPermissionBottomSheet(
    onDismiss: () -> Unit,
    onRequestPermission: () -> Unit,
    sheetState: SheetState,
) {
    PermissionRationaleSheet(
        icon = Icons.Default.ShareLocation,
        title = stringResource(R.string.bg_location_title),
        rationale = stringResource(R.string.bg_location_body),
        notNowLabel = stringResource(R.string.bg_location_not_now),
        actionLabel = stringResource(R.string.bg_location_continue),
        onDismiss = onDismiss,
        onAction = onRequestPermission,
        sheetState = sheetState,
    )
}
