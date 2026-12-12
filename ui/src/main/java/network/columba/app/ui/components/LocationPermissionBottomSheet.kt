package network.columba.app.ui.components

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import network.columba.app.ui.R
import network.columba.app.util.LocationPermissionManager

/**
 * Material 3 bottom sheet that explains location permission requirements
 * and provides an action to request permissions.
 *
 * The shared layout lives in [PermissionRationaleSheet]; this wrapper only
 * resolves the location icon and strings.
 *
 * @param onDismiss Callback when the bottom sheet is dismissed
 * @param onRequestPermissions Callback when user grants permission request
 * @param sheetState The state of the bottom sheet
 * @param rationale Optional custom rationale string resource (defaults to LocationPermissionManager rationale)
 * @param title Optional custom title string resource (defaults to the general location disclosure title)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationPermissionBottomSheet(
    onDismiss: () -> Unit,
    onRequestPermissions: () -> Unit,
    sheetState: SheetState,
    @StringRes rationale: Int = LocationPermissionManager.getPermissionRationale(),
    @StringRes title: Int = R.string.loc_perm_title,
    primaryActionLabel: String? = null,
) {
    PermissionRationaleSheet(
        icon = Icons.Default.LocationOn,
        title = stringResource(title),
        rationale = stringResource(rationale),
        notNowLabel = stringResource(R.string.loc_perm_not_now),
        actionLabel = primaryActionLabel ?: stringResource(R.string.loc_perm_enable_location),
        onDismiss = onDismiss,
        onAction = onRequestPermissions,
        sheetState = sheetState,
    )
}
