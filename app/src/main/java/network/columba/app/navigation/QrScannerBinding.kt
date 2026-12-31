package network.columba.app.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import androidx.navigation.NavHostController
import network.columba.app.ui.R
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.screens.QrScannerScreen
import network.columba.app.util.CameraPermissionManager
import network.columba.app.viewmodel.ContactsViewModel
import network.columba.app.viewmodel.ContactsViewModel.ScanSave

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
    val navigate: (String, String?) -> Unit = { hash, name ->
        val peer = name?.ifBlank { null } ?: hash.take(16)
        navController.navigate("messaging/${Uri.encode(hash)}/${Uri.encode(peer)}") {
            popUpTo(AppDestination.QR_SCANNER.routePattern) { inclusive = true }
            launchSingleTop = true
        }
    }
    val save by contacts.scanSave.collectAsStateWithLifecycle()
    when (val result = save) {
        ScanSave.Idle ->
            QrScannerScreen(
                grantedCameraPermission = CameraPermissionManager.hasPermission(LocalContext.current),
                permissionRationaleRes = CameraPermissionManager.getPermissionRationale(),
                decodeQrPayload = contacts::decodeQrCode,
                checkContactExists = contacts::checkContactExists,
                addContactFromQrCode = { payload, nickname -> contacts.confirmScannedContact(payload, nickname, original) },
                onBackClick = { navController.popBackStack() },
                onNavigateToConversation = navigate.takeIf { openChat },
            )
        ScanSave.Saving -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        ScanSave.Failed -> {
            val dismiss: () -> Unit = { contacts.consumeScanResult(result) }
            ScrollableAlertDialog(
                onDismissRequest = dismiss,
                text = { Text(stringResource(R.string.contact_toggle_save_failed)) },
                confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) } },
            )
        }
        is ScanSave.Saved -> {
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(result, lifecycle) {
                lifecycle.withResumed {
                    if (contacts.consumeScanResult(result)) {
                        if (openChat && result.owner == owner) navigate(result.hash, result.nickname) else navController.popBackStack()
                    }
                }
            }
        }
    }
}
