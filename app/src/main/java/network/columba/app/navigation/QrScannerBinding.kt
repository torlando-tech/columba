package network.columba.app.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import network.columba.app.ui.screens.QrScannerScreen
import network.columba.app.util.CameraPermissionManager
import network.columba.app.viewmodel.ContactsViewModel

@Composable
internal fun QrScannerBinding(navController: NavHostController) {
    val contacts: ContactsViewModel = hiltViewModel()
    val active by contacts.scannerIdentity.collectAsStateWithLifecycle(initialValue = null)
    val owner = active ?: return
    val original = rememberSaveable { owner }
    if (original != owner) {
        LaunchedEffect(original) { navController.popBackStack() }
        return
    }
    val caller = remember { navController.previousBackStackEntry?.destination?.route }
    val openChat = caller == AppDestination.NEW_MESSAGE.routePattern || caller == AppDestination.CHATS.routePattern
    QrScannerScreen(
        grantedCameraPermission = CameraPermissionManager.hasPermission(LocalContext.current),
        permissionRationaleRes = CameraPermissionManager.getPermissionRationale(),
        decodeQrPayload = contacts::decodeQrCode,
        checkContactExists = contacts::checkContactExists,
        addContactFromQrCode = { payload, nickname -> contacts.saveScannedContact(payload, nickname, original) },
        onBackClick = { navController.popBackStack() },
        onNavigateToConversation =
            if (openChat) {
                { hash, name ->
                    val peer = name?.ifBlank { null } ?: hash.take(16)
                    navController.navigate("messaging/${Uri.encode(hash)}/${Uri.encode(peer)}") {
                        popUpTo(AppDestination.QR_SCANNER.routePattern) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            } else {
                null
            },
    )
}
