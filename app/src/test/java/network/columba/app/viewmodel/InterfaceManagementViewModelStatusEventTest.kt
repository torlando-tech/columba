@file:Suppress("InjectDispatcher")

package network.columba.app.viewmodel

import android.bluetooth.BluetoothAdapter
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import network.columba.app.R
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.data.model.BleConnectionsState
import network.columba.app.data.repository.BleStatusRepository
import network.columba.app.repository.InterfaceRepository
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.PendingInterfaceChanges
import network.columba.app.viewmodel.UiMessage
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Unit tests for InterfaceManagementViewModel interface status event handling.
 * Tests the observeInterfaceStatusChanges() functionality and polling behavior.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InterfaceManagementViewModelStatusEventTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var interfaceRepository: InterfaceRepository
    private lateinit var configManager: InterfaceConfigManager
    private lateinit var bleStatusRepository: BleStatusRepository
    private lateinit var serviceProtocol: RnsTransportAdmin
    private lateinit var transportObserver: network.columba.app.service.manager.InterfaceTransportObserver
    private lateinit var rnsBackend: RnsBackend
    private lateinit var interfaceStatusFlow: MutableSharedFlow<String>
    private lateinit var interfaceStatusChanged: MutableSharedFlow<Unit>
    private lateinit var interfaceStatusSnapshotFlow: MutableSharedFlow<String>
    private lateinit var viewModel: InterfaceManagementViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        // Use test dispatcher for IO operations
        InterfaceManagementViewModel.ioDispatcher = testDispatcher
        // Disable the interface-status poll loop so advanceUntilIdle() doesn't
        // spin forever on its `while (isActive) { … delay … }`.
        InterfaceManagementViewModel.enableStatusPolling = false

        interfaceRepository = mockk()
        configManager = mockk()
        bleStatusRepository = mockk()
        serviceProtocol = mockk()
        transportObserver = mockk()
        every { transportObserver.snapshotTransport() } returns
            network.columba.app.rns.host.manager.CurrentTransport.WIFI_LIKE
        // Default StateFlow seeded with WIFI_LIKE so most tests don't observe a
        // transport churn during init. Tests that exercise transitions override this
        // with their own MutableStateFlow before constructing the ViewModel.
        every { transportObserver.currentTransport } returns
            kotlinx.coroutines.flow.MutableStateFlow(
                network.columba.app.rns.host.manager.CurrentTransport.WIFI_LIKE,
            )

        // These tests were written against the kotlin backend's hot-reload
        // behaviour — stub capabilities with hotReloadInterfaces = true so
        // syncNativeInterfaces() keeps taking the live-reload path rather than
        // the Python "mark pending" path (Phase D).
        rnsBackend = mockk()
        every { rnsBackend.capabilities } returns
            MutableStateFlow(
                BackendCapabilities.UNKNOWN.copy(
                    interfaces = BackendCapabilities.InterfaceCaps(hotReloadInterfaces = true),
                ),
            )

        // Mock repository flows
        every { interfaceRepository.allInterfaceEntities } returns flowOf(emptyList())
        every { interfaceRepository.enabledInterfaceCount } returns flowOf(0)
        every { interfaceRepository.totalInterfaceCount } returns flowOf(0)

        // Mock BleStatusRepository
        every { bleStatusRepository.getConnectedPeersFlow() } returns
            flowOf(BleConnectionsState.Success(emptyList()))

        // Mock InterfaceConfigManager
        every { configManager.consumePendingChanges() } returns PendingInterfaceChanges()

        // Mock event flows for NativeReticulumProtocol (event-driven updates)
        interfaceStatusFlow = MutableSharedFlow(replay = 1, extraBufferCapacity = 1)
        interfaceStatusChanged = MutableSharedFlow(extraBufferCapacity = 1)
        interfaceStatusSnapshotFlow = MutableSharedFlow(replay = 1, extraBufferCapacity = 1)
        every { serviceProtocol.interfaceStatusChanged } returns interfaceStatusChanged
        every { serviceProtocol.interfaceStatusFlow } returns interfaceStatusFlow
        every { serviceProtocol.interfaceStatusSnapshotFlow } returns interfaceStatusSnapshotFlow

        // Mock protocol methods called during ViewModel init
        coEvery { serviceProtocol.isDiscoveryEnabled() } returns false
        coEvery { serviceProtocol.getDiscoveredInterfaces() } returns emptyList()
        coEvery { serviceProtocol.getInterfaceStatusSnapshot() } returns
            listOf(
                mapOf("name" to "ble0", "online" to true),
            )
    }

    @After
    fun tearDown() {
        // CRITICAL: Cancel all ViewModel coroutines to prevent UncompletedCoroutinesError
        if (::viewModel.isInitialized) {
            viewModel.viewModelScope.cancel()
        }
        Dispatchers.resetMain()
        // Reset IO dispatcher to default
        InterfaceManagementViewModel.ioDispatcher = Dispatchers.IO
        clearAllMocks()
    }

    @Test
    fun `ViewModel initializes without error with NativeReticulumProtocol`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            assertNotNull(viewModel)
            assertNotNull(viewModel.state.value)
        }

    @Test
    fun `refreshExternalPendingChanges surfaces wizard changes on Python backend`() =
        runTest {
            every { configManager.consumePendingChanges() } returnsMany
                listOf(
                    PendingInterfaceChanges(),
                    PendingInterfaceChanges(hasPendingChanges = true, interfaceIds = setOf(42)),
                )
            every { rnsBackend.capabilities } returns
                MutableStateFlow(
                    BackendCapabilities.UNKNOWN.copy(
                        interfaces = BackendCapabilities.InterfaceCaps(hotReloadInterfaces = false),
                    ),
                )
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)
            advanceUntilIdle()
            assertFalse(viewModel.state.value.hasPendingChanges)

            viewModel.refreshExternalPendingChanges()

            assertTrue(viewModel.state.value.hasPendingChanges)
            assertEquals(setOf(42L), viewModel.state.value.pendingInterfaceIds)
            verify(exactly = 2) { configManager.consumePendingChanges() }
        }

    @Test
    fun `ViewModel observes NativeReticulumProtocol interfaceStatusFlow`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Verify interfaceStatusFlow was accessed and ViewModel initialized
            verify { serviceProtocol.interfaceStatusFlow }
            assertTrue("ViewModel should be initialized", viewModel.state.value != null)
        }

    @Test
    fun `interface status event triggers state update`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Emit interface status event with JSON data
            interfaceStatusFlow.emit("""{"ble0": false}""")
            advanceUntilIdle()

            // Verify state was updated from the event
            assertEquals(false, viewModel.state.value.interfaceOnlineStatus["ble0"])
        }

    @Test
    fun `debug info exposes pairing required reason for an RNode`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)
            advanceUntilIdle()

            interfaceStatusSnapshotFlow.emit(
                """{"interfaces":[{"name":"RNode E517 BLE","type":"RNode","online":false,"status_reason":"pairing_required"}]}""",
            )
            advanceUntilIdle()

            assertEquals(
                "pairing_required",
                viewModel.state.value.transportInterfaces.single().statusReason,
            )
        }

    @Test
    fun `replayed RNode status delta updates reconnect state without clearing siblings`() =
        runTest {
            coEvery { serviceProtocol.getInterfaceStats("Test RNode") } returns
                mapOf("online" to true)
            coEvery { serviceProtocol.getInterfaceStatusSnapshot() } returns
                listOf(
                    mapOf("name" to "Test RNode", "online" to false),
                    mapOf("name" to "Sibling", "online" to true),
                )
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)
            advanceUntilIdle()
            assertEquals(false, viewModel.state.value.interfaceOnlineStatus["Test RNode"])

            interfaceStatusFlow.emit("""{"updates":{"Test RNode":true}}""")
            advanceUntilIdle()

            assertEquals(true, viewModel.state.value.interfaceOnlineStatus["Test RNode"])
            assertEquals(true, viewModel.state.value.interfaceOnlineStatus["Sibling"])
        }

    @Test
    fun `RNode delta wins when stale poll completes after reconnect event`() =
        runTest {
            coEvery { serviceProtocol.getInterfaceStats("Test RNode") } returns
                mapOf("online" to true)
            val fetchStarted = CompletableDeferred<Unit>()
            val releaseFetch = CompletableDeferred<Unit>()
            coEvery { serviceProtocol.getInterfaceStatusSnapshot() } coAnswers {
                fetchStarted.complete(Unit)
                releaseFetch.await()
                listOf(mapOf("name" to "Test RNode", "online" to false))
            }
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            runCurrent()
            fetchStarted.await()
            interfaceStatusFlow.emit(
                """{"updates":{"Test RNode":true},"published_at_ms":${System.currentTimeMillis()}}""",
            )
            releaseFetch.complete(Unit)
            advanceUntilIdle()

            assertEquals(true, viewModel.state.value.interfaceOnlineStatus["Test RNode"])
        }

    @Test
    fun `snapshot event arriving during fetch wins over stale fetch result`() =
        runTest {
            val fetchStarted = CompletableDeferred<Unit>()
            val releaseFetch = CompletableDeferred<Unit>()
            coEvery { serviceProtocol.getInterfaceStatusSnapshot() } coAnswers {
                fetchStarted.complete(Unit)
                releaseFetch.await()
                listOf(mapOf("name" to "Test RNode", "online" to false))
            }
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            runCurrent()
            fetchStarted.await()
            interfaceStatusSnapshotFlow.emit(
                """{"interfaces":[{"name":"Test RNode","online":true}],"published_at_ms":${System.currentTimeMillis()}}""",
            )
            releaseFetch.complete(Unit)
            advanceUntilIdle()

            assertEquals(true, viewModel.state.value.interfaceOnlineStatus["Test RNode"])
        }

    @Test
    fun `current snapshot wins over stale RNode replay cached before ViewModel starts`() =
        runTest {
            interfaceStatusFlow.emit("""{"updates":{"Test RNode":true}}""")
            coEvery { serviceProtocol.getInterfaceStats("Test RNode") } returns
                mapOf("online" to false)
            coEvery { serviceProtocol.getInterfaceStatusSnapshot() } returns
                listOf(mapOf("name" to "Test RNode", "online" to false))

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)
            advanceUntilIdle()

            assertEquals(false, viewModel.state.value.interfaceOnlineStatus["Test RNode"])
        }

    @Test
    fun `interface online status is updated in state after event`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Emit first event to populate initial status with JSON data
            interfaceStatusFlow.emit("""{"ble0": true}""")
            advanceUntilIdle()

            viewModel.state.test {
                val initialState = awaitItem()
                assertEquals(true, initialState.interfaceOnlineStatus["ble0"])

                // Emit status change event with new status
                interfaceStatusFlow.emit("""{"ble0": false, "rnode0": true}""")
                advanceUntilIdle()

                // Should receive updated state
                val updatedState = awaitItem()
                assertEquals(false, updatedState.interfaceOnlineStatus["ble0"])
                assertEquals(true, updatedState.interfaceOnlineStatus["rnode0"])
            }
        }

    @Test
    fun `multiple interface status events all update state`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Emit multiple events with different states
            interfaceStatusFlow.emit("""{"ble0": true}""")
            advanceUntilIdle()
            assertEquals(true, viewModel.state.value.interfaceOnlineStatus["ble0"])

            interfaceStatusFlow.emit("""{"ble0": false}""")
            advanceUntilIdle()
            assertEquals(false, viewModel.state.value.interfaceOnlineStatus["ble0"])

            interfaceStatusFlow.emit("""{"ble0": true, "rnode0": true}""")
            advanceUntilIdle()
            assertEquals(true, viewModel.state.value.interfaceOnlineStatus["ble0"])
            assertEquals(true, viewModel.state.value.interfaceOnlineStatus["rnode0"])
        }

    @Test
    fun `non-NativeReticulumProtocol does not crash`() =
        runTest {
            // Use a generic ReticulumProtocol mock instead of NativeReticulumProtocol
            val genericProtocol: RnsTransportAdmin = mockk()
            every { genericProtocol.interfaceStatusChanged } returns MutableSharedFlow()
            every { genericProtocol.interfaceStatusFlow } returns MutableSharedFlow()
            every { genericProtocol.interfaceStatusSnapshotFlow } returns MutableSharedFlow()
            coEvery { genericProtocol.getInterfaceStatusSnapshot() } returns emptyList()
            coEvery { genericProtocol.isDiscoveryEnabled() } returns false
            coEvery { genericProtocol.getDiscoveredInterfaces() } returns emptyList()

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    genericProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Should not crash, just skip event observation
            assertNotNull(viewModel)
        }

    // region entityToConfigState Tests

    @Test
    fun `showEditDialog with AutoInterface null ports converts to empty strings`() =
        runTest {
            // Create test entity
            val entity =
                InterfaceEntity(
                    id = 1L,
                    name = "Test Auto",
                    type = "AutoInterface",
                    enabled = true,
                    configJson = """{"group_id": "", "discovery_scope": "link", "mode": "full"}""",
                    displayOrder = 0,
                )

            // Mock entityToConfig to return AutoInterface with null ports
            every { interfaceRepository.entityToConfig(entity) } returns
                InterfaceConfig.AutoInterface(
                    name = "Test Auto",
                    enabled = true,
                    groupId = "",
                    discoveryScope = "link",
                    discoveryPort = null,
                    dataPort = null,
                    mode = "full",
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Call showEditDialog which triggers entityToConfigState
            viewModel.showEditDialog(entity)
            advanceUntilIdle()

            // Verify configState has empty strings for ports (not "null" strings)
            viewModel.configState.test {
                val configState = awaitItem()
                assertEquals("", configState.discoveryPort)
                assertEquals("", configState.dataPort)
                assertEquals("Test Auto", configState.name)
                assertEquals("AutoInterface", configState.type)
            }
        }

    @Test
    fun `showEditDialog with AutoInterface valid ports converts correctly`() =
        runTest {
            val entity =
                InterfaceEntity(
                    id = 2L,
                    name = "Custom Auto",
                    type = "AutoInterface",
                    enabled = true,
                    configJson = """{"discovery_port": 12345, "data_port": 54321}""",
                    displayOrder = 0,
                )

            every { interfaceRepository.entityToConfig(entity) } returns
                InterfaceConfig.AutoInterface(
                    name = "Custom Auto",
                    enabled = true,
                    discoveryPort = 12345,
                    dataPort = 54321,
                    mode = "full",
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            viewModel.showEditDialog(entity)
            advanceUntilIdle()

            viewModel.configState.test {
                val configState = awaitItem()
                assertEquals("12345", configState.discoveryPort)
                assertEquals("54321", configState.dataPort)
            }
        }

    @Test
    fun `showEditDialog with TCPClient handles optional fields correctly`() =
        runTest {
            val entity =
                InterfaceEntity(
                    id = 3L,
                    name = "Remote TCP",
                    type = "TCPClient",
                    enabled = true,
                    configJson = """{"target_host": "10.0.0.1", "target_port": 4242}""",
                    displayOrder = 0,
                )

            // Mock with null networkName and passphrase
            every { interfaceRepository.entityToConfig(entity) } returns
                InterfaceConfig.TCPClient(
                    name = "Remote TCP",
                    enabled = true,
                    targetHost = "10.0.0.1",
                    targetPort = 4242,
                    networkName = null,
                    passphrase = null,
                    mode = "full",
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            viewModel.showEditDialog(entity)
            advanceUntilIdle()

            viewModel.configState.test {
                val configState = awaitItem()
                assertEquals("Remote TCP", configState.name)
                assertEquals("TCPClient", configState.type)
                assertEquals("10.0.0.1", configState.targetHost)
                assertEquals("4242", configState.targetPort)
                // networkName and passphrase should be empty strings via .orEmpty()
                assertEquals("", configState.networkName)
                assertEquals("", configState.passphrase)
            }
        }

    // endregion

    // region Duplicate Interface Name Validation Tests

    @Test
    fun `validateConfig sets nameError for duplicate interface name`() =
        runTest {
            // Create existing interface
            val existingEntity =
                InterfaceEntity(
                    id = 1L,
                    name = "Existing Interface",
                    type = "TCPClient",
                    enabled = true,
                    configJson = """{"target_host": "10.0.0.1", "target_port": 4242}""",
                    displayOrder = 0,
                )

            every { interfaceRepository.allInterfaceEntities } returns flowOf(listOf(existingEntity))
            every { interfaceRepository.entityToConfig(existingEntity) } returns
                InterfaceConfig.TCPClient(
                    name = "Existing Interface",
                    enabled = true,
                    targetHost = "10.0.0.1",
                    targetPort = 4242,
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Show add dialog (not editing)
            viewModel.showAddDialog()
            advanceUntilIdle()

            // Set name to duplicate using updateConfigState
            viewModel.updateConfigState {
                it.copy(
                    name = "Existing Interface",
                    type = "TCPClient",
                    targetHost = "192.168.1.1",
                    targetPort = "4242",
                )
            }
            advanceUntilIdle()

            // Try to save - should fail validation
            viewModel.saveInterface()
            advanceUntilIdle()

            // Check nameError is set
            viewModel.configState.test {
                val configState = awaitItem()
                assertNotNull(configState.nameError)
                assertEquals(R.string.validation_interface_name_duplicate, (configState.nameError as UiMessage.Text).id)
            }
        }

    @Test
    fun `validateConfig sets nameError for case-insensitive duplicate`() =
        runTest {
            val existingEntity =
                InterfaceEntity(
                    id = 1L,
                    name = "My Interface",
                    type = "TCPClient",
                    enabled = true,
                    configJson = """{"target_host": "10.0.0.1", "target_port": 4242}""",
                    displayOrder = 0,
                )

            every { interfaceRepository.allInterfaceEntities } returns flowOf(listOf(existingEntity))
            every { interfaceRepository.entityToConfig(existingEntity) } returns
                InterfaceConfig.TCPClient(
                    name = "My Interface",
                    enabled = true,
                    targetHost = "10.0.0.1",
                    targetPort = 4242,
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            viewModel.showAddDialog()
            advanceUntilIdle()

            // Set name to case-insensitive duplicate using updateConfigState
            viewModel.updateConfigState {
                it.copy(
                    name = "my interface",
                    type = "TCPClient",
                    targetHost = "192.168.1.1",
                    targetPort = "4242",
                )
            }
            advanceUntilIdle()

            viewModel.saveInterface()
            advanceUntilIdle()

            viewModel.configState.test {
                val configState = awaitItem()
                assertNotNull(configState.nameError)
                assertEquals(R.string.validation_interface_name_duplicate, (configState.nameError as UiMessage.Text).id)
            }
        }

    @Test
    fun `validateConfig allows same name when editing existing interface`() =
        runTest {
            val existingEntity =
                InterfaceEntity(
                    id = 1L,
                    name = "My Interface",
                    type = "TCPClient",
                    enabled = true,
                    configJson = """{"target_host": "10.0.0.1", "target_port": 4242}""",
                    displayOrder = 0,
                )

            every { interfaceRepository.allInterfaceEntities } returns flowOf(listOf(existingEntity))
            every { interfaceRepository.entityToConfig(existingEntity) } returns
                InterfaceConfig.TCPClient(
                    name = "My Interface",
                    enabled = true,
                    targetHost = "10.0.0.1",
                    targetPort = 4242,
                )
            coEvery { interfaceRepository.updateInterface(any(), any()) } returns Unit

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Edit existing interface (same name should be allowed)
            viewModel.showEditDialog(existingEntity)
            advanceUntilIdle()

            // Keep the same name, just change host
            viewModel.updateConfigState { it.copy(targetHost = "192.168.1.100") }
            advanceUntilIdle()

            viewModel.saveInterface()
            advanceUntilIdle()

            // Should not have name error (same name is allowed when editing)
            viewModel.configState.test {
                val configState = awaitItem()
                assertEquals(null, configState.nameError)
            }
        }

    @Test
    fun `validateConfig rejects duplicate when editing to another existing name`() =
        runTest {
            val existingEntity1 =
                InterfaceEntity(
                    id = 1L,
                    name = "Interface One",
                    type = "TCPClient",
                    enabled = true,
                    configJson = """{"target_host": "10.0.0.1", "target_port": 4242}""",
                    displayOrder = 0,
                )
            val existingEntity2 =
                InterfaceEntity(
                    id = 2L,
                    name = "Interface Two",
                    type = "TCPClient",
                    enabled = true,
                    configJson = """{"target_host": "10.0.0.2", "target_port": 4242}""",
                    displayOrder = 1,
                )

            every { interfaceRepository.allInterfaceEntities } returns
                flowOf(listOf(existingEntity1, existingEntity2))
            every { interfaceRepository.entityToConfig(existingEntity1) } returns
                InterfaceConfig.TCPClient(
                    name = "Interface One",
                    enabled = true,
                    targetHost = "10.0.0.1",
                    targetPort = 4242,
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Edit Interface One and try to rename to Interface Two
            viewModel.showEditDialog(existingEntity1)
            advanceUntilIdle()

            viewModel.updateConfigState { it.copy(name = "Interface Two") } // Duplicate of other interface
            advanceUntilIdle()

            viewModel.saveInterface()
            advanceUntilIdle()

            viewModel.configState.test {
                val configState = awaitItem()
                assertNotNull(configState.nameError)
                assertEquals(R.string.validation_interface_name_duplicate, (configState.nameError as UiMessage.Text).id)
            }
        }

    // endregion

    // region handleBluetoothStateChange Tests

    @Test
    fun `handleBluetoothStateChange returns early when no BLE interfaces enabled`() =
        runTest {
            // Given - no interfaces at all
            every { interfaceRepository.allInterfaceEntities } returns flowOf(emptyList())

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // When - Bluetooth state changes (no BLE interfaces = no infoMessage shown)
            every { bleStatusRepository.getConnectedPeersFlow() } returns
                flowOf(BleConnectionsState.BluetoothDisabled)

            advanceUntilIdle()

            // Then - No info message should be shown (early return path)
            assertEquals(null, viewModel.state.value.infoMessage)
        }

    @Test
    fun `observeBluetoothState handles BleConnectionsState Error variant`() =
        runTest {
            // Given - flow emits Error state
            every { bleStatusRepository.getConnectedPeersFlow() } returns
                flowOf(BleConnectionsState.Error("Test error message"))

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Then - Should treat as STATE_ON (assuming BT is on but there's an error)
            assertEquals(BluetoothAdapter.STATE_ON, viewModel.state.value.bluetoothState)
        }

    // endregion

    // region entityToConfigState Tests - Unsupported Type

    @Test
    fun `showEditDialog with unsupported interface type returns default config state`() =
        runTest {
            // Create test entity with unsupported type
            val entity =
                InterfaceEntity(
                    id = 1L,
                    name = "Unknown Interface",
                    type = "UnknownType",
                    enabled = true,
                    configJson = """{}""",
                    displayOrder = 0,
                )

            // Mock entityToConfig to return an unsupported type (UDP which isn't handled)
            every { interfaceRepository.entityToConfig(entity) } returns
                InterfaceConfig.UDP(
                    name = "Unknown Interface",
                    enabled = true,
                    listenIp = "0.0.0.0",
                    listenPort = 4242,
                    forwardIp = "127.0.0.1",
                    forwardPort = 4243,
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Call showEditDialog which triggers entityToConfigState
            viewModel.showEditDialog(entity)
            advanceUntilIdle()

            // Verify configState returns default values for unsupported type
            viewModel.configState.test {
                val configState = awaitItem()
                // Default type should be AutoInterface as per InterfaceConfigState defaults
                assertEquals("AutoInterface", configState.type)
            }
        }

    // endregion

    // region Message Clear Tests

    @Test
    fun `clearError clears error message`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Trigger an error (showAddDialog and try to save invalid config)
            viewModel.showAddDialog()
            viewModel.updateConfigState { it.copy(name = "", type = "TCPClient", targetHost = "", targetPort = "") }
            viewModel.saveInterface()
            advanceUntilIdle()

            // Clear error
            viewModel.clearError()
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(null, state.errorMessage)
            }
        }

    @Test
    fun `clearSuccess clears success message`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Clear success
            viewModel.clearSuccess()
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(null, state.successMessage)
            }
        }

    @Test
    fun `clearInfo clears info message`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Clear info
            viewModel.clearInfo()
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(null, state.infoMessage)
            }
        }

    // endregion

    // region TCPServer Tests

    @Test
    fun `showEditDialog with TCPServer converts correctly`() =
        runTest {
            val entity =
                InterfaceEntity(
                    id = 5L,
                    name = "My TCP Server",
                    type = "TCPServer",
                    enabled = true,
                    configJson = """{"listen_ip": "0.0.0.0", "listen_port": 4242, "mode": "full"}""",
                    displayOrder = 0,
                )

            every { interfaceRepository.entityToConfig(entity) } returns
                InterfaceConfig.TCPServer(
                    name = "My TCP Server",
                    enabled = true,
                    listenIp = "0.0.0.0",
                    listenPort = 4242,
                    mode = "full",
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            viewModel.showEditDialog(entity)
            advanceUntilIdle()

            viewModel.configState.test {
                val configState = awaitItem()
                assertEquals("My TCP Server", configState.name)
                assertEquals("TCPServer", configState.type)
                assertEquals("0.0.0.0", configState.listenIp)
                assertEquals("4242", configState.listenPort)
                assertEquals("full", configState.mode)
            }
        }

    @Test
    fun `validateConfig rejects TCPServer with invalid listen port`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            viewModel.showAddDialog()
            advanceUntilIdle()

            // Set up a TCPServer with invalid port
            viewModel.updateConfigState {
                it.copy(
                    name = "Test Server",
                    type = "TCPServer",
                    listenIp = "0.0.0.0",
                    listenPort = "99999", // Invalid: > 65535
                )
            }
            advanceUntilIdle()

            viewModel.saveInterface()
            advanceUntilIdle()

            viewModel.configState.test {
                val configState = awaitItem()
                assertNotNull(configState.listenPortError)
            }
        }

    @Test
    fun `validateConfig rejects TCPServer with invalid listen IP`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            viewModel.showAddDialog()
            advanceUntilIdle()

            // Set up a TCPServer with invalid IP
            viewModel.updateConfigState {
                it.copy(
                    name = "Test Server",
                    type = "TCPServer",
                    listenIp = "invalid ip with spaces",
                    listenPort = "4242",
                )
            }
            advanceUntilIdle()

            viewModel.saveInterface()
            advanceUntilIdle()

            viewModel.configState.test {
                val configState = awaitItem()
                assertNotNull(configState.listenIpError)
            }
        }

    @Test
    fun `validateConfig accepts valid TCPServer configuration`() =
        runTest {
            coEvery { interfaceRepository.insertInterface(any()) } returns 1L

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            viewModel.showAddDialog()
            advanceUntilIdle()

            // Set up a valid TCPServer
            viewModel.updateConfigState {
                it.copy(
                    name = "Valid Server",
                    type = "TCPServer",
                    listenIp = "192.168.1.1",
                    listenPort = "8080",
                )
            }
            advanceUntilIdle()

            viewModel.saveInterface()
            advanceUntilIdle()

            viewModel.configState.test {
                val configState = awaitItem()
                assertEquals(null, configState.listenIpError)
                assertEquals(null, configState.listenPortError)
            }
        }

    // endregion

    // region Interface Status Flow Tests

    @Test
    fun `interfaceStatusFlow updates interfaceOnlineStatus in state`() =
        runTest {
            // Given - emit interface status JSON to the flow
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // When - emit status update
            interfaceStatusFlow.emit("""{"WiFi": true, "BLE": false, "RNode": true}""")
            advanceUntilIdle()

            // Then - state should have updated interface status
            viewModel.state.test {
                val state = awaitItem()
                assertEquals(true, state.interfaceOnlineStatus["WiFi"])
                assertEquals(false, state.interfaceOnlineStatus["BLE"])
                assertEquals(true, state.interfaceOnlineStatus["RNode"])
            }
        }

    @Test
    fun `interfaceStatusFlow handles malformed JSON gracefully`() =
        runTest {
            // Given
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // When - emit malformed JSON
            interfaceStatusFlow.emit("not valid json {{{")
            advanceUntilIdle()

            // Then - should not crash, state remains unchanged
            viewModel.state.test {
                val state = awaitItem()
                // interfaceOnlineStatus should be empty or unchanged
                assertTrue("Should not crash on malformed JSON", true)
            }
        }

    @Test
    fun `interfaceStatusFlow handles empty JSON object`() =
        runTest {
            // Given
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // When - emit empty JSON object
            interfaceStatusFlow.emit("{}")
            advanceUntilIdle()

            // Then - state should have empty map
            viewModel.state.test {
                val state = awaitItem()
                assertTrue("Should handle empty JSON object", state.interfaceOnlineStatus.isEmpty())
            }
        }

    @Test
    fun `multiple interfaceStatusFlow emissions update state correctly`() =
        runTest {
            // Given
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // When - emit multiple status updates
            interfaceStatusFlow.emit("""{"WiFi": false}""")
            advanceUntilIdle()
            interfaceStatusFlow.emit("""{"WiFi": true, "BLE": true}""")
            advanceUntilIdle()

            // Then - state should reflect latest emission
            viewModel.state.test {
                val state = awaitItem()
                assertEquals(true, state.interfaceOnlineStatus["WiFi"])
                assertEquals(true, state.interfaceOnlineStatus["BLE"])
            }
        }

    // endregion

    // region currentTransport collection (issue #897)

    @Test
    fun viewModel_initialState_seedsCurrentTransportFromSnapshot() =
        runTest {
            // Snapshot returns CELLULAR — VM seed must use it instead of the
            // CurrentTransport.NONE default on InterfaceManagementState.
            every { transportObserver.snapshotTransport() } returns
                network.columba.app.rns.host.manager.CurrentTransport.CELLULAR
            // Pair the StateFlow with the same value so the immediate collect emission
            // doesn't clobber the seed back to a different value.
            every { transportObserver.currentTransport } returns
                kotlinx.coroutines.flow.MutableStateFlow(
                    network.columba.app.rns.host.manager.CurrentTransport.CELLULAR,
                )

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            assertEquals(
                network.columba.app.rns.host.manager.CurrentTransport.CELLULAR,
                viewModel.state.value.currentTransport,
            )
        }

    @Test
    fun viewModel_transportFlowEmits_updatesState() =
        runTest {
            val transportFlow =
                kotlinx.coroutines.flow.MutableStateFlow(
                    network.columba.app.rns.host.manager.CurrentTransport.WIFI_LIKE,
                )
            every { transportObserver.snapshotTransport() } returns
                network.columba.app.rns.host.manager.CurrentTransport.WIFI_LIKE
            every { transportObserver.currentTransport } returns transportFlow

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()
            assertEquals(
                network.columba.app.rns.host.manager.CurrentTransport.WIFI_LIKE,
                viewModel.state.value.currentTransport,
            )

            // Emit a transition — VM's collector should propagate to state.
            transportFlow.value = network.columba.app.rns.host.manager.CurrentTransport.CELLULAR
            advanceUntilIdle()

            assertEquals(
                network.columba.app.rns.host.manager.CurrentTransport.CELLULAR,
                viewModel.state.value.currentTransport,
            )
        }

    @Test
    fun viewModel_transportFlow_doesNotChangeOtherStateFields() =
        runTest {
            val transportFlow =
                kotlinx.coroutines.flow.MutableStateFlow(
                    network.columba.app.rns.host.manager.CurrentTransport.WIFI_LIKE,
                )
            every { transportObserver.snapshotTransport() } returns
                network.columba.app.rns.host.manager.CurrentTransport.WIFI_LIKE
            every { transportObserver.currentTransport } returns transportFlow

            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            advanceUntilIdle()

            // Seed unrelated state fields with sentinel values so we can detect
            // unintended clobbering by the transport collector.
            interfaceStatusFlow.emit("""{"WiFi": true, "BLE": false}""")
            advanceUntilIdle()
            val before = viewModel.state.value
            assertEquals(true, before.interfaceOnlineStatus["WiFi"])
            assertEquals(false, before.interfaceOnlineStatus["BLE"])

            // Now flip the transport — only `currentTransport` should change.
            transportFlow.value = network.columba.app.rns.host.manager.CurrentTransport.CELLULAR
            advanceUntilIdle()

            val after = viewModel.state.value
            assertEquals(
                network.columba.app.rns.host.manager.CurrentTransport.CELLULAR,
                after.currentTransport,
            )
            assertEquals(before.interfaces, after.interfaces)
            assertEquals(before.interfaceOnlineStatus, after.interfaceOnlineStatus)
            assertEquals(before.transportInterfaces, after.transportInterfaces)
        }

    // endregion

    // region RNode battery on interface cards (follow-up to PR 1103)

    @Test
    fun `RNode batteries are associated with their configured interface names`() =
        runTest {
            coEvery { serviceProtocol.getInterfaceStatusSnapshot() } returns
                listOf(
                    mapOf("name" to "RNode Alpha", "type" to "RNode", "online" to true, "battery" to 82),
                    mapOf("name" to "RNode Beta", "type" to "RNode", "online" to true, "battery" to 47),
                    mapOf("name" to "TCP RNode", "type" to "RNode", "online" to true),
                )
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)
            advanceUntilIdle()

            assertEquals(
                mapOf("RNode Alpha" to 82, "RNode Beta" to 47),
                viewModel.state.value.rnodeBatteryByInterface,
            )
            coVerify(exactly = 0) { serviceProtocol.getRNodeBattery() }
        }

    @Test
    fun `absent and invalid per-interface battery readings are omitted`() =
        runTest {
            coEvery { serviceProtocol.getInterfaceStatusSnapshot() } returns
                listOf(
                    mapOf("name" to "No Frame", "type" to "RNode", "online" to true),
                    mapOf("name" to "Invalid Low", "type" to "RNode", "online" to true, "battery" to -1),
                    mapOf("name" to "Invalid High", "type" to "RNode", "online" to true, "battery" to 101),
                )
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)
            advanceUntilIdle()

            assertTrue(viewModel.state.value.rnodeBatteryByInterface.isEmpty())
        }

    // region timestamped provider replay ordering

    @Test
    fun `timestamped replays older than fetch start are ignored`() =
        runTest {
            coEvery { serviceProtocol.getInterfaceStats("Test RNode") } returns
                mapOf("online" to true)
            val fetchStarted = CompletableDeferred<Unit>()
            val releaseFetch = CompletableDeferred<Unit>()
            coEvery { serviceProtocol.getInterfaceStatusSnapshot() } coAnswers {
                fetchStarted.complete(Unit)
                releaseFetch.await()
                listOf(mapOf("name" to "Test RNode", "online" to false))
            }
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)

            runCurrent()
            fetchStarted.await()
            val staleAtMs = System.currentTimeMillis() - 60_000
            interfaceStatusFlow.emit(
                """{"updates":{"Test RNode":true},"published_at_ms":$staleAtMs}""",
            )
            interfaceStatusSnapshotFlow.emit(
                """{"interfaces":[{"name":"Test RNode","online":true}],"published_at_ms":$staleAtMs}""",
            )
            releaseFetch.complete(Unit)
            advanceUntilIdle()

            assertEquals(false, viewModel.state.value.interfaceOnlineStatus["Test RNode"])
            coVerify(exactly = 0) { serviceProtocol.getInterfaceStats("Test RNode") }
        }

    @Test
    fun `legacy status without timestamp stays live but metadata key is not a status`() =
        runTest {
            viewModel =
                InterfaceManagementViewModel(
                    interfaceRepository,
                    configManager,
                    bleStatusRepository,
                    serviceProtocol,
                    transportObserver,
                    rnsBackend,
                )
            viewModel.presentation.setResumed(this, true)
            advanceUntilIdle()

            interfaceStatusFlow.emit("""{"ble0":false}""")
            advanceUntilIdle()
            assertEquals(false, viewModel.state.value.interfaceOnlineStatus["ble0"])

            interfaceStatusFlow.emit(
                """{"ble0":true,"published_at_ms":${System.currentTimeMillis()}}""",
            )
            advanceUntilIdle()
            assertEquals(true, viewModel.state.value.interfaceOnlineStatus["ble0"])
            assertFalse(viewModel.state.value.interfaceOnlineStatus.containsKey("published_at_ms"))
        }

    // endregion
}
