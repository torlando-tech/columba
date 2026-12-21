package network.columba.app.notifications

import network.columba.app.data.model.InterfaceType
import org.junit.Assert.assertEquals
import org.junit.Test

class AnnouncementNotificationPolicyTest {
    @Test
    fun `all flag combinations and transports match the legacy announce decision`() {
        for (mask in 0 until 16) {
            val policy =
                AnnouncementNotificationPolicy(
                    notificationsEnabled = mask and 1 != 0,
                    heardAnnounceEnabled = mask and 2 != 0,
                    directOnly = mask and 4 != 0,
                    excludeTcp = mask and 8 != 0,
                )

            for (hops in listOf(0, 1, 2)) {
                for (interfaceType in InterfaceType.entries) {
                    val expected =
                        legacyDecision(
                            notificationsEnabled = mask and 1 != 0,
                            heardAnnounceEnabled = mask and 2 != 0,
                            directOnly = mask and 4 != 0,
                            excludeTcp = mask and 8 != 0,
                            hops = hops,
                            interfaceType = interfaceType,
                        )
                    assertEquals(
                        "mask=$mask, hops=$hops, interface=$interfaceType",
                        expected,
                        policy.allows(hops, interfaceType),
                    )
                }
            }
        }
    }

    private fun legacyDecision(
        notificationsEnabled: Boolean,
        heardAnnounceEnabled: Boolean,
        directOnly: Boolean,
        excludeTcp: Boolean,
        hops: Int,
        interfaceType: InterfaceType,
    ): Boolean =
        notificationsEnabled &&
            heardAnnounceEnabled &&
            !(directOnly && hops != 1) &&
            !(excludeTcp && interfaceType == InterfaceType.TCP_CLIENT)
}
