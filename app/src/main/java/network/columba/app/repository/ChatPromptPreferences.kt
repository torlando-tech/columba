package network.columba.app.repository

import network.columba.app.data.model.NotificationPrivacyLevel

internal data class ChatPromptPreferences(
    val completed: Boolean,
    val privacy: NotificationPrivacyLevel,
    val offerReplies: Boolean,
    val offerBattery: Boolean,
    val offerBackup: Boolean,
    val offerReporting: Boolean,
)
