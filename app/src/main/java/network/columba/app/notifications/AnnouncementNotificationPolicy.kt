package network.columba.app.notifications

import network.columba.app.data.model.InterfaceType

/**
 * Immutable snapshot of the preferences that control announce notifications.
 *
 * Runtime permission is deliberately checked by [NotificationHelper] at event time;
 * this value contains only the persisted policy inputs.
 */
data class AnnouncementNotificationPolicy(
    val notificationsEnabled: Boolean,
    val heardAnnounceEnabled: Boolean,
    val directOnly: Boolean,
    val excludeTcp: Boolean,
) {
    fun allows(
        hops: Int,
        interfaceType: InterfaceType,
    ): Boolean =
        notificationsEnabled &&
            heardAnnounceEnabled &&
            !(directOnly && hops != 1) &&
            !(excludeTcp && interfaceType == InterfaceType.TCP_CLIENT)
}
