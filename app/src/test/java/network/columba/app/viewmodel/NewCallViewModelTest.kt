@file:Suppress("IgnoredReturnValue")

package network.columba.app.viewmodel

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.util.HashUtils
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.util.LxstDestination
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Verifies the call flow drives the shared [PeerSearchEngine] against the LXST
 * telephony aspect: destination-first resolution, identity derivation, the
 * bounded network race, both-aspect name type-ahead grouped per identity, and
 * the confirmation card gating every dial path. The engine state machine
 * itself is covered by NewMessageViewModelTest through the same pipeline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewCallViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var announceRepository: AnnounceRepository
    private lateinit var rnsCore: RnsCore
    private lateinit var transportAdmin: RnsTransportAdmin
    private lateinit var savedStateHandle: SavedStateHandle
    private lateinit var viewModel: NewCallViewModel

    private val identityHash = "ab".repeat(16)
    private val telephonyHash = "8137b7aa68cce05c931a4ea1634ea1c7"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        announceRepository = mockk()
        rnsCore = mockk()
        transportAdmin =
            mockk {
                every { interfaceStatusFlow } returns MutableSharedFlow<String>().asSharedFlow()
                every { interfaceStatusSnapshotFlow } returns MutableSharedFlow<String>().asSharedFlow()
                every { interfaceStatusChanged } returns MutableSharedFlow<Unit>().asSharedFlow()
            }
        coEvery { transportAdmin.getInterfaceStatusSnapshot() } returns emptyList()
        savedStateHandle = SavedStateHandle()
        viewModel = NewCallViewModel(savedStateHandle, announceRepository, rnsCore, transportAdmin)
    }

    @After
    fun tearDown() {
        if (::viewModel.isInitialized) {
            viewModel.viewModelScope.cancel()
        }
        Dispatchers.resetMain()
    }

    @Test
    fun `raw telephony destination resolves against the telephony aspect`() =
        runTest {
            val announce = announce(telephonyHash)
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(telephonyHash, "lxst.telephony")
            } returns announce

            viewModel.onQueryChange(telephonyHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { announceRepository.findAnnounceByIdentityHash(any(), any()) }
        }

    @Test
    fun `identity hash resolves through the telephony identity lookup`() =
        runTest {
            val derivedHash = telephonyDestination(identityHash)
            val announce = announce(derivedHash)
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxst.telephony")
            } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxst.telephony") } returns announce
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null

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
        }

    @Test
    fun `identity hash with only an lxmf delivery announce synthesizes telephony resolution`() =
        runTest {
            val publicKey = "cd".repeat(16).toByteArray()
            val delivery =
                announce(
                    "11223344556677889900aabbccddeeff",
                    peerName = "Torlando - Columba",
                    aspect = "lxmf.delivery",
                    publicKey = publicKey,
                )
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxst.telephony")
            } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxst.telephony") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns delivery

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(
                    kind = PeerSearchHashKind.IDENTITY_HASH,
                    announce =
                        Announce(
                            destinationHash = telephonyDestination(identityHash),
                            peerName = "",
                            publicKey = publicKey,
                            appData = null,
                            hops = 0,
                            lastSeenTimestamp = 0L,
                            nodeType = "",
                            aspect = "lxst.telephony",
                        ),
                    identityHash = identityHash,
                    lxmfAnnounce = delivery,
                ),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `unknown hash reports not found without a network search`() =
        runTest {
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxst.telephony")
            } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxst.telephony") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery")
            } returns null

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashNotFound(identityHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `searchNetwork races the identity hash and its derived telephony destination`() =
        runTest {
            val derivedHash = telephonyDestination(identityHash)
            val announce = announce(derivedHash)
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxst.telephony")
            } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxst.telephony") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery")
            } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getAnnounceFlowByAspect(identityHash, "lxst.telephony") } returns
                emptyFlow<Announce>()
            every { announceRepository.getAnnounceFlowByAspect(derivedHash, "lxst.telephony") } returns flowOf(announce)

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
    fun `identity resolution pulls the lxmf delivery announce for presentation`() =
        runTest {
            val derivedHash = telephonyDestination(identityHash)
            val telephonyAnnounce = announce(derivedHash)
            val lxmfAnnounce =
                announce("11223344556677889900aabbccddeeff", peerName = "Torlando - Columba", aspect = "lxmf.delivery")
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxst.telephony")
            } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxst.telephony") } returns telephonyAnnounce
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns lxmfAnnounce

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(
                    kind = PeerSearchHashKind.IDENTITY_HASH,
                    announce = telephonyAnnounce,
                    identityHash = identityHash,
                    lxmfAnnounce = lxmfAnnounce,
                ),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") }
        }

    @Test
    fun `name query spans lxmf delivery and telephony aspects`() =
        runTest {
            val announce = announce(telephonyHash)
            every {
                announceRepository.searchAnnouncesByAspects("alice", listOf("lxmf.delivery", "lxst.telephony"), 16)
            } returns flowOf(listOf(announce))

            viewModel.onQueryChange("alice")
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.NameMatches(listOf(announce)),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `name query groups both aspects of one peer into a single row`() =
        runTest {
            val publicKey = "cd".repeat(16).toByteArray()
            val delivery =
                announce(
                    "1111111111111111",
                    peerName = "Relay Alpha",
                    aspect = "lxmf.delivery",
                    publicKey = publicKey,
                )
            val telephony =
                announce(
                    "2222222222222222",
                    peerName = "",
                    aspect = "lxst.telephony",
                    publicKey = publicKey,
                )
            every {
                announceRepository.searchAnnouncesByAspects("relay", listOf("lxmf.delivery", "lxst.telephony"), 16)
            } returns flowOf(listOf(telephony, delivery))

            viewModel.onQueryChange("relay")
            advanceUntilIdle()

            assertEquals(PeerSearchQueryState.NameMatches(listOf(delivery)), viewModel.uiState.value.queryState)
        }

    @Test
    fun `named peers rank above unnamed peers`() =
        runTest {
            val unnamed = announce("3333333333333333", peerName = "", publicKey = "33".repeat(16).toByteArray())
            val named = announce("4444444444444444", peerName = "GoldenBbsNode", publicKey = "44".repeat(16).toByteArray())
            every {
                announceRepository.searchAnnouncesByAspects("node", listOf("lxmf.delivery", "lxst.telephony"), 16)
            } returns flowOf(listOf(unnamed, named))

            viewModel.onQueryChange("node")
            advanceUntilIdle()

            assertEquals(PeerSearchQueryState.NameMatches(listOf(named, unnamed)), viewModel.uiState.value.queryState)
        }

    @Test
    fun `name preview groups duplicate aspects without hiding peers`() =
        runTest {
            val rawRows =
                (1..5).flatMap { index ->
                    val publicKey = ByteArray(16) { index.toByte() }
                    listOf(
                        announce(
                            "delivery-$index",
                            peerName = "Peer $index",
                            aspect = "lxmf.delivery",
                            publicKey = publicKey,
                        ),
                        announce(
                            "telephony-$index",
                            peerName = "",
                            aspect = "lxst.telephony",
                            publicKey = publicKey,
                        ),
                    )
                }
            every {
                announceRepository.searchAnnouncesByAspects("peer", listOf("lxmf.delivery", "lxst.telephony"), 16)
            } returns flowOf(rawRows)

            viewModel.onQueryChange("peer")
            advanceUntilIdle()

            val matches = (viewModel.uiState.value.queryState as PeerSearchQueryState.NameMatches).announces
            assertEquals(10, rawRows.size)
            assertEquals(listOf("Peer 1", "Peer 2", "Peer 3", "Peer 4", "Peer 5"), matches.map { it.peerName })
        }

    @Test
    fun `name preview caps distinct peers at eight`() =
        runTest {
            val deliveries =
                (1..10).map { index ->
                    announce(
                        "delivery-$index",
                        peerName = "Peer $index",
                        aspect = "lxmf.delivery",
                        publicKey = ByteArray(16) { index.toByte() },
                    )
                }
            every {
                announceRepository.searchAnnouncesByAspects("peer", listOf("lxmf.delivery", "lxst.telephony"), 16)
            } returns flowOf(deliveries)

            viewModel.onQueryChange("peer")
            advanceUntilIdle()

            val matches = (viewModel.uiState.value.queryState as PeerSearchQueryState.NameMatches).announces
            assertEquals(8, matches.size)
        }

    @Test
    fun `confirming a peer shows the resolved card over the matches`() =
        runTest {
            val announce = announce(telephonyHash, peerName = "Relay Alpha")
            every {
                announceRepository.searchAnnouncesByAspects("relay", listOf("lxmf.delivery", "lxst.telephony"), 16)
            } returns flowOf(listOf(announce))

            viewModel.onQueryChange("relay")
            advanceUntilIdle()
            viewModel.confirmPeer(announce)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `confirming a delivery representative shows an identity card`() =
        runTest {
            val publicKey = "cd".repeat(16).toByteArray()
            val delivery =
                announce(
                    "1111111111111111",
                    peerName = "Relay Alpha",
                    aspect = "lxmf.delivery",
                    publicKey = publicKey,
                )
            every {
                announceRepository.searchAnnouncesByAspects("relay", listOf("lxmf.delivery", "lxst.telephony"), 16)
            } returns flowOf(listOf(delivery))

            viewModel.onQueryChange("relay")
            advanceUntilIdle()
            viewModel.confirmPeer(delivery)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(
                    kind = PeerSearchHashKind.IDENTITY_HASH,
                    announce = delivery,
                    identityHash = HashUtils.computeIdentityHash(publicKey),
                ),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `editing the query clears the confirmation`() =
        runTest {
            viewModel.confirmPeer(announce(telephonyHash))
            viewModel.onQueryChange("r")
            advanceUntilIdle()

            assertEquals(PeerSearchQueryState.Idle, viewModel.uiState.value.queryState)
        }

    @Test
    fun `editing the query persists it to the saved state handle`() {
        viewModel.onQueryChange(identityHash)

        assertEquals(identityHash, savedStateHandle[NEW_CALL_QUERY_STATE_KEY])
    }

    @Test
    fun `restored query re-resolves after recreation`() =
        runTest {
            val announce = announce(telephonyHash)
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(telephonyHash, "lxst.telephony")
            } returns announce
            savedStateHandle[NEW_CALL_QUERY_STATE_KEY] = telephonyHash
            viewModel.viewModelScope.cancel()
            viewModel = NewCallViewModel(savedStateHandle, announceRepository, rnsCore, transportAdmin)

            advanceUntilIdle()

            assertEquals(telephonyHash, viewModel.uiState.value.query)
            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `call anyway asks which hash kind before dialing an unknown hash`() =
        runTest {
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxst.telephony")
            } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxst.telephony") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery")
            } returns null

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()
            viewModel.callAnyway()
            advanceUntilIdle()

            assertTrue(viewModel.callAnywayPrompt.value)
            assertEquals(
                PeerSearchQueryState.HashNotFound(identityHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `call anyway as identity confirms the derived telephony destination`() =
        runTest {
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxst.telephony")
            } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxst.telephony") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery")
            } returns null

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()
            viewModel.callAnyway()
            advanceUntilIdle()
            viewModel.callAnywayAsIdentity()
            advanceUntilIdle()

            val confirmed = viewModel.uiState.value.queryState as PeerSearchQueryState.HashResolved
            assertEquals(PeerSearchHashKind.DESTINATION_HASH, confirmed.kind)
            assertEquals(telephonyDestination(identityHash), confirmed.announce.destinationHash)
            assertEquals("", confirmed.announce.peerName)
            assertEquals("lxst.telephony", confirmed.announce.aspect)
            assertEquals(0L, confirmed.announce.lastSeenTimestamp)
        }

    @Test
    fun `call anyway as destination dials the pasted hash unchanged`() =
        runTest {
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxst.telephony")
            } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxst.telephony") } returns null
            coEvery { announceRepository.findAnnounceByIdentityHash(identityHash, "lxmf.delivery") } returns null
            coEvery {
                announceRepository.findAnnounceByDestinationHashAndAspect(identityHash, "lxmf.delivery")
            } returns null

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()
            viewModel.callAnyway()
            advanceUntilIdle()
            viewModel.callAnywayAsDestination()
            advanceUntilIdle()

            val confirmed = viewModel.uiState.value.queryState as PeerSearchQueryState.HashResolved
            assertEquals(PeerSearchHashKind.DESTINATION_HASH, confirmed.kind)
            assertEquals(identityHash, confirmed.announce.destinationHash)
        }

    @Test
    fun `telephonyDestinationFor derives from identity for delivery announces`() =
        runTest {
            val publicKey = "cd".repeat(16).toByteArray()
            val delivery = announce("5555555555555555", aspect = "lxmf.delivery", publicKey = publicKey)

            assertEquals(
                telephonyDestination(HashUtils.computeIdentityHash(publicKey)),
                viewModel.telephonyDestinationFor(delivery),
            )
        }

    @Test
    fun `telephonyDestinationFor keeps the destination hash of telephony announces`() =
        runTest {
            assertEquals(telephonyHash, viewModel.telephonyDestinationFor(announce(telephonyHash)))
        }

    private fun announce(
        hash: String,
        peerName: String = "Peer",
        aspect: String = "lxst.telephony",
        publicKey: ByteArray = ByteArray(16),
    ) = Announce(
        destinationHash = hash,
        peerName = peerName,
        publicKey = publicKey,
        appData = null,
        hops = 1,
        lastSeenTimestamp = 1_700_000_000_000L,
        nodeType = "PEER",
        aspect = aspect,
    )

    private fun telephonyDestination(identityHashHex: String): String = LxstDestination.telephonyDestinationHashFromNormalizedIdentity(identityHashHex)
}
