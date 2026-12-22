package network.columba.app.rns.backend.kt

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tech.torlando.lxst.core.CallCoordinator
import tech.torlando.lxst.core.CallState

class NativeRnsBackendImplCallStateStatusTest {
    private val callStateFlow = MutableStateFlow<CallState>(CallState.Idle)
    private val isMutedFlow = MutableStateFlow(false)
    private val remoteIdentityFlow = MutableStateFlow<String?>(null)

    @Before
    fun mockCoordinator() {
        mockkObject(CallCoordinator)
        val coordinator = mockk<CallCoordinator>()
        every { coordinator.callState } returns callStateFlow
        every { coordinator.isMuted } returns isMutedFlow
        every { coordinator.remoteIdentity } returns remoteIdentityFlow
        every { coordinator.isSpeakerOn } returns MutableStateFlow(false)
        every { coordinator.isPttMode } returns MutableStateFlow(false)
        every { coordinator.isPttActive } returns MutableStateFlow(false)
        every { coordinator.hasActiveCall() } returns false
        every { CallCoordinator.getInstance() } returns coordinator
    }

    @After
    fun unmockCoordinator() {
        unmockkObject(CallCoordinator)
    }

    @Test
    fun `getCallState maps every LXST call state to an explicit stable status`() =
        runBlocking {
            val backend = NativeRnsBackendImpl()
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
                val result = backend.getCallState()
                assertTrue("getCallState failed: ${result.exceptionOrNull()}", result.isSuccess)
                val snapshot = result.getOrThrow()
                assertEquals(expected, snapshot.status)
                assertEquals(lxstState is CallState.Active, snapshot.isActive)
            }
        }
}
