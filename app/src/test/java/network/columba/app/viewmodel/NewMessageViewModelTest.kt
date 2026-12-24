@file:Suppress("IgnoredReturnValue")

package network.columba.app.viewmodel

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.util.LxstDestination
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NewMessageViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var announceRepository: AnnounceRepository
    private lateinit var rnsCore: RnsCore
    private lateinit var transportAdmin: RnsTransportAdmin
    private lateinit var viewModel: NewMessageViewModel
    private val interfaceStatusFlow = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val interfaceStatusSnapshotFlow = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val interfaceStatusChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    private val identityHash = "ab".repeat(16)
    private val destinationHash = "cd".repeat(16)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        announceRepository = mockk()
        rnsCore = mockk()
        transportAdmin = mockk()
        every { transportAdmin.interfaceStatusFlow } returns interfaceStatusFlow.asSharedFlow()
        every { transportAdmin.interfaceStatusSnapshotFlow } returns interfaceStatusSnapshotFlow.asSharedFlow()
        every { transportAdmin.interfaceStatusChanged } returns interfaceStatusChanged.asSharedFlow()
        coEvery { transportAdmin.getInterfaceStatusSnapshot() } returns emptyList()
        viewModel = NewMessageViewModel(announceRepository, rnsCore, transportAdmin)
    }

    @After
    fun tearDown() {
        if (::viewModel.isInitialized) {
            viewModel.viewModelScope.cancel()
        }
        Dispatchers.resetMain()
    }

    private fun announce(
        hash: String,
        peerName: String = "Peer",
    ) = Announce(
        destinationHash = hash,
        peerName = peerName,
        publicKey = ByteArray(16),
        appData = null,
        hops = 1,
        lastSeenTimestamp = 1_700_000_000_000L,
        nodeType = "PEER",
        aspect = "lxmf.delivery",
    )

    private fun deliveryDestination(identityHashHex: String): String = LxstDestination.deliveryDestinationHashFromNormalizedIdentity(identityHashHex)

    @Test
    fun `queryBelowMinimum_staysIdle`() =
        runTest {
            viewModel.onQueryChange("a")
            advanceUntilIdle()

            assertEquals("a", viewModel.uiState.value.query)
            assertEquals(NewMessageQueryState.Idle, viewModel.uiState.value.queryState)
            coVerify(exactly = 0) { announceRepository.searchLxmfDeliveryAnnounces(any(), any()) }
            coVerify(exactly = 0) { announceRepository.findLxmfDeliveryByDestinationHash(any()) }
            coVerify(exactly = 0) { announceRepository.findLxmfByIdentityHash(any()) }
        }

    @Test
    fun `nameQuery_emitsPreviewRowsCappedAtEightByRepositoryLimit`() =
        runTest {
            val expected = (0 until 8).map { index -> announce("%032x".format(index), "Peer $index") }
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns flowOf(expected)

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NameMatches(expected),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) }
        }

    @Test
    fun `nameQuery_noResults_emitsEmptyNameMatches`() =
        runTest {
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns flowOf(emptyList())

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `noResults_recordsOnlineTopLevelConnectedInterfaces`() =
        runTest {
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns flowOf(emptyList())
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } returns
                listOf(
                    mapOf(
                        "name" to "Local",
                        "type" to "Local",
                        "interface_class" to "AutoInterface",
                        "online" to true,
                        "parent_name" to "",
                    ),
                    mapOf(
                        "name" to "wlan0/fe80::1",
                        "type" to "AutoInterfacePeer",
                        "interface_class" to "AutoInterfacePeer",
                        "online" to true,
                        "parent_name" to "Local",
                    ),
                    mapOf(
                        "name" to "Pixel",
                        "type" to "Pixel",
                        "interface_class" to "AndroidBLEInterface",
                        "online" to true,
                    ),
                    mapOf(
                        "name" to "Home",
                        "type" to "Home",
                        "interface_class" to "TCPClientInterface",
                        "online" to false,
                    ),
                    mapOf(
                        "name" to "Radio",
                        "type" to "Radio",
                        "interface_class" to "ColumbaRNodeInterface",
                        "online" to true,
                        "parent_name" to "",
                    ),
                    mapOf(
                        "name" to "Local",
                        "type" to "Local",
                        "interface_class" to "AutoInterface",
                        "online" to true,
                        "parent_name" to "",
                    ),
                )

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
            assertEquals(
                listOf(
                    NewMessageConnectedInterface("Local", "AutoInterface"),
                    NewMessageConnectedInterface("Pixel", "AndroidBLEInterface"),
                    NewMessageConnectedInterface("Radio", "ColumbaRNodeInterface"),
                ),
                viewModel.uiState.value.connectedInterfaces,
            )
        }

    @Test
    fun `noResults_marksConnectedInterfacesUnavailableWhenSnapshotFails`() =
        runTest {
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns flowOf(emptyList())
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } throws IllegalStateException("binder unavailable")

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
            assertNull(viewModel.uiState.value.connectedInterfaces)
        }

    @Test
    fun `noResults_publishesResultBeforeInterfaceSnapshotCompletes`() =
        runTest {
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns flowOf(emptyList())
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } coAnswers { awaitCancellation() }

            viewModel.onQueryChange("golden")
            runCurrent()
            advanceTimeBy(200L)
            runCurrent()

            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
            assertNull(viewModel.uiState.value.connectedInterfaces)

            advanceUntilIdle()
            assertNull(viewModel.uiState.value.connectedInterfaces)
        }

    @Test
    fun `searchNetworkTimeout_publishesFailureBeforeInterfaceSnapshotCompletes`() =
        runTest {
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } coAnswers { awaitCancellation() }
            every { announceRepository.getLxmfDeliveryAnnounceFlow(any()) } returns emptyFlow<Announce>()
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } coAnswers { awaitCancellation() }

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            runCurrent()
            advanceTimeBy(20_001L)
            runCurrent()

            assertEquals(
                NewMessageQueryState.NetworkRequestFailed(destinationHash, null),
                viewModel.uiState.value.queryState,
            )
            assertNull(viewModel.uiState.value.connectedInterfaces)

            advanceUntilIdle()
            assertNull(viewModel.uiState.value.connectedInterfaces)
        }

    @Test
    fun `noResults_refreshesConnectedInterfacesWhenInterfaceStatusChanges`() =
        runTest {
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns flowOf(emptyList())
            val snapshots =
                mutableListOf(
                    listOf(
                        mapOf(
                            "name" to "Local",
                            "interface_class" to "AutoInterface",
                            "online" to true,
                        ),
                    ),
                    listOf(
                        mapOf(
                            "name" to "Pixel",
                            "interface_class" to "AndroidBLEInterface",
                            "online" to true,
                        ),
                    ),
                )
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } coAnswers {
                snapshots.removeAt(0)
            }

            viewModel.onQueryChange("golden")
            advanceUntilIdle()
            assertEquals(
                listOf(NewMessageConnectedInterface("Local", "AutoInterface")),
                viewModel.uiState.value.connectedInterfaces,
            )

            interfaceStatusSnapshotFlow.emit("{}")
            advanceUntilIdle()

            assertEquals(
                listOf(NewMessageConnectedInterface("Pixel", "AndroidBLEInterface")),
                viewModel.uiState.value.connectedInterfaces,
            )
            coVerify(exactly = 2) { transportAdmin.getInterfaceStatusSnapshot() }
        }

    @Test
    fun `resolvedResults_doNotRefreshConnectedInterfacesOnStatusChanges`() =
        runTest {
            val expected = listOf(announce("01".repeat(16), "Peer"))
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns
                flowOf(expected)

            viewModel.onQueryChange("golden")
            advanceUntilIdle()
            assertEquals(NewMessageQueryState.NameMatches(expected), viewModel.uiState.value.queryState)
            assertNull(viewModel.uiState.value.connectedInterfaces)

            interfaceStatusSnapshotFlow.emit("{}")
            advanceUntilIdle()

            assertEquals(NewMessageQueryState.NameMatches(expected), viewModel.uiState.value.queryState)
            assertNull(viewModel.uiState.value.connectedInterfaces)
            coVerify(exactly = 0) { transportAdmin.getInterfaceStatusSnapshot() }
        }

    @Test
    fun `hexNoMatch_recordsConnectedInterfaces`() =
        runTest {
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } returns
                listOf(
                    mapOf(
                        "name" to "Local",
                        "type" to "Local",
                        "interface_class" to "AutoInterface",
                        "online" to true,
                    ),
                )

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashNotFound(destinationHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )
            assertEquals(
                listOf(NewMessageConnectedInterface("Local", "AutoInterface")),
                viewModel.uiState.value.connectedInterfaces,
            )
        }

    @Test
    fun `nameQuery_debounced`() =
        runTest {
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns flowOf(emptyList())

            viewModel.onQueryChange("golden")
            runCurrent()
            advanceTimeBy(199)
            coVerify(exactly = 0) { announceRepository.searchLxmfDeliveryAnnounces(any(), any()) }
            advanceTimeBy(1)
            runCurrent()
            coVerify(exactly = 1) { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) }
            advanceUntilIdle()
            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `nameQuery_flowUpdatesLive`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val first = announce("01".repeat(16), "First Peer")
            val second = announce("02".repeat(16), "Second Peer")
            every { announceRepository.searchLxmfDeliveryAnnounces("golden", 8) } returns
                flow {
                    emit(listOf(first))
                    gate.await()
                    emit(listOf(second))
                }

            viewModel.onQueryChange("golden")
            advanceUntilIdle()
            assertEquals(
                NewMessageQueryState.NameMatches(listOf(first)),
                viewModel.uiState.value.queryState,
            )

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                NewMessageQueryState.NameMatches(listOf(second)),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `staleNamePreviewDoesNotReplaceNewerQueryResult`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val stale = announce("01".repeat(16), "Stale Peer")
            val fresh = announce("02".repeat(16), "Fresh Peer")
            every { announceRepository.searchLxmfDeliveryAnnounces("old", 8) } returns
                flow {
                    emit(emptyList())
                    gate.await()
                    emit(listOf(stale))
                }
            every { announceRepository.searchLxmfDeliveryAnnounces("new", 8) } returns flowOf(listOf(fresh))

            viewModel.onQueryChange("old")
            advanceTimeBy(200)
            runCurrent()
            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )

            viewModel.onQueryChange("new")
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertEquals(NewMessageQueryState.Idle, viewModel.uiState.value.queryState)

            advanceTimeBy(200)
            runCurrent()
            assertEquals(
                NewMessageQueryState.NameMatches(listOf(fresh)),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `staleHashResolutionDoesNotReplaceNewerNameLookup`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val stale = announce(destinationHash)
            val fresh = announce("02".repeat(16), "Fresh Peer")
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } coAnswers {
                gate.await()
                stale
            }
            every { announceRepository.searchLxmfDeliveryAnnounces("new", 8) } returns flowOf(listOf(fresh))

            viewModel.onQueryChange(destinationHash)
            advanceTimeBy(200)
            runCurrent()
            viewModel.onQueryChange("new")
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertEquals(NewMessageQueryState.Idle, viewModel.uiState.value.queryState)

            advanceTimeBy(200)
            runCurrent()
            assertEquals(
                NewMessageQueryState.NameMatches(listOf(fresh)),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `queryChange_clearsStaleActionableStateImmediately`() =
        runTest {
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            every { announceRepository.searchLxmfDeliveryAnnounces("new", 8) } returns flowOf(emptyList())

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            assertEquals(
                NewMessageQueryState.HashNotFound(destinationHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )

            viewModel.onQueryChange("new")
            assertEquals(NewMessageQueryState.Idle, viewModel.uiState.value.queryState)

            viewModel.searchNetwork(destinationHash)
            assertEquals(NewMessageQueryState.Idle, viewModel.uiState.value.queryState)
            coVerify(exactly = 0) { rnsCore.requestPath(any()) }

            advanceUntilIdle()
            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `hexDestinationMatch_resolvesDestinationKind`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns announce

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashResolved(NewMessageHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { announceRepository.findLxmfByIdentityHash(any()) }
        }

    @Test
    fun `hexIdentityMatch_resolvesIdentityKind`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(identityHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(identityHash) } returns announce

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashResolved(NewMessageHashKind.IDENTITY_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.findLxmfByIdentityHash(identityHash) }
        }

    @Test
    fun `destinationMatchWinsWhenBothMatch`() =
        runTest {
            val destinationAnnounce = announce(destinationHash, "Destination Peer")
            val identityAnnounce = announce(identityHash, "Identity Peer")
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(identityHash) } returns destinationAnnounce
            coEvery { announceRepository.findLxmfByIdentityHash(identityHash) } returns identityAnnounce

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashResolved(NewMessageHashKind.DESTINATION_HASH, destinationAnnounce),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { announceRepository.findLxmfByIdentityHash(any()) }
        }

    @Test
    fun `hexNoMatch_emitsHashNotFound`() =
        runTest {
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(identityHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(identityHash) } returns null

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashNotFound(identityHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.findLxmfDeliveryByDestinationHash(identityHash) }
            coVerify { announceRepository.findLxmfByIdentityHash(identityHash) }
        }

    @Test
    fun `hexWithSurroundingSpaces_normalized`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns announce

            viewModel.onQueryChange(" $destinationHash ")
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashResolved(NewMessageHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) }
        }

    @Test
    fun `nonHexThirtyTwoChars_treatedAsNameQuery`() =
        runTest {
            val query = "z".repeat(32)
            val announce = announce(destinationHash)
            every { announceRepository.searchLxmfDeliveryAnnounces(query, 8) } returns flowOf(listOf(announce))

            viewModel.onQueryChange(query)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NameMatches(listOf(announce)),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { announceRepository.findLxmfDeliveryByDestinationHash(any()) }
            coVerify(exactly = 0) { announceRepository.findLxmfByIdentityHash(any()) }
        }

    @Test
    fun `searchNetwork_resolvesWhenAnnounceLands`() =
        runTest {
            val announce = announce(destinationHash)
            val derivedHash = deliveryDestination(destinationHash)
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getLxmfDeliveryAnnounceFlow(destinationHash) } returns flowOf(announce)
            every { announceRepository.getLxmfDeliveryAnnounceFlow(derivedHash) } returns emptyFlow<Announce>()

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            assertEquals(
                NewMessageQueryState.HashNotFound(destinationHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )

            viewModel.searchNetwork(destinationHash)
            assertEquals(NewMessageQueryState.NetworkRequesting, viewModel.uiState.value.queryState)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashResolved(NewMessageHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(destinationHash)) }
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) }
        }

    @Test
    fun `searchNetwork_resolvesIdentityHashFromDerivedDeliveryDestination`() =
        runTest {
            val derivedHash = deliveryDestination(identityHash)
            val announce = announce(derivedHash)
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(identityHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(identityHash) } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getLxmfDeliveryAnnounceFlow(identityHash) } returns emptyFlow<Announce>()
            every { announceRepository.getLxmfDeliveryAnnounceFlow(derivedHash) } returns flowOf(announce)

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()
            viewModel.searchNetwork(identityHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashResolved(NewMessageHashKind.IDENTITY_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) }
        }

    @Test
    fun `searchNetwork_notFoundWhenFlowsCompleteWithoutAnnounce`() =
        runTest {
            val derivedHash = deliveryDestination(destinationHash)
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getLxmfDeliveryAnnounceFlow(any()) } returns emptyFlow<Announce>()

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashNotFound(destinationHash, networkSearched = true),
                viewModel.uiState.value.queryState,
            )
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) }
        }

    @Test
    fun `searchNetwork_failureSurfacesMessage`() =
        runTest {
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.failure(Exception("no route"))
            every { announceRepository.getLxmfDeliveryAnnounceFlow(any()) } returns emptyFlow<Announce>()

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NetworkRequestFailed(destinationHash, "no route"),
                viewModel.uiState.value.queryState,
            )
            assertEquals(
                emptyList<NewMessageConnectedInterface>(),
                viewModel.uiState.value.connectedInterfaces,
            )
        }

    @Test
    fun `searchNetwork_timeoutDuringRequestPath_surfacesRetryableFailure`() =
        runTest {
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } coAnswers { awaitCancellation() }
            every { announceRepository.getLxmfDeliveryAnnounceFlow(any()) } returns emptyFlow<Announce>()

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            viewModel.searchNetwork(destinationHash)
            runCurrent()
            assertEquals(NewMessageQueryState.NetworkRequesting, viewModel.uiState.value.queryState)

            advanceTimeBy(20_000L)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NetworkRequestFailed(destinationHash, null),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `searchNetwork_resolvesBeforeSiblingPathRequestCompletes`() =
        runTest {
            val derivedHash = deliveryDestination(identityHash)
            val announce = announce(derivedHash)
            val siblingGate = CompletableDeferred<Unit>()
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(identityHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(identityHash) } returns null
            coEvery { rnsCore.requestPath(LxstDestination.hexToBytes(identityHash)) } returns Result.success(Unit)
            coEvery { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) } coAnswers {
                siblingGate.await()
                Result.success(Unit)
            }
            every { announceRepository.getLxmfDeliveryAnnounceFlow(identityHash) } returns emptyFlow<Announce>()
            every { announceRepository.getLxmfDeliveryAnnounceFlow(derivedHash) } returns flowOf(announce)

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()
            viewModel.searchNetwork(identityHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashResolved(NewMessageHashKind.IDENTITY_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) }
        }

    @Test
    fun `searchNetwork_timeoutDuringAnnounceWait_reportsHashNotFound`() =
        runTest {
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getLxmfDeliveryAnnounceFlow(any()) } returns
                flow<Announce> { awaitCancellation() }

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            viewModel.searchNetwork(destinationHash)
            runCurrent()
            assertEquals(NewMessageQueryState.NetworkRequesting, viewModel.uiState.value.queryState)

            advanceTimeBy(20_000L)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashNotFound(destinationHash, networkSearched = true),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `searchNetwork_partialPathFailureWithNoAnnounce_reportsHashNotFound`() =
        runTest {
            val derivedHash = deliveryDestination(destinationHash)
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(LxstDestination.hexToBytes(destinationHash)) } returns Result.success(Unit)
            coEvery { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) } returns Result.failure(Exception("no route"))
            every { announceRepository.getLxmfDeliveryAnnounceFlow(any()) } returns
                flow<Announce> { awaitCancellation() }

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            viewModel.searchNetwork(destinationHash)
            runCurrent()

            advanceTimeBy(20_000L)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashNotFound(destinationHash, networkSearched = true),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `searchNetwork_ignoresHashForDifferentCurrentQuery`() =
        runTest {
            every { announceRepository.searchLxmfDeliveryAnnounces("peer", 8) } returns flowOf(emptyList())

            viewModel.onQueryChange("peer")
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)

            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { rnsCore.requestPath(any()) }
        }

    @Test
    fun `queryChange_cancelsInFlightNetworkSearch`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            coEvery { announceRepository.findLxmfDeliveryByDestinationHash(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } coAnswers {
                try {
                    gate.await()
                } catch (_: CancellationException) {
                }
                Result.failure(Exception("cancelled"))
            }
            every { announceRepository.getLxmfDeliveryAnnounceFlow(any()) } returns emptyFlow<Announce>()
            every { announceRepository.searchLxmfDeliveryAnnounces("new", 8) } returns flowOf(emptyList())

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            runCurrent()
            assertEquals(NewMessageQueryState.NetworkRequesting, viewModel.uiState.value.queryState)

            viewModel.onQueryChange("new")
            advanceUntilIdle()
            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }
}
