package network.columba.app.rns.backend.kt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.ReticulumConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The :reticulum service self-initializes from its config snapshot while the UI
 * process can call initialize() over IPC at the same moment. Both must succeed
 * and leave one running stack — previously the loser threw "Reticulum is already
 * started" and its failure cleanup tore down the winner's stack.
 */
class NativeRnsBackendInitializeRaceTest {
    private lateinit var storage: File
    private lateinit var backend: NativeRnsBackendImpl

    @Before
    fun setUp() {
        storage = Files.createTempDirectory("columba-init-race").toFile()
        backend = NativeRnsBackendImpl()
    }

    @After
    fun tearDown() {
        runBlocking { backend.shutdown() }
        storage.deleteRecursively()
    }

    private fun config(
        interfaces: List<InterfaceConfig> = emptyList(),
    ) = ReticulumConfig(
        storagePath = storage.absolutePath,
        enabledInterfaces = interfaces,
    )

    @Test
    fun `concurrent initialize calls both succeed and leave the stack running`() =
        runBlocking {
            val results =
                List(2) { async(Dispatchers.Default) { backend.initialize(config()) } }.awaitAll()

            results.forEach { assertTrue("initialize failed: ${it.exceptionOrNull()}", it.isSuccess) }
            assertEquals(NetworkStatus.READY, backend.networkStatus.value)
        }

    @Test
    fun `hasActiveTransfers reports idle after initialize`() =
        runBlocking {
            assertTrue(backend.initialize(config()).isSuccess)
            val result = backend.hasActiveTransfers()
            assertTrue("active transfer probe failed: ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals(false, result.getOrNull())
        }

    @Test
    fun `initialize after shutdown starts the stack again`() =
        runBlocking {
            assertTrue(backend.initialize(config()).isSuccess)
            assertTrue(backend.shutdown().isSuccess)
            assertTrue(backend.initialize(config()).isSuccess)
            assertEquals(NetworkStatus.READY, backend.networkStatus.value)
        }

    @Test
    fun `reconnecting RNode preserves configured priority and unchanged warm initialize succeeds`() =
        runBlocking {
            val rnode =
                InterfaceConfig.RNode(
                    name = "prio-rnode",
                    enabled = true,
                    connectionMode = "usb",
                    enableFramebuffer = false,
                )
            val tcp =
                InterfaceConfig.TCPClient(
                    name = "prio-tcp",
                    enabled = true,
                    targetHost = "127.0.0.1",
                    targetPort = 4246,
                )
            val config = config(listOf(rnode, tcp))
            assertTrue("first initialize failed", backend.initialize(config).isSuccess)
            val tcpInterface =
                NativeInterfaceFactory.currentInterfaces.first { it.name == "prio-tcp" }
            assertEquals(
                listOf("prio-rnode", "prio-tcp"),
                NativeInterfaceFactory.currentAppliedInterfaces().map { it.name },
            )

            NativeInterfaceFactory.restartInterface(rnode)

            assertEquals(
                "individual RNode reconnect must not reorder configured priority",
                listOf("prio-rnode", "prio-tcp"),
                NativeInterfaceFactory.currentAppliedInterfaces().map { it.name },
            )
            val warmResult = backend.initialize(config)
            assertTrue("unchanged warm initialize must succeed: ${warmResult.exceptionOrNull()}", warmResult.isSuccess)
            assertSame(
                "healthy TCP interface must not be restarted by the unchanged warm initialize",
                tcpInterface,
                NativeInterfaceFactory.currentInterfaces.first { it.name == "prio-tcp" },
            )
            assertEquals(NetworkStatus.READY, backend.networkStatus.value)
        }

    @Test
    fun `initialize with changed endpoint while running fails conflict and keeps first config`() =
        runBlocking {
            val first =
                config(
                    listOf(
                        InterfaceConfig.TCPClient(
                            name = "route-x",
                            targetHost = "127.0.0.1",
                            targetPort = 4242,
                        ),
                    ),
                )
            val second =
                config(
                    listOf(
                        InterfaceConfig.TCPClient(
                            name = "route-x",
                            targetHost = "127.0.0.1",
                            targetPort = 4243,
                        ),
                    ),
                )

            assertTrue("first initialize failed", backend.initialize(first).isSuccess)

            val secondResult = backend.initialize(second)

            assertTrue("second initialize must not report success", secondResult.isFailure)
            val error = secondResult.exceptionOrNull()
            assertTrue(
                "expected RunningConfigConflict, got $error",
                error is RnsException && error.error is RnsError.RunningConfigConflict,
            )
            assertEquals(NetworkStatus.READY, backend.networkStatus.value)
            assertEquals(
                "running config must remain the first endpoint",
                listOf(4242),
                NativeInterfaceFactory.currentAppliedInterfaces()
                    .filterIsInstance<InterfaceConfig.TCPClient>()
                    .map { it.targetPort },
            )
        }

    @Test
    fun `initialize with matching config while running is a no-op success`() =
        runBlocking {
            val first =
                config(
                    listOf(
                        InterfaceConfig.TCPClient(
                            name = "route-x",
                            targetHost = "127.0.0.1",
                            targetPort = 4242,
                        ),
                    ),
                )
            assertTrue(backend.initialize(first).isSuccess)
            val appliedBefore = NativeInterfaceFactory.currentAppliedInterfaces()

            val secondResult =
                backend.initialize(
                    first.copy(enabledInterfaces = first.enabledInterfaces + InterfaceConfig.AutoInterface(name = "auto-disabled", enabled = false)),
                )

            assertTrue("equivalent config while running must retain the success no-op contract", secondResult.isSuccess)
            assertEquals(appliedBefore, NativeInterfaceFactory.currentAppliedInterfaces())
            assertEquals(NetworkStatus.READY, backend.networkStatus.value)
        }

    @Test
    fun `initialize after removing an enabled interface while running fails conflict`() =
        runBlocking {
            val first =
                config(
                    listOf(
                        InterfaceConfig.TCPClient(name = "route-x", targetHost = "127.0.0.1", targetPort = 4242),
                        InterfaceConfig.TCPClient(name = "route-y", targetHost = "127.0.0.1", targetPort = 4243),
                    ),
                )
            val second =
                config(
                    listOf(
                        InterfaceConfig.TCPClient(name = "route-x", targetHost = "127.0.0.1", targetPort = 4242),
                    ),
                )
            assertTrue(backend.initialize(first).isSuccess)

            val secondResult = backend.initialize(second)

            assertTrue("removed enabled row must conflict", secondResult.isFailure)
            assertTrue(
                secondResult.exceptionOrNull() is RnsException &&
                    (secondResult.exceptionOrNull() as RnsException).error is RnsError.RunningConfigConflict,
            )
            assertEquals(
                listOf(4242, 4243),
                NativeInterfaceFactory.currentAppliedInterfaces()
                    .filterIsInstance<InterfaceConfig.TCPClient>()
                    .map { it.targetPort },
            )
            assertFalse(backend.networkStatus.value is NetworkStatus.SHUTDOWN)
        }
}
