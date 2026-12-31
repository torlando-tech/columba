package network.columba.app.rns.backend.kt

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import network.columba.app.rns.api.BackendCapabilities
import network.reticulum.interfaces.rnode.RNodeInterface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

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
    ): RNodeInterface =
        mockk {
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

    @Test
    fun `the backend says it reports RNode battery`() {
        assertEquals(
            BackendCapabilities.Support.FULL,
            NATIVE_CAPABILITIES.interfaces.rnodeBatteryReporting,
        )
    }
}
