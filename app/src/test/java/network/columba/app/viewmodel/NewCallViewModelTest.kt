@file:Suppress("IgnoredReturnValue")

package network.columba.app.viewmodel

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.util.LxstDestination
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Verifies the call flow drives the shared [PeerSearchEngine] against the LXST
 * telephony aspect: destination-first resolution, identity derivation, the
 * bounded network race, and telephony-only name type-ahead. The engine state
 * machine itself is covered by NewMessageViewModelTest through the same
 * pipeline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewCallViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var announceRepository: AnnounceRepository
    private lateinit var rnsCore: RnsCore
    private lateinit var transportAdmin: RnsTransportAdmin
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
                every { interfaceStatusFlow } returns emptyFlow()
                every { interfaceStatusSnapshotFlow } returns emptyFlow()
                every { interfaceStatusChanged } returns emptyFlow()
            }
        coEvery { transportAdmin.getInterfaceStatusSnapshot() } returns emptyList()
        viewModel = NewCallViewModel(announceRepository, rnsCore, transportAdmin)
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

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.IDENTITY_HASH, announce),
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
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getAnnounceFlowByAspect(identityHash, "lxst.telephony") } returns
                emptyFlow<Announce>()
            every { announceRepository.getAnnounceFlowByAspect(derivedHash, "lxst.telephony") } returns flowOf(announce)

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()
            viewModel.searchNetwork(identityHash)
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.IDENTITY_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify { rnsCore.requestPath(LxstDestination.hexToBytes(derivedHash)) }
        }

    @Test
    fun `name query searches only the telephony aspect`() =
        runTest {
            val announce = announce(telephonyHash)
            every {
                announceRepository.searchAnnouncesByAspects("alice", listOf("lxst.telephony"), 8)
            } returns flowOf(listOf(announce))

            viewModel.onQueryChange("alice")
            advanceUntilIdle()

            assertEquals(
                PeerSearchQueryState.NameMatches(listOf(announce)),
                viewModel.uiState.value.queryState,
            )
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
        aspect = "lxst.telephony",
    )

    private fun telephonyDestination(identityHashHex: String): String =
        LxstDestination.telephonyDestinationHashFromNormalizedIdentity(identityHashHex)
}
