package network.columba.app.ui.screens.settings.cards

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

/**
 * Platform reads and settings intents [VoiceCallPermissionsCardBinding] needs.
 *
 * The card moved to :ui, and :app's `CallNotificationHelper` (which used to
 * own these four) cannot cross the boundary — it depends on :app activities.
 * Production uses [AndroidVoiceCallPermissionsPlatform]; tests substitute a
 * fake so the full-screen flag, which Robolectric 4.16.1 cannot drive through
 * a shadow, stays controllable.
 */
internal interface VoiceCallPermissionsPlatform {
    fun canDrawOverlays(context: Context): Boolean

    fun canUseFullScreenIntent(context: Context): Boolean

    fun overlaySettingsIntent(context: Context): Intent

    /** Null when the platform has no full-screen intent settings page (below Android 14). */
    fun fullScreenIntentSettingsIntent(context: Context): Intent?
}

/**
 * The real platform implementation: the same checks and intents :app's
 * `CallNotificationHelper` performed before the card moved to :ui.
 */
internal object AndroidVoiceCallPermissionsPlatform : VoiceCallPermissionsPlatform {
    override fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    override fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Before Android 14, all apps with USE_FULL_SCREEN_INTENT in manifest get it
            return true
        }
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!notificationManager.canUseFullScreenIntent()) {
            return false
        }
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        // AppOpsManager.OPSTR_USE_FULL_SCREEN_INTENT is @hide, use the literal
        val mode =
            appOps.checkOpNoThrow(
                "android:use_full_screen_intent",
                Process.myUid(),
                context.packageName,
            )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    override fun overlaySettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )

    override fun fullScreenIntentSettingsIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(
                Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                Uri.parse("package:${context.packageName}"),
            )
        } else {
            null
        }
}

/**
 * :ui binding for [VoiceCallPermissionsCard]: owns the platform permission
 * checks and settings intents (through [VoiceCallPermissionsPlatform]) and
 * polls the card's permission status, matching the card's previous in-place
 * behaviour (500ms initial read, then a 3s loop).
 */
@Composable
internal fun VoiceCallPermissionsCardBinding(
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    allowVoiceCalls: Boolean,
    onAllowVoiceCallsChange: (Boolean) -> Unit,
    platform: VoiceCallPermissionsPlatform = AndroidVoiceCallPermissionsPlatform,
) {
    // Not relevant below Android 10 — background activity launch restrictions
    // only became an issue starting with Q; the card renders nothing there.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

    val context = LocalContext.current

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
        overlayGranted = platform.canDrawOverlays(context)
        fullScreenGranted = platform.canUseFullScreenIntent(context)
    }

    // Poll permission status (500ms initial + 3s loop, matches BatteryOptimizationCard)
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, Unit) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(500)
            refreshStatus()
            isCheckingStatus = false

            while (true) {
                delay(3000)
                refreshStatus()
            }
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
        onGrantOverlay = { context.startActivity(platform.overlaySettingsIntent(context)) },
        onGrantFullScreen = {
            platform.fullScreenIntentSettingsIntent(context)?.let { context.startActivity(it) }
        },
    )
}
