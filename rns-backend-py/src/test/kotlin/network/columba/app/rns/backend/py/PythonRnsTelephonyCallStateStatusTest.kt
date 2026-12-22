package network.columba.app.rns.backend.py

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.torlando.lxst.core.CallCoordinator
import tech.torlando.lxst.core.CallState

class PythonRnsTelephonyCallStateStatusTest {
    @Test
    fun `getCallState maps every LXST call state to an explicit stable status`() =
        runBlocking {
            val callStateFlow = MutableStateFlow<CallState>(CallState.Idle)
            val coordinator = mockk<CallCoordinator>()
            every { coordinator.callState } returns callStateFlow
            every { coordinator.isMuted } returns MutableStateFlow(false)
            every { coordinator.remoteIdentity } returns MutableStateFlow<String?>(null)
            every { coordinator.isSpeakerOn } returns MutableStateFlow(false)
            every { coordinator.isPttMode } returns MutableStateFlow(false)
            every { coordinator.isPttActive } returns MutableStateFlow(false)
            every { coordinator.hasActiveCall() } returns false

            val telephony = PythonRnsTelephony(coordinator)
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

            for ((lxstState, expected) in statuses) {
                callStateFlow.value = lxstState
                val result = telephony.getCallState()
                assertTrue("getCallState failed: ${result.exceptionOrNull()}", result.isSuccess)
                val snapshot = result.getOrThrow()
                assertEquals(expected, snapshot.status)
                assertEquals(lxstState is CallState.Active, snapshot.isActive)
            }
        }
}
