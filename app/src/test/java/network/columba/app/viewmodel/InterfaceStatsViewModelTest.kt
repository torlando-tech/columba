package network.columba.app.viewmodel

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import app.cash.turbine.test
import network.columba.app.R
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.repository.InterfaceRepository
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.service.InterfaceConfigManager
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Unit tests for InterfaceStatsViewModel.
 * Tests interface loading, stats polling, and state management.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InterfaceStatsViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var savedStateHandle: SavedStateHandle
    private lateinit var interfaceRepository: InterfaceRepository
    private lateinit var rnsBackend: RnsBackend
    private lateinit var reticulumProtocol: RnsTransportAdmin
    private lateinit var capabilitiesFlow: MutableStateFlow<BackendCapabilities>
    private lateinit var rnodeAvailableFlow: MutableStateFlow<Boolean>
    private lateinit var configManager: InterfaceConfigManager
    private lateinit var context: Context
    private lateinit var usbManager: UsbManager

    private val testRNodeEntity =
        InterfaceEntity(
            id = 1L,
            name = "Test RNode",
            type = "RNode",
            enabled = true,
            configJson =
                """{"connection_mode":"classic","target_device_name":"RNode A1B2",""" +
                    """"frequency":915000000,"bandwidth":125000,"spreading_factor":7,""" +
                    """"tx_power":17,"coding_rate":5,"mode":"full"}""",
            displayOrder = 0,
        )

    private val testTcpClientEntity =
        InterfaceEntity(
            id = 2L,
            name = "Test TCP Client",
            type = "TCPClient",
            enabled = true,
            configJson = """{"target_host":"192.168.1.100","target_port":4242,"mode":"full"}""",
            displayOrder = 1,
        )

    private val testUsbRNodeEntity =
        InterfaceEntity(
            id = 3L,
            name = "Test USB RNode",
            type = "RNode",
            enabled = true,
            configJson = """{"connection_mode":"usb","usb_device_id":123,"frequency":915000000,"bandwidth":125000,"spreading_factor":7,"tx_power":17,"coding_rate":5,"mode":"full"}""",
            displayOrder = 2,
        )

    @Suppress("NoRelaxedMocks") // Android Context/UsbManager and protocols with many unused methods
    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        InterfaceStatsViewModel.ioDispatcher = testDispatcher

        // Disable background operations during tests
        InterfaceStatsViewModel.enableStatsPolling = false
        InterfaceStatsViewModel.enableReconnectSignalObserver = false

        interfaceRepository = mockk(relaxed = true)
        rnsBackend = mockk(relaxed = true)
        reticulumProtocol = mockk(relaxed = true)
        capabilitiesFlow = MutableStateFlow(rnodeBatteryCapabilities(true))
        rnodeAvailableFlow = MutableStateFlow(true)
        every { rnsBackend.capabilities } returns capabilitiesFlow
        every { reticulumProtocol.rnodeAvailableFlow } returns rnodeAvailableFlow
        configManager = mockk(relaxed = true)
        context = mockk(relaxed = true)
        usbManager = mockk(relaxed = true)

        every { context.getSystemService(Context.USB_SERVICE) } returns usbManager
        every { usbManager.deviceList } returns HashMap()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()

        // Restore defaults for other tests
        InterfaceStatsViewModel.ioDispatcher = Dispatchers.IO
        InterfaceStatsViewModel.enableStatsPolling = true
        InterfaceStatsViewModel.enableReconnectSignalObserver = true
    }

    private fun rnodeBatteryCapabilities(supported: Boolean): BackendCapabilities =
        BackendCapabilities.UNKNOWN.copy(
            interfaces =
                BackendCapabilities.InterfaceCaps(
                    hotReloadInterfaces = false,
                    rnodeBatteryReporting =
                        if (supported) {
                            BackendCapabilities.Support.FULL
                        } else {
                            BackendCapabilities.Support.UNSUPPORTED
                        },
                ),
        )

    private fun createViewModel(interfaceId: Long): InterfaceStatsViewModel {
        savedStateHandle = SavedStateHandle(mapOf("interfaceId" to interfaceId))
        return InterfaceStatsViewModel(
            savedStateHandle = savedStateHandle,
            interfaceRepository = interfaceRepository,
            rnsBackend = rnsBackend,
            transportAdmin = reticulumProtocol,
            configManager = configManager,
            context = context,
        )
    }

    // ========== Initialization Tests ==========

    @Test
    fun pollOnlyWithVisibleOwners() = runTest {
        InterfaceStatsViewModel.enableStatsPolling = true
        coEvery { interfaceRepository.getInterfaceByIdOnce(2L) } returns testTcpClientEntity
        var reads = 0
        coEvery { reticulumProtocol.getInterfaceStats(any()) } answers {
            reads++
            mapOf("online" to true)
        }
        val vm = createViewModel(2L)
        val owner = Any()
        try {
            advanceTimeBy(600_000)
            assertEquals(0, reads)
            vm.presentation.setResumed(owner, true)
            advanceTimeBy(1)
            assertEquals(1, reads)
            assertTrue(vm.state.value.isOnline)
            vm.presentation.setResumed(this, true)
            vm.presentation.setResumed(owner, false)
            advanceTimeBy(1_000)
            assertEquals(2, reads)
            vm.presentation.setResumed(this, false)
            advanceTimeBy(600_000)
            assertEquals(2, reads)
            vm.presentation.setResumed(this, true)
            advanceTimeBy(1)
            assertEquals(3, reads)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `initial state has isLoading true`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity

            val viewModel = createViewModel(1L)

            // Initial state before any processing
            assertTrue(viewModel.state.value.isLoading)
        }

    @Test
    fun `invalid interface ID sets error message`() =
        runTest {
            val viewModel = createViewModel(-1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isLoading)
                assertEquals(UiMessage.Text(R.string.iface_stats_invalid_id), state.errorMessage)
            }
        }

    // ========== Interface Loading Tests ==========

    @Test
    fun `loadInterface sets interface entity on success`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isLoading)
                assertNull(state.errorMessage)
                assertEquals(testRNodeEntity.id, state.interfaceId)
                assertEquals(testRNodeEntity.name, state.interfaceName)
                assertEquals(testRNodeEntity.type, state.interfaceType)
                assertEquals(testRNodeEntity.enabled, state.interfaceEnabled)
            }
        }

    @Test
    fun `loadInterface sets error when interface not found`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(99L) } returns null
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(99L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isLoading)
                assertEquals(UiMessage.Text(R.string.iface_stats_not_found), state.errorMessage)
            }
        }

    @Test
    fun `loadInterface handles exception`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } throws RuntimeException("Database error")

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                // The first item can still be the initial loading state when
                // the poll cycle lands late: wait for the error to arrive.
                var state = awaitItem()
                withTimeout(5_000) {
                    while (state.errorMessage == null) {
                        state = awaitItem()
                    }
                }
                assertFalse(state.isLoading)
                assertEquals(
                    UiMessage.Text(R.string.iface_stats_load_failed, listOf("Database error")),
                    state.errorMessage,
                )
            }
        }

    // ========== Config Parsing Tests ==========

    @Test
    fun `RNode config is parsed correctly`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("classic", state.connectionMode)
                assertEquals("RNode A1B2", state.targetDeviceName)
                assertEquals(915000000L, state.frequency)
                assertEquals(125000, state.bandwidth)
                assertEquals(7, state.spreadingFactor)
                assertEquals(17, state.txPower)
                assertEquals(5, state.codingRate)
                assertEquals("full", state.interfaceMode)
            }
        }

    @Test
    fun `TCPClient config is parsed correctly`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(2L) } returns testTcpClientEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(2L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("192.168.1.100", state.tcpHost)
                assertEquals(4242, state.tcpPort)
                assertEquals("full", state.interfaceMode)
            }
        }

    @Test
    fun `USB RNode config parses usb_device_id`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(3L) } returns testUsbRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(3L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("usb", state.connectionMode)
                assertEquals(123, state.usbDeviceId)
            }
        }

    @Test
    fun `invalid JSON returns empty parsed config`() =
        runTest {
            val invalidEntity = testRNodeEntity.copy(configJson = "not valid json")
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns invalidEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                // Should have defaults/nulls but not crash
                assertNull(state.frequency)
                assertNull(state.bandwidth)
            }
        }

    // ========== Stats Refresh Tests ==========

    @Test
    fun `refreshStats updates online status`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf(
                    "online" to true,
                    "rxb" to 1000L,
                    "txb" to 500L,
                )

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow loadInterface to complete
            viewModel.refreshStats() // Manually refresh stats since polling is disabled

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.isOnline)
                assertEquals(1000L, state.rxBytes)
                assertEquals(500L, state.txBytes)
            }
        }

    @Test
    fun `refreshStats records cumulative counters for traffic chart`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(2L) } returns testTcpClientEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test TCP Client") } returnsMany
                listOf(
                    mapOf("online" to true, "rxb" to 100L, "txb" to 200L),
                    mapOf("online" to true, "rxb" to 150L, "txb" to 225L),
                )

            val viewModel = createViewModel(2L)
            advanceTimeBy(1100)
            viewModel.refreshStats()
            viewModel.refreshStats()

            assertEquals(2, viewModel.state.value.trafficHistory.size)
            assertEquals(100L, viewModel.state.value.trafficHistory.first().rxBytes)
            assertEquals(225L, viewModel.state.value.trafficHistory.last().txBytes)
        }

    @Test
    fun `refreshStats converts direct RNS bit rates once`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(2L) } returns testTcpClientEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test TCP Client") } returns
                mapOf(
                    "online" to true,
                    "rxb" to 100L,
                    "txb" to 200L,
                    "rxs" to 8000.0,
                    "txs" to 4000.0,
                    "rx_rate_available" to true,
                    "tx_rate_available" to true,
                    "observed_at_ms" to 1234L,
                )

            val viewModel = createViewModel(2L)
            advanceTimeBy(1100)
            viewModel.refreshStats()

            val point = viewModel.state.value.trafficHistory.single()
            assertEquals(1_000f, point.rxBytesPerSec)
            assertEquals(500f, point.txBytesPerSec)
            assertEquals(1234L, point.timestamp)
        }

    @Test
    fun `refreshStats distinguishes measured zero from unsupported rates`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(2L) } returns testTcpClientEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test TCP Client") } returnsMany
                listOf(
                    mapOf(
                        "online" to true,
                        "rxb" to 100L,
                        "txb" to 200L,
                        "rxs" to 0.0,
                        "txs" to 0.0,
                        "rx_rate_available" to true,
                        "tx_rate_available" to true,
                        "observed_at_ms" to 1000L,
                    ),
                    mapOf(
                        "online" to true,
                        "rxb" to 100L,
                        "txb" to 200L,
                        "rxs" to 0.0,
                        "txs" to 0.0,
                        "rx_rate_available" to false,
                        "tx_rate_available" to false,
                        "observed_at_ms" to 2000L,
                    ),
                )

            val viewModel = createViewModel(2L)
            advanceTimeBy(1100)
            viewModel.refreshStats()
            viewModel.refreshStats()

            val points = viewModel.state.value.trafficHistory
            assertEquals(0f, points[0].rxBytesPerSec)
            assertEquals(0f, points[0].txBytesPerSec)
            assertNull(points[1].rxBytesPerSec)
            assertNull(points[1].txBytesPerSec)
        }

    @Test
    fun `refreshStats updates RSSI for online RNode`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf(
                    "online" to true,
                    "rxb" to 0L,
                    "txb" to 0L,
                )
            every { configManager.getRNodeRssi() } returns -75

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow loadInterface to complete
            viewModel.refreshStats() // Manually refresh stats since polling is disabled

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(-75, state.rssi)
            }
        }

    @Test
    fun `rnode battery is stored when positive`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf(
                    "online" to true,
                    "rxb" to 0L,
                    "txb" to 0L,
                )
            coEvery { reticulumProtocol.getRNodeBattery() } returns 82

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow loadInterface to complete
            viewModel.refreshStats()

            assertEquals(82, viewModel.state.value.rnodeBattery)
        }

    @Test
    fun `rnode battery is null for absent sentinel`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf(
                    "online" to true,
                    "rxb" to 0L,
                    "txb" to 0L,
                )
            coEvery { reticulumProtocol.getRNodeBattery() } returns -1

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow loadInterface to complete
            viewModel.refreshStats()

            assertNull(viewModel.state.value.rnodeBattery)
        }

    @Test
    fun `rnode battery is not read when reporting capability is unsupported`() =
        runTest {
            capabilitiesFlow.value = rnodeBatteryCapabilities(false)
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf("online" to true, "rxb" to 0L, "txb" to 0L)
            coEvery { reticulumProtocol.getRNodeBattery() } returns 82

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100)
            viewModel.refreshStats()

            assertNull(viewModel.state.value.rnodeBattery)
            coVerify(exactly = 0) { reticulumProtocol.getRNodeBattery() }
        }

    @Test
    fun `rnode battery is not read while provider reports no available RNode`() =
        runTest {
            rnodeAvailableFlow.value = false
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf("online" to true, "rxb" to 0L, "txb" to 0L)
            coEvery { reticulumProtocol.getRNodeBattery() } returns 82

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100)
            viewModel.refreshStats()

            assertNull(viewModel.state.value.rnodeBattery)
            coVerify(exactly = 0) { reticulumProtocol.getRNodeBattery() }
        }

    @Test
    fun `rnode availability drop clears stale battery once without further reads`() =
        runTest {
            InterfaceStatsViewModel.enableStatsPolling = true
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf("online" to true, "rxb" to 0L, "txb" to 0L)
            coEvery { reticulumProtocol.getRNodeBattery() } returns 82

            val viewModel = createViewModel(1L)
            try {
                viewModel.presentation.setResumed(this, true)
                advanceTimeBy(1)
                assertEquals(82, viewModel.state.value.rnodeBattery)
                coVerify(exactly = 1) { reticulumProtocol.getRNodeBattery() }

                rnodeAvailableFlow.value = false
                advanceTimeBy(1)
                assertNull(viewModel.state.value.rnodeBattery)
                advanceTimeBy(10_000)
                assertNull(viewModel.state.value.rnodeBattery)
                coVerify(exactly = 1) { reticulumProtocol.getRNodeBattery() }
            } finally {
                viewModel.viewModelScope.cancel()
            }
        }

    @Test
    fun `rnode availability drop during delayed battery response does not restore stale battery`() =
        runTest {
            InterfaceStatsViewModel.enableStatsPolling = true
            val batteryStarted = CompletableDeferred<Unit>()
            val releaseBattery = CompletableDeferred<Unit>()
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf("online" to true, "rxb" to 0L, "txb" to 0L)
            coEvery { reticulumProtocol.getRNodeBattery() } coAnswers {
                batteryStarted.complete(Unit)
                releaseBattery.await()
                82
            }

            val viewModel = createViewModel(1L)
            try {
                viewModel.presentation.setResumed(this, true)
                advanceTimeBy(1)
                batteryStarted.await()
                rnodeAvailableFlow.value = false
                advanceTimeBy(1)
                assertNull(viewModel.state.value.rnodeBattery)
                releaseBattery.complete(Unit)
                advanceTimeBy(1)
                assertNull(viewModel.state.value.rnodeBattery)
                coVerify(exactly = 1) { reticulumProtocol.getRNodeBattery() }
            } finally {
                releaseBattery.complete(Unit)
                viewModel.viewModelScope.cancel()
            }
        }

    @Test
    fun `refreshStats does not set RSSI if value is too low`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats("Test RNode") } returns
                mapOf(
                    "online" to true,
                    "rxb" to 0L,
                    "txb" to 0L,
                )
            every { configManager.getRNodeRssi() } returns -150 // Below -100 threshold

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertNull(state.rssi)
            }
        }

    @Test
    fun `refreshStats handles null interface stats`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isOnline)
                assertEquals(0L, state.rxBytes)
                assertEquals(0L, state.txBytes)
            }
        }

    // ========== Toggle Enabled Tests ==========

    @Test
    fun `toggleEnabled updates interface enabled state`() =
        runTest {
            var toggleEnabledCalled = false
            var toggledId: Long? = null
            var toggledEnabled: Boolean? = null
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null
            coEvery { interfaceRepository.toggleInterfaceEnabled(any(), any()) } answers {
                toggleEnabledCalled = true
                toggledId = firstArg()
                toggledEnabled = secondArg()
            }

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            // Verify initial state
            assertTrue(
                viewModel.state.value.interfaceEnabled,
            )

            // Toggle to disabled
            viewModel.toggleEnabled()
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            assertTrue("toggleInterfaceEnabled should be called", toggleEnabledCalled)
            assertEquals(1L, toggledId)
            assertEquals(false, toggledEnabled)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.interfaceEnabled)
            }
        }

    @Test
    fun `toggleEnabled does nothing if no interface entity`() =
        runTest {
            var toggleEnabledCalled = false
            coEvery { interfaceRepository.getInterfaceByIdOnce(99L) } returns null
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null
            coEvery { interfaceRepository.toggleInterfaceEnabled(any(), any()) } answers {
                toggleEnabledCalled = true
            }

            val viewModel = createViewModel(99L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.toggleEnabled()
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            // Should not call repository
            assertFalse("toggleInterfaceEnabled should not be called", toggleEnabledCalled)
        }

    // ========== Signal Reconnecting Tests ==========

    @Test
    fun `signalReconnecting resets connecting state`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.signalReconnecting()

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.isConnecting)
            }
        }

    // ========== USB Permission Tests ==========

    @Test
    fun `needsUsbPermission is false when not in USB mode`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns
                mapOf(
                    "online" to false,
                    "rxb" to 0L,
                    "txb" to 0L,
                )

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.needsUsbPermission)
            }
        }

    @Test
    fun `needsUsbPermission is true when USB device lacks permission`() =
        runTest {
            val mockDevice = mockk<UsbDevice>()
            every { mockDevice.deviceId } returns 123
            every { usbManager.deviceList } returns hashMapOf("device" to mockDevice)
            every { usbManager.hasPermission(mockDevice) } returns false

            coEvery { interfaceRepository.getInterfaceByIdOnce(3L) } returns testUsbRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns
                mapOf(
                    "online" to false,
                    "rxb" to 0L,
                    "txb" to 0L,
                )

            val viewModel = createViewModel(3L)
            advanceTimeBy(1100) // Allow loadInterface to complete
            viewModel.refreshStats() // Manually refresh stats since polling is disabled

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.needsUsbPermission)
            }
        }

    @Test
    fun `needsUsbPermission is false when device not found`() =
        runTest {
            every { usbManager.deviceList } returns HashMap()

            coEvery { interfaceRepository.getInterfaceByIdOnce(3L) } returns testUsbRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns
                mapOf(
                    "online" to false,
                    "rxb" to 0L,
                    "txb" to 0L,
                )

            val viewModel = createViewModel(3L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.needsUsbPermission)
            }
        }

    @Test
    fun `requestUsbPermission does nothing without usbDeviceId`() =
        runTest {
            var requestPermissionCalled = false
            val entityWithoutUsbId =
                testUsbRNodeEntity.copy(
                    configJson = """{"connection_mode":"usb","frequency":915000000}""",
                )
            coEvery { interfaceRepository.getInterfaceByIdOnce(3L) } returns entityWithoutUsbId
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null
            every { usbManager.requestPermission(any<UsbDevice>(), any()) } answers {
                requestPermissionCalled = true
            }

            val viewModel = createViewModel(3L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.requestUsbPermission()
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            // Should not interact with USB manager for permission
            assertFalse("requestPermission should not be called without usbDeviceId", requestPermissionCalled)
        }

    // ========== TCPServer Config Parsing Test ==========

    @Test
    fun `TCPServer config is parsed correctly`() =
        runTest {
            val tcpServerEntity =
                InterfaceEntity(
                    id = 4L,
                    name = "Test TCP Server",
                    type = "TCPServer",
                    enabled = true,
                    configJson = """{"listen_ip":"0.0.0.0","listen_port":5000,"mode":"gateway"}""",
                    displayOrder = 3,
                )
            coEvery { interfaceRepository.getInterfaceByIdOnce(4L) } returns tcpServerEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(4L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("0.0.0.0", state.tcpHost)
                assertEquals(5000, state.tcpPort)
                assertEquals("gateway", state.interfaceMode)
            }
        }

    // ========== Unknown Interface Type Test ==========

    @Test
    fun `unknown interface type returns default mode`() =
        runTest {
            val unknownEntity =
                InterfaceEntity(
                    id = 5L,
                    name = "Unknown Interface",
                    type = "SomeNewType",
                    enabled = true,
                    configJson = """{"mode":"roaming"}""",
                    displayOrder = 4,
                )
            coEvery { interfaceRepository.getInterfaceByIdOnce(5L) } returns unknownEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns null

            val viewModel = createViewModel(5L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("roaming", state.interfaceMode)
            }
        }

    // ========== Connecting State Tests ==========

    @Test
    fun `isConnecting is true for enabled offline interface that was never online`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns
                mapOf(
                    "online" to false,
                    "rxb" to 0L,
                    "txb" to 0L,
                )

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow loadInterface to complete
            viewModel.refreshStats() // Manually refresh stats since polling is disabled

            viewModel.state.test {
                val state = awaitItem()
                // Initially shows connecting since interface was never online
                assertTrue(state.isConnecting)
            }
        }

    @Test
    fun `isConnecting is false for disabled interface`() =
        runTest {
            val disabledEntity = testRNodeEntity.copy(enabled = false)
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns disabledEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns
                mapOf(
                    "online" to false,
                    "rxb" to 0L,
                    "txb" to 0L,
                )

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isConnecting)
            }
        }

    @Test
    fun `isConnecting is false for online interface`() =
        runTest {
            coEvery { interfaceRepository.getInterfaceByIdOnce(1L) } returns testRNodeEntity
            coEvery { reticulumProtocol.getInterfaceStats(any()) } returns
                mapOf(
                    "online" to true,
                    "rxb" to 0L,
                    "txb" to 0L,
                )

            val viewModel = createViewModel(1L)
            advanceTimeBy(1100) // Allow one poll cycle (1000ms + buffer)

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isConnecting)
            }
        }
}
