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
import network.columba.app.util.LxstDestination
import org.junit.After
import org.junit.Assert.assertEquals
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
    private lateinit var viewModel: NewMessageViewModel

    private val identityHash = "ab".repeat(16)
    private val destinationHash = "cd".repeat(16)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        announceRepository = mockk()
        rnsCore = mockk()
        viewModel = NewMessageViewModel(announceRepository, rnsCore)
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
    )

    @Test
    fun `queryBelowMinimum_staysIdle`() =
        runTest {
            viewModel.onQueryChange("a")
            advanceUntilIdle()

            assertEquals("a", viewModel.uiState.value.query)
            assertEquals(NewMessageQueryState.Idle, viewModel.uiState.value.queryState)
            coVerify(exactly = 0) { announceRepository.searchAnnounces(any()) }
            coVerify(exactly = 0) { announceRepository.getAnnounce(any()) }
            coVerify(exactly = 0) { announceRepository.findLxmfByIdentityHash(any()) }
        }

    @Test
    fun `nameQuery_emitsPreviewRowsCappedAtEight`() =
        runTest {
            val rows = (0 until 10).map { index -> announce("%032x".format(index), "Peer $index") }
            val expected = rows.take(8)
            every { announceRepository.searchAnnounces("golden") } returns flowOf(rows)

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            val state = viewModel.uiState.value.queryState as NewMessageQueryState.NameMatches
            assertEquals(8, state.announces.size)
            assertEquals(expected.map { it.destinationHash }, state.announces.map { it.destinationHash })
            assertEquals(expected, state.announces)
        }

    @Test
    fun `nameQuery_noResults_emitsEmptyNameMatches`() =
        runTest {
            every { announceRepository.searchAnnounces("golden") } returns flowOf(emptyList())

            viewModel.onQueryChange("golden")
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NameMatches(emptyList()),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `nameQuery_debounced`() =
        runTest {
            every { announceRepository.searchAnnounces("golden") } returns flowOf(emptyList())

            viewModel.onQueryChange("golden")
            runCurrent()
            advanceTimeBy(199)
            coVerify(exactly = 0) { announceRepository.searchAnnounces(any()) }
            advanceTimeBy(1)
            runCurrent()
            coVerify(exactly = 1) { announceRepository.searchAnnounces("golden") }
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
            every { announceRepository.searchAnnounces("golden") } returns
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
    fun `hexDestinationMatch_resolvesDestinationKind`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.getAnnounce(destinationHash) } returns announce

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
            coEvery { announceRepository.getAnnounce(identityHash) } returns null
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
            coEvery { announceRepository.getAnnounce(identityHash) } returns destinationAnnounce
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
            coEvery { announceRepository.getAnnounce(identityHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(identityHash) } returns null

            viewModel.onQueryChange(identityHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashNotFound(identityHash, networkSearched = false),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.getAnnounce(identityHash) }
            coVerify { announceRepository.findLxmfByIdentityHash(identityHash) }
        }

    @Test
    fun `hexWithSurroundingSpaces_normalized`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.getAnnounce(destinationHash) } returns announce

            viewModel.onQueryChange(" $destinationHash ")
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashResolved(NewMessageHashKind.DESTINATION_HASH, announce),
                viewModel.uiState.value.queryState,
            )
            coVerify { announceRepository.getAnnounce(destinationHash) }
        }

    @Test
    fun `nonHexThirtyTwoChars_treatedAsNameQuery`() =
        runTest {
            val query = "z".repeat(32)
            val announce = announce(destinationHash)
            every { announceRepository.searchAnnounces(query) } returns flowOf(listOf(announce))

            viewModel.onQueryChange(query)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NameMatches(listOf(announce)),
                viewModel.uiState.value.queryState,
            )
            coVerify(exactly = 0) { announceRepository.getAnnounce(any()) }
            coVerify(exactly = 0) { announceRepository.findLxmfByIdentityHash(any()) }
        }

    @Test
    fun `searchNetwork_resolvesWhenAnnounceLands`() =
        runTest {
            val announce = announce(destinationHash)
            coEvery { announceRepository.getAnnounce(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getAnnounceFlow(destinationHash) } returns flowOf<Announce?>(announce)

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
        }

    @Test
    fun `searchNetwork_notFoundWhenFlowEmpty`() =
        runTest {
            coEvery { announceRepository.getAnnounce(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.success(Unit)
            every { announceRepository.getAnnounceFlow(destinationHash) } returns
                flow<Announce?> { awaitCancellation() }

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.HashNotFound(destinationHash, networkSearched = true),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `searchNetwork_failureSurfacesMessage`() =
        runTest {
            coEvery { announceRepository.getAnnounce(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } returns Result.failure(Exception("no route"))

            viewModel.onQueryChange(destinationHash)
            advanceUntilIdle()

            viewModel.searchNetwork(destinationHash)
            advanceUntilIdle()

            assertEquals(
                NewMessageQueryState.NetworkRequestFailed(destinationHash, "no route"),
                viewModel.uiState.value.queryState,
            )
        }

    @Test
    fun `queryChange_cancelsInFlightNetworkSearch`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            coEvery { announceRepository.getAnnounce(destinationHash) } returns null
            coEvery { announceRepository.findLxmfByIdentityHash(destinationHash) } returns null
            coEvery { rnsCore.requestPath(any()) } coAnswers {
                try {
                    gate.await()
                } catch (_: CancellationException) {
                }
                Result.failure(Exception("cancelled"))
            }
            every { announceRepository.searchAnnounces("new") } returns flowOf(emptyList())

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
