package network.columba.app.rns.backend.py

import com.chaquo.python.PyObject
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import network.columba.app.rns.api.model.ReticulumConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Locks in the saved-block apply ordering contract of [PythonRnsCore.initialize]:
 *
 *  - the durable `blocked_peers` read runs inside `initialize` BEFORE delivery
 *    callbacks are wired (so no message from a blocked peer can reach any
 *    consumer during backend (re)start);
 *  - the already-running initialize branch re-applies the saved destinations
 *    before re-wiring the event bridge;
 *  - a provider failure is tolerated and delivery wiring still happens.
 *
 * The router's PyObject operations (`callAttr` / `get` / `toPyBytes`) are native
 * Chaquopy methods unavailable to the JVM suite, so these tests drive the apply
 * path through an empty or raising provider — which exercises the lock + read
 * order without touching the router object. Per-peer apply failures and live
 * unblock/re-block convergence remain covered by on-device verification.
 */
class PythonRnsCoreInitializeRestoreTest {
    private val events = mockk<PythonEventBridge>()
    private val config = ReticulumConfig(storagePath = "", enabledInterfaces = emptyList())

    @Before
    fun setup() {
        // Explicit stubs for the six callbacks wireRunningStack forwards.
        every { events.onAnnounce } returns PyEventCallback { }
        every { events.onPacket } returns PyEventCallback { }
        every { events.onLinkEvent } returns PyEventCallback { }
        every { events.onLxmfDelivery } returns PyEventCallback { }
        every { events.onLxmfFailure } returns PyEventCallback { }
        every { events.onRNodeAvailability } returns PyEventCallback { }
    }

    @Test
    fun `initialize - reads saved blocked destinations before wiring delivery callbacks`() =
        runBlocking {
            val runtime = mockk<PythonRnsRuntime>()
            val order = mutableListOf<String>()
            every { runtime.isRunning } returns false
            every { runtime.start(config) } just Runs
            every { runtime.lxmRouter } returns checkNotNull(PyObject.getInstance(0x51L))
            every {
                runtime.wireEventBridge(any(), any(), any(), any(), any(), any())
            } answers {
                order.add("wire")
            }
            val core =
                PythonRnsCore(
                    runtime,
                    events,
                    blockedDestinationsProvider = {
                        order.add("provider")
                        emptySet()
                    },
                )

            assertTrue(core.initialize(config).isSuccess)
            assertEquals(listOf("provider", "wire"), order)
        }

    @Test
    fun `initialize - already running re-applies saved destinations before re-wiring`() =
        runBlocking {
            val runtime = mockk<PythonRnsRuntime>()
            val order = mutableListOf<String>()
            every { runtime.isRunning } returns true
            every { runtime.hasAppliedEquivalentTo(config) } returns true
            every { runtime.lxmRouter } returns checkNotNull(PyObject.getInstance(0x52L))
            every {
                runtime.wireEventBridge(any(), any(), any(), any(), any(), any())
            } answers {
                order.add("wire")
            }
            val core =
                PythonRnsCore(
                    runtime,
                    events,
                    blockedDestinationsProvider = {
                        order.add("provider")
                        emptySet()
                    },
                )

            assertTrue(core.initialize(config).isSuccess)
            assertEquals(listOf("provider", "wire"), order)
        }

    @Test
    fun `initialize - provider failure is tolerated and delivery wiring still happens`() =
        runBlocking {
            val runtime = mockk<PythonRnsRuntime>()
            var wireCalls = 0
            every { runtime.isRunning } returns false
            every { runtime.start(config) } just Runs
            every { runtime.lxmRouter } returns checkNotNull(PyObject.getInstance(0x53L))
            every {
                runtime.wireEventBridge(any(), any(), any(), any(), any(), any())
            } answers {
                wireCalls++
            }
            val core =
                PythonRnsCore(
                    runtime,
                    events,
                    blockedDestinationsProvider = { throw IllegalStateException("DB unavailable") },
                )

            assertTrue(core.initialize(config).isSuccess)
            assertEquals(1, wireCalls)
        }
}
