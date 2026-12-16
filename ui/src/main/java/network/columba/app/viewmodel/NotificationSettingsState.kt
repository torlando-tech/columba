package network.columba.app.viewmodel

import androidx.compose.runtime.Immutable
import network.columba.app.data.model.NotificationPrivacyLevel

@Immutable
data class NotificationSettingsState(
    val notificationsEnabled: Boolean = true,
    val receivedMessage: Boolean = true,
    val receivedMessageFavorite: Boolean = true,
    val heardAnnounce: Boolean = false,
    val announceDirectOnly: Boolean = true,
    val announceExcludeTcp: Boolean = true,
    val bleConnected: Boolean = false,
    val bleDisconnected: Boolean = false,
    val privacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.DEFAULT,
    val hasRequestedNotificationPermission: Boolean = false,
    val isLoading: Boolean = true,
)
