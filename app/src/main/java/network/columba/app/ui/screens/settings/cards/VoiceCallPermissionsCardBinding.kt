package network.columba.app.ui.screens.settings.cards

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import network.columba.app.notifications.CallNotificationHelper
import kotlinx.coroutines.delay

/**
 * :app binding for [VoiceCallPermissionsCard]: owns the platform permission
 * and notification-intent access (CallNotificationHelper stays in :app) and
 * polls the card's permission status, matching the card's previous in-place
 * behaviour (500ms initial read, then a 3s loop).
 */
@Composable
internal fun VoiceCallPermissionsCardBinding(
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    allowVoiceCalls: Boolean,
    onAllowVoiceCallsChange: (Boolean) -> Unit,
) {
    // Not relevant below Android 10 — background activity launch restrictions
    // only became an issue starting with Q; the card renders nothing there.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

    val context = LocalContext.current
    val helper = remember { CallNotificationHelper(context.applicationContext) }

    var micGranted by remember { mutableStateOf(false) }
    var overlayGranted by remember { mutableStateOf(false) }
    var fullScreenGranted by remember { mutableStateOf(false) }
    var isCheckingStatus by remember { mutableStateOf(true) }

    fun refreshStatus() {
        micGranted =
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        overlayGranted = helper.canDrawOverlays()
        fullScreenGranted = helper.canUseFullScreenIntent()
    }

    // Poll permission status (500ms initial + 3s loop, matches BatteryOptimizationCard)
    LaunchedEffect(Unit) {
        delay(500)
        refreshStatus()
        isCheckingStatus = false

        while (true) {
            delay(3000)
            refreshStatus()
        }
    }

    VoiceCallPermissionsCard(
        isExpanded = isExpanded,
        onExpandedChange = onExpandedChange,
        allowVoiceCalls = allowVoiceCalls,
        onAllowVoiceCallsChange = onAllowVoiceCallsChange,
        micGranted = micGranted,
        overlayGranted = overlayGranted,
        fullScreenGranted = fullScreenGranted,
        isCheckingStatus = isCheckingStatus,
        onGrantMicrophone = {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}"),
                ),
            )
        },
        onGrantOverlay = { context.startActivity(helper.getOverlayPermissionSettingsIntent()) },
        onGrantFullScreen = {
            helper.getFullScreenIntentSettingsIntent()?.let { context.startActivity(it) }
        },
    )
}
