package network.columba.app.rns.api.model

import org.junit.Assert.assertEquals
import org.junit.Test

class CallStateTest {
    @Test
    fun `every concrete call state maps to an explicit stable voice status`() {
        val statuses =
            listOf(
                CallState.Idle to "idle",
                CallState.Connecting("peer") to "connecting",
                CallState.Ringing("peer") to "ringing",
                CallState.Incoming("peer") to "incoming",
                CallState.Active("peer") to "active",
                CallState.Busy to "busy",
                CallState.Rejected to "rejected",
                CallState.Ended to "ended",
            )

        for ((state, expected) in statuses) {
            assertEquals(expected, state.toVoiceStatus())
        }
    }
}
