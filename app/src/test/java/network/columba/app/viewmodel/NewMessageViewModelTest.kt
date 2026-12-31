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
import kotlinx.coroutines.flow.MutableStateFlow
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
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.IdentityRepository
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

    private val active = MutableStateFlow<LocalIdentityEntity?>(null)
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
        val identities = mockk<IdentityRepository>()
        every { identities.activeIdentity } returns active
        viewModel = NewMessageViewModel(announceRepository, rnsCore, transportAdmin, identities)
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
    fun `switching saved identity clears pending lookup and replaces the offline share address`() =
        runTest {
            val first = LocalIdentityEntity(identityHash, "One", destinationHash, "", createdTimestamp = 1, lastUsedTimestamp = 1, isActive = true)
            active.value = first
            runCurrent()
            assertEquals(destinationHash, viewModel.address.value)
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } coAnswers { awaitCancellation() }
            every { announceRepository.getAnnounceFlowByAspect(any(), "lxmf.delivery") } returns emptyFlow<Announce>()
            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            viewModel.searchNetwork(destinationHash)
            runCurrent()
            assertEquals(PeerSearchQueryState.NetworkRequesting, viewModel.uiState.value.queryState)

            active.value = first.copy(identityHash = "12".repeat(16), destinationHash = "34".repeat(16))
            advanceUntilIdle()
            assertEquals("34".repeat(16), viewModel.address.value)
            assertEquals(PeerSearchUiState(), viewModel.uiState.value)
            active.value = null
            advanceUntilIdle()
            assertNull(viewModel.address.value)
        }

    @Test
    fun `queryBelowMinimum_staysIdle`() =
        runTest {
            viewModel.onQueryChange("a")
            advanceUntilIdle()

            assertEquals("a", viewModel.uiState.value.query)
            assertEquals(PeerSearchQueryState.Idle, viewModel.uiState.value.queryState)
            coVerify(exactly = 0) { announceRepository.searchAnnouncesByAspects(any(), any(), any()) }
            coVerify(exactly = 0) { announceRepository.findAnnounceByDestinationHashAndAspect(any(), "lxmf.delivery") }
            coVerify(exactly = 0) { announceRepository.findAnnounceByIdentityHash(any(), "lxmf.delivery") }
        }

    @Test
    fun `nameQuery_emitsPreviewRowsCappedAtEightByRepositoryLimit`() =
        runTest {
            val expected = (0 until 8).map { index -> announce("%032x".format(index), "Peer $index") }
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns flowOf(expected)

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.NameMatches(expected),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) }
        }

    @Test
    fun `nameQuery_noResults_emitsEmptyNameMatches`() =
        runTest {
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `noResults_recordsOnlineTopLevelConnectedInterfaces`() =
        runTest {
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())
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
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
            assertEquals(
                listOf(
                    PeerSearchConnectedInterface("Local", "AutoInterface"),
                    PeerSearchConnectedInterface("Pixel", "AndroidBLEInterface"),
                    PeerSearchConnectedInterface("Radio", "ColumbaRNodeInterface"),
                ),
                viewModel.uiState.value.connectedInterfaces,
            )
        }

    @Test
    fun `noResults_marksConnectedInterfacesUnavailableWhenSnapshotFails`() =
        runTest {
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } throws IllegalStateException("binder unavailable")

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
            assertNull(viewModel.uiState.value.connectedInterfaces)
        }

    @Test
    fun `noResults_publishesResultBeforeInterfaceSnapshotCompletes`() =
        runTest {
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } coAnswers { awaitCancellation() }

            viewModel.onQueryChange("golden")
            runCurrent()
            advanceTimeBy(200L)
            runCurrent()

            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
            assertNull(viewModel.uiState.value.connectedInterfaces)

            advanceUntilIdle()
            assertNull(viewModel.uiState.value.connectedInterfaces)
        }

    @Test
    fun `searchNetworkTimeout_publishesFailureBeforeInterfaceSnapshotCompletes`() =
        runTest {
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } coAnswers { awaitCancellation() }
            every { announceRepository.getAnnounceFlowByAspect(any(), "lxmf.delivery") } returns emptyFlow<Announce>()
            coEvery { transportAdmin.getInterfaceStatusSnapshot() } coAnswers { awaitCancellation() }

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            runCurrent()
            advanceTimeBy(20_001L)
            runCurrent()

            assertEquals(
                PeerSearchQueryState.NetworkRequestFailed(destinationHash, null, timedOut = true),
                viewModel.uiState.value.queryState,
            )
            assertNull(viewModel.uiState.value.connectedInterfaces)

            advanceUntilIdle()
            assertNull(viewModel.uiState.value.connectedInterfaces)
        }

    @Test
    fun `noResults_refreshesConnectedInterfacesWhenInterfaceStatusChanges`() =
        runTest {
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())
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
                listOf(PeerSearchConnectedInterface("Local", "AutoInterface")),
                viewModel.uiState.value.connectedInterfaces,
            )

            interfaceStatusSnapshotFlow.emit("{}")
            advanceUntilIdle()

            assertEquals(
                listOf(PeerSearchConnectedInterface("Pixel", "AndroidBLEInterface")),
                viewModel.uiState.value.connectedInterfaces,
            )
            coVerify(exactly = 2) { transportAdmin.getInterfaceStatusSnapshot() }
        }

    @Test
    fun `resolvedResults_doNotRefreshConnectedInterfacesOnStatusChanges`() =
        runTest {
            val expected = listOf(announce("01".repeat(16), "Peer"))
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns
                flowOf(expected)

            viewModel.onQueryChange("golden")
            advanceUntilIdle()
            assertEquals(PeerSearchQueryState.NameMatches(expected), viewModel.uiState.value.queryState)
            assertNull(viewModel.uiState.value.connectedInterfaces)

            interfaceStatusSnapshotFlow.emit("{}")
            advanceUntilIdle()

            assertEquals(PeerSearchQueryState.NameMatches(expected), viewModel.uiState.value.queryState)
            assertNull(viewModel.uiState.value.connectedInterfaces)
            coVerify(exactly = 0) { transportAdmin.getInterfaceStatusSnapshot() }
        }

    @Test
    fun `hexNoMatch_recordsConnectedInterfaces`() =
        runTest {
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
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
                PeerSearchQueryState.HashNotFound(destinationHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )
            assertEquals(
                listOf(PeerSearchConnectedInterface("Local", "AutoInterface")),
                viewModel.uiState.value.connectedInterfaces,
            )
        }

    @Test
    fun `nameQuery_debounced`() =
        runTest {
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())

            viewModel.onQueryChange("golden")
            runCurrent()
            advanceTimeBy(199)
            coVerify(exactly = 0) { announceRepository.searchAnnouncesByAspects(any(), any(), any()) }
            advanceTimeBy(1)
            runCurrent()
            coVerify(exactly = 1) { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) }
            advanceUntilIdle()
            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `nameQuery_flowUpdatesLive`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val first = announce("01".repeat(16), "First Peer")
            val second = announce("02".repeat(16), "Second Peer")
            every { announceRepository.searchAnnouncesByAspects("golden", listOf("lxmf.delivery"), 8) } returns
                flow {
                    emit(listOf(first))
                    gate.await()
                    emit(listOf(second))
                }

            viewModel.onQueryChange("golden")
            advanceUntilIdle()
            assertEquals(
                PeerSearchQueryState.NameMatches(listOf(first)),
                viewModel.uiState.value.queryState,
            )

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                PeerSearchQueryState.NameMatches(listOf(second)),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `staleNamePreviewDoesNotReplaceNewerQueryResult`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val stale = announce("01".repeat(16), "Stale Peer")
            val fresh = announce("02".repeat(16), "Fresh Peer")
            every { announceRepository.searchAnnouncesByAspects("old", listOf("lxmf.delivery"), 8) } returns
                flow {
                    emit(emptyList())
                    gate.await()
                    emit(listOf(stale))
                }
            every { announceRepository.searchAnnouncesByAspects("new", listOf("lxmf.delivery"), 8) } returns flowOf(listOf(fresh))

            viewModel.onQueryChange("old")
            advanceTimeBy(200)
            runCurrent()
            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )

            viewModel.onQueryChange("new")
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertEquals(PeerSearchQueryState.Idle, viewModel.uiState.value.queryState)

            advanceTimeBy(200)
            runCurrent()
            assertEquals(
                PeerSearchQueryState.NameMatches(listOf(fresh)),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `staleHashResolutionDoesNotReplaceNewerNameLookup`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val stale = announce(destinationHash)
            val fresh = announce("02".repeat(16), "Fresh Peer")
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } coAnswers {
                gate.await()
                stale
            }
            every { announceRepository.searchAnnouncesByAspects("new", listOf("lxmf.delivery"), 8) } returns flowOf(listOf(fresh))

            viewModel.onQueryChange(destinationHash)
            advanceTimeBy(200)
            runCurrent()
            viewModel.onQueryChange("new")
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertEquals(PeerSearchQueryState.Idle, viewModel.uiState.value.queryState)

            advanceTimeBy(200)
            runCurrent()
            assertEquals(
                PeerSearchQueryState.NameMatches(listOf(fresh)),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `queryChange_clearsStaleActionableStateImmediately`() =
        runTest {
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            every { announceRepository.searchAnnouncesByAspects("new", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            assertEquals(
                PeerSearchQueryState.HashNotFound(destinationHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )

            viewModel.onQueryChange("new")
            assertEquals(PeerSearchQueryState.Idle, viewModel.uiState.value.queryState)

            viewModel.searchNetwork(destinationHash)
            assertEquals(PeerSearchQueryState.Idle, viewModel.uiState.value.queryState)
            coVerify(exactly = 0) { rnsCore.requestPath(any()) }

            advanceUntilIdle()
            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `hexDestinationMatch_resolvesDestinationKind`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns announce

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { announceRepository.findAnnounceByIdentityHash(any(), "lxmf.delivery") }
        }

    @Test
    fun `hexIdentityMatch_resolvesIdentityKind`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns announce

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(
                    kind = PeerSearchHashKind.IDENTITY_HASH,
                    announce = announce,
                    identityHash = identityHash,
                ),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") }
        }

    @Test
    fun `destinationMatchWinsWhenBothMatch`() =
        runTest {
            val destinationAnnounce = announce(destinationHash, "Destination Peer")
            val identityAnnounce = announce(identityHash, "Identity Peer")
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery") } returns destinationAnnounce
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns identityAnnounce

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, destinationAnnounce),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { announceRepository.findAnnounceByIdentityHash(any(), "lxmf.delivery") }
        }

    @Test
    fun `hexNoMatch_emitsHashNotFound`() =
        runTest {
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashNotFound(identityHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery") }
            coVerify { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") }
        }

    @Test
    fun `hexWithSurroundingSpaces_normalized`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns announce

            viewModel.onQueryChange(" $destinationHash ")
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") }
        }

    @Test
    fun `nonHexThirtyTwoChars_treatedAsNameQuery`() =
        runTest {
            val query = "z".repeat(32)
            val announce = announce(destinationHash)
            every { announceRepository.searchAnnouncesByAspects(query, listOf("lxmf.delivery"), 8) } returns flowOf(listOf(announce))

            viewModel.onQueryChange(query)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.NameMatches(listOf(announce)),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { announceRepository.findAnnounceByDestinationHashAndAspect(any(), "lxmf.delivery") }
            coVerify(exactly = 0) { announceRepository.findAnnounceByIdentityHash(any(), "lxmf.delivery") }
        }

    @Test
    fun `searchNetwork_resolvesWhenAnnounceLands`() =
        runTest {
            val announce = announce(destinationHash)
            val derivedHash = deliveryDestination(destinationHash)
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getAnnounceFlowByAspect(destinationHash, "lxmf.delivery") } returns flowOf(announce)
            every { announceRepository.getAnnounceFlowByAspect(derivedHash, "lxmf.delivery") } returns emptyFlow<Announce>()

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            assertEquals(
                PeerSearchQueryState.HashNotFound(destinationHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )

            viewModel.searchNetwork(destinationHash)
            assertEquals(PeerSearchQueryState.NetworkRequesting, viewModel.uiState.value.queryState)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, announce),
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
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getAnnounceFlowByAspect(identityHash, "lxmf.delivery") } returns emptyFlow<Announce>()
            every { announceRepository.getAnnounceFlowByAspect(derivedHash, "lxmf.delivery") } returns flowOf(announce)

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()
            viewModel.searchNetwork(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(
                    kind = PeerSearchHashKind.IDENTITY_HASH,
                    announce = announce,
                    identityHash = identityHash,
                ),
                viewModel.uiState.value.queryState,
            )
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) }
        }

    @Test
    fun `searchNetwork_notFoundWhenFlowsCompleteWithoutAnnounce`() =
        runTest {
            val derivedHash = deliveryDestination(destinationHash)
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getAnnounceFlowByAspect(any(), "lxmf.delivery") } returns emptyFlow<Announce>()

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashNotFound(destinationHash, networkSearched = true),
                viewModel.uiState.value.queryState,
            )
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) }
        }

    @Test
    fun `searchNetwork_failureSurfacesMessage`() =
        runTest {
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.failure(Exception("no route"))
            every { announceRepository.getAnnounceFlowByAspect(any(), "lxmf.delivery") } returns emptyFlow<Announce>()

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.NetworkRequestFailed(destinationHash, "no route"),
                viewModel.uiState.value.queryState,
            )
            assertEquals(
                emptyList<PeerSearchConnectedInterface>(),
                viewModel.uiState.value.connectedInterfaces,
            )
        }

    @Test
    fun `searchNetwork_timeoutDuringRequestPath_surfacesRetryableFailure`() =
        runTest {
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } coAnswers { awaitCancellation() }
            every { announceRepository.getAnnounceFlowByAspect(any(), "lxmf.delivery") } returns emptyFlow<Announce>()

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            viewModel.searchNetwork(destinationHash)
            runCurrent()
            assertEquals(PeerSearchQueryState.NetworkRequesting, viewModel.uiState.value.queryState)

            advanceTimeBy(20_000L)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.NetworkRequestFailed(destinationHash, null, timedOut = true),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `searchNetwork_resolvesBeforeSiblingPathRequestCompletes`() =
        runTest {
            val derivedHash = deliveryDestination(identityHash)
            val announce = announce(derivedHash)
            val siblingGate = CompletableDeferred<Unit>()
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(LxstDestination.hexToBytes(identityHash)) } returns Result.success(Unit)
            coEvery { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) } coAnswers {
                siblingGate.await()
                Result.success(Unit)
            }
            every { announceRepository.getAnnounceFlowByAspect(identityHash, "lxmf.delivery") } returns emptyFlow<Announce>()
            every { announceRepository.getAnnounceFlowByAspect(derivedHash, "lxmf.delivery") } returns flowOf(announce)

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()
            viewModel.searchNetwork(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(
                    kind = PeerSearchHashKind.IDENTITY_HASH,
                    announce = announce,
                    identityHash = identityHash,
                ),
                viewModel.uiState.value.queryState,
            )
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) }
        }

    @Test
    fun `searchNetwork_timeoutDuringAnnounceWait_reportsHashNotFound`() =
        runTest {
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getAnnounceFlowByAspect(any(), "lxmf.delivery") } returns
                flow<Announce> { awaitCancellation() }

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            viewModel.searchNetwork(destinationHash)
            runCurrent()
            assertEquals(PeerSearchQueryState.NetworkRequesting, viewModel.uiState.value.queryState)

            advanceTimeBy(20_000L)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashNotFound(destinationHash, networkSearched = true, timedOut = true),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `searchNetwork_partialPathFailureWithNoAnnounce_reportsHashNotFound`() =
        runTest {
            val derivedHash = deliveryDestination(destinationHash)
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(LxstDestination.hexToBytes(destinationHash)) } returns Result.success(Unit)
            coEvery { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) } returns Result.failure(Exception("no route"))
            every { announceRepository.getAnnounceFlowByAspect(any(), "lxmf.delivery") } returns
                flow<Announce> { awaitCancellation() }

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()
            viewModel.searchNetwork(destinationHash)
            runCurrent()

            advanceTimeBy(20_000L)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashNotFound(destinationHash, networkSearched = true, timedOut = true),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `searchNetwork_ignoresHashForDifferentCurrentQuery`() =
        runTest {
            every { announceRepository.searchAnnouncesByAspects("peer", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())

            viewModel.onQueryChange("peer")
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)

            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { rnsCore.requestPath(any()) }
        }

    @Test
    fun `queryChange_cancelsInFlightNetworkSearch`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            coEvery { announceRepository.findAnnounceByDestinationHashAndAspect(destinationHash, "lxmf.delivery") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(destinationHash, "lxmf.delivery") } returns null
            coEvery { rnsCore.requestPath(any()) } coAnswers {
                try {
                    gate.await()
                } catch (_: CancellationException) {
                }
                Result.failure(Exception("cancelled"))
            }
            every { announceRepository.getAnnounceFlowByAspect(any(), "lxmf.delivery") } returns emptyFlow<Announce>()
            every { announceRepository.searchAnnouncesByAspects("new", listOf("lxmf.delivery"), 8) } returns flowOf(emptyList())

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            runCurrent()
            assertEquals(PeerSearchQueryState.NetworkRequesting, viewModel.uiState.value.queryState)

            viewModel.onQueryChange("new")
            advanceUntilIdle()
            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                PeerSearchQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }
}
