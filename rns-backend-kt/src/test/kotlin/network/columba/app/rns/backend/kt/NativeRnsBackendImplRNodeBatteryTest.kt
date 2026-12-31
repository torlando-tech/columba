package network.columba.app.rns.backend.kt

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.model.ReticulumConfig
import network.reticulum.interfaces.rnode.RNodeInterface
import network.reticulum.transport.InterfaceRef
import network.reticulum.transport.Transport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

/** The battery the RNode reports over `CMD_STAT_BAT` reaches `getRNodeBattery`. */
class NativeRnsBackendImplRNodeBatteryTest {
    @Before
    fun setUp() {
        mockkObject(NativeInterfaceFactory)
    }

    @After
    fun tearDown() {
        unmockkObject(NativeInterfaceFactory)
    }

    private fun rnode(
        state: Int,
        percent: Int,
        online: Boolean = true,
        name: String = "rnode",
    ): RNodeInterface =
        mockk(relaxed = true) {
            every { this@mockk.name } returns name
            every { this@mockk.online } returns MutableStateFlow(online)
            every { rBatteryState } returns state
            every { rBatteryPercent } returns percent
        }

    private fun batteryWith(vararg interfaces: RNodeInterface): Int {
        every { NativeInterfaceFactory.currentInterfaces } returns interfaces.toList()
        return runBlocking { NativeRnsBackendImpl().getRNodeBattery() }
    }

    @Test
    fun `an online RNode that reported a battery is read`() {
        assertEquals(73, batteryWith(rnode(state = 1, percent = 73)))
    }

    @Test
    fun `an empty battery is a reading, not an absence`() {
        assertEquals(0, batteryWith(rnode(state = 1, percent = 0)))
    }

    @Test
    fun `no frame yet, an offline RNode and no RNode are all absent`() {
        assertEquals(-1, batteryWith(rnode(state = 0, percent = 0)))
        assertEquals(-1, batteryWith(rnode(state = 1, percent = 73, online = false)))
        assertEquals(-1, batteryWith())
    }

    private fun row(name: String): InterfaceRef =
        mockk(relaxed = true) {
            every { this@mockk.name } returns name
            every { parentInterface } returns null
        }

    @Test
    fun `each interface row carries its own RNode's battery`() {
        every { NativeInterfaceFactory.currentInterfaces } returns
            listOf(
                rnode(state = 1, percent = 73, name = "handheld"),
                rnode(state = 2, percent = 41, name = "desk"),
                rnode(state = 1, percent = 90, online = false, name = "gone"),
            )
        mockkObject(Transport)
        try {
            every { Transport.getInterfaces() } returns listOf("desk", "gone", "handheld", "tcp").map(::row)

            val rows = runBlocking { NativeRnsBackendImpl().getInterfaceStatusSnapshot() }

            assertEquals(
                mapOf("desk" to 41, "gone" to null, "handheld" to 73, "tcp" to null),
                rows.associate { it["name"] to it["battery"] },
            )
        } finally {
            unmockkObject(Transport)
        }
    }

    @Test
    fun `a start that fails after the RNode is online leaves it unavailable`() {
        val storage = Files.createTempDirectory("columba-rnode-fail").toFile()
        val listener = slot<() -> Unit>()
        val online = rnode(state = 1, percent = 73)
        val backend = NativeRnsBackendImpl()
        var availableBeforeFailure = false
        every { NativeInterfaceFactory.addListener(capture(listener)) } just Runs
        every { NativeInterfaceFactory.syncInterfaces(any()) } answers {
            every { NativeInterfaceFactory.currentInterfaces } returns listOf(online)
            listener.captured.invoke()
            availableBeforeFailure = backend.rnodeAvailableFlow.value
            error("start failed")
        }
        try {
            val result =
                runBlocking {
                    backend.initialize(
                        ReticulumConfig(storagePath = storage.absolutePath, enabledInterfaces = emptyList()),
                    )
                }

            assertTrue(result.isFailure)
            assertTrue(availableBeforeFailure)
            assertFalse(backend.rnodeAvailableFlow.value)
        } finally {
            storage.deleteRecursively()
        }
    }

    @Test
    fun `the backend says it reports RNode battery`() {
        assertEquals(
            BackendCapabilities.Support.FULL,
            NATIVE_CAPABILITIES.interfaces.rnodeBatteryReporting,
        )
    }
}
