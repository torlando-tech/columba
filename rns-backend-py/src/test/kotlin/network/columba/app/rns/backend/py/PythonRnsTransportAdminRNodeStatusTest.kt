package network.columba.app.rns.backend.py

import app.cash.turbine.test
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class PythonRnsTransportAdminRNodeStatusTest {
    private fun createAdmin(): PythonRnsTransportAdmin {
        val events = mockk<PythonEventBridge>()
        every { events.reactionReceived } returns MutableSharedFlow()
        every { events.rnodeAvailable } returns MutableStateFlow(false)
        return PythonRnsTransportAdmin(runtime = mockk(), events = events)
    }

    @Test
    fun `RNode status published before subscription is replayed`() =
        runTest {
            val admin = createAdmin()

            admin.publishRNodeOnlineStatus("Test RNode", true)

            admin.interfaceStatusFlow.test {
                val payload = JSONObject(awaitItem())
                assertTrue(payload.getLong("published_at_ms") > 0L)
                assertTrue(payload.getJSONObject("updates").getBoolean("Test RNode"))
            }
        }

    @Test
    fun `latest RNode status replaces stale replay while no observer is attached`() =
        runTest {
            val admin = createAdmin()

            admin.publishRNodeOnlineStatus("Test RNode", false)
            admin.publishRNodeOnlineStatus("Test RNode", true)

            admin.interfaceStatusFlow.test {
                val payload = JSONObject(awaitItem())
                assertTrue(payload.getLong("published_at_ms") > 0L)
                assertTrue(payload.getJSONObject("updates").getBoolean("Test RNode"))
            }
        }
}
