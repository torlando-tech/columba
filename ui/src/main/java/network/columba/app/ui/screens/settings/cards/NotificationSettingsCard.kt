package network.columba.app.ui.screens.settings.cards

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.ui.R
import network.columba.app.ui.components.CollapsibleSettingsCard
import network.columba.app.ui.components.NotificationPermissionWarningCard

/**
 * Collapsible settings card for every notification preference.
 *
 * The master switch stays in the header (reachable while collapsed); the expanded body
 * inlines the permission warning, per-type switches and message privacy chooser that
 * used to live on the separate notification-settings screen.
 */
@Composable
fun NotificationSettingsCard(
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    notificationsEnabled: Boolean,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    notificationPermissionBlocked: Boolean,
    notificationPermissionPermanentlyDenied: Boolean,
    onNotificationPermissionAction: () -> Unit,
    privacyLevel: NotificationPrivacyLevel,
    onPrivacyLevelChange: (NotificationPrivacyLevel) -> Unit,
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
    CollapsibleSettingsCard(
        title = stringResource(R.string.settings_notif_card_title),
        icon = Icons.Default.Notifications,
        isExpanded = isExpanded,
        onExpandedChange = onExpandedChange,
        headerAction = {
            Switch(
                checked = notificationsEnabled,
                onCheckedChange = onNotificationsEnabledChange,
            )
        },
    ) {
        if (notificationPermissionBlocked) {
            NotificationPermissionWarningCard(
                permanentlyDenied = notificationPermissionPermanentlyDenied,
                onAction = onNotificationPermissionAction,
            )
        }

        NotificationTypesCard(
            masterEnabled = notificationsEnabled,
            receivedMessage = receivedMessage,
            onReceivedMessageToggle = onReceivedMessageToggle,
            receivedMessageFavorite = receivedMessageFavorite,
            onReceivedMessageFavoriteToggle = onReceivedMessageFavoriteToggle,
            heardAnnounce = heardAnnounce,
            onHeardAnnounceToggle = onHeardAnnounceToggle,
            announceDirectOnly = announceDirectOnly,
            onAnnounceDirectOnlyToggle = onAnnounceDirectOnlyToggle,
            announceExcludeTcp = announceExcludeTcp,
            onAnnounceExcludeTcpToggle = onAnnounceExcludeTcpToggle,
            bleConnected = bleConnected,
            onBleConnectedToggle = onBleConnectedToggle,
            bleDisconnected = bleDisconnected,
            onBleDisconnectedToggle = onBleDisconnectedToggle,
        )

        MessagePrivacyCard(
            enabled = notificationsEnabled,
            privacyLevel = privacyLevel,
            onPrivacyLevelChange = onPrivacyLevelChange,
        )
    }
}
