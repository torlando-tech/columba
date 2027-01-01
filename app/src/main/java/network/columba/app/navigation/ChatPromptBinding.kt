package network.columba.app.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.withResumed
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.ui.R
import network.columba.app.ui.components.NotificationPrivacyChooser
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.screens.settings.dialogs.CrashReportingOptInDialog
import network.columba.app.util.BatteryOptimizationManager
import network.columba.app.viewmodel.ChatPrompt
import network.columba.app.viewmodel.ChatPromptViewModel

// Keep the launcher and the visit outside the lazy item. Scrolling it away must not
// start another offer or interrupt a request that the user just confirmed.
@Composable
internal fun rememberChatPrompt(
    model: ChatPromptViewModel = hiltViewModel(),
    onBackup: () -> Unit,
): (@Composable () -> Unit)? {
    val opportunity by model.opportunity.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) Toast.makeText(context, R.string.chat_alerts_off, Toast.LENGTH_LONG).show()
        }
    val current = opportunity ?: return null
    var handled by remember(current.hash) { mutableStateOf(false) }
    var selected by remember(current.hash) { mutableStateOf<ChatPrompt?>(null) }
    LifecycleResumeEffect(current) {
        val missing =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (!missing && current.preferences.offerReplies && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // An existing grant may later be revoked. Leave re-enabling it to Settings.
            model.recordPermissionRequest()
        }
        selected = current.select(missing, BatteryOptimizationManager.shouldPromptForExemption(context))
        onPauseOrDispose {}
    }
    val prompt = selected?.takeUnless { handled } ?: return null
    val reviewKey = "${current.hash}:$prompt"
    var review by rememberSaveable { mutableStateOf<String?>(null) }
    val reviewing = review == reviewKey
    val dismiss = {
        handled = true
        model.dismiss(prompt, current.hash)
        Unit
    }
    if (reviewing && prompt == ChatPrompt.REPLIES) {
        AlertPrivacyDialog(current.preferences.privacy, onCancel = { review = null }) { level ->
            handled = true
            scope.launch {
                if (!model.prepareAlerts(current.hash, level)) {
                    Toast.makeText(context, R.string.chat_alerts_failed, Toast.LENGTH_LONG).show()
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    lifecycle.withResumed {
                        if (opportunity?.hash == current.hash) {
                            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            model.recordPermissionRequest()
                        }
                    }
                }
            }
        }
    }
    if (reviewing && prompt == ChatPrompt.REPORTING) {
        CrashReportingOptInDialog(
            onEnable = {
                handled = true
                model.enableReporting()
            },
            onDismiss = dismiss,
        )
    }
    return {
        PromptCard(prompt, dismiss) {
            when (prompt) {
                ChatPrompt.REPLIES, ChatPrompt.REPORTING -> review = reviewKey
                ChatPrompt.BACKUP -> onBackup()
                ChatPrompt.BATTERY -> {
                    if (BatteryOptimizationManager.requestBatteryOptimizationExemption(context)) {
                        handled = true
                        BatteryOptimizationManager.recordPromptShown(context)
                    } else {
                        Toast.makeText(context, R.string.chat_battery_unavailable, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}

@Composable
internal fun AlertPrivacyDialog(
    initial: NotificationPrivacyLevel,
    onCancel: () -> Unit,
    onConfirm: (NotificationPrivacyLevel) -> Unit,
) {
    var level by rememberSaveable { mutableStateOf(initial) }
    ScrollableAlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.message_privacy_title)) },
        text = {
            Text(stringResource(R.string.onboarding_message_privacy_body))
            NotificationPrivacyChooser(selected = level, onSelect = { level = it })
        },
        confirmButton = { TextButton(onClick = { onConfirm(level) }) { Text(stringResource(R.string.chat_alerts_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

private data class PromptCopy(
    val icon: ImageVector,
    val title: Int,
    val body: Int,
    val action: Int,
)

@Composable
internal fun PromptCard(
    prompt: ChatPrompt,
    onDismiss: () -> Unit,
    onAction: () -> Unit,
) {
    val copy =
        when (prompt) {
            ChatPrompt.REPLIES -> PromptCopy(Icons.Default.Notifications, R.string.chat_alerts_title, R.string.chat_alerts_body, R.string.chat_alerts_choose)
            ChatPrompt.BACKUP -> PromptCopy(Icons.Default.VpnKey, R.string.chat_backup_title, R.string.chat_backup_body, R.string.settings_identity_manage)
            ChatPrompt.BATTERY ->
                PromptCopy(
                    Icons.Default.BatteryChargingFull,
                    R.string.chat_battery_title,
                    R.string.chat_battery_body,
                    R.string.settings_battery_view_settings,
                )
            ChatPrompt.REPORTING ->
                PromptCopy(
                    Icons.Default.BugReport,
                    R.string.settings_crash_optin_title,
                    R.string.chat_reporting_body,
                    R.string.chat_reporting_review,
                )
        }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(copy.icon, contentDescription = null)
            Text(stringResource(copy.title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(copy.body), style = MaterialTheme.typography.bodyMedium)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_prompt_dismiss)) }
                Button(onClick = onAction) { Text(stringResource(copy.action)) }
            }
        }
    }
}
