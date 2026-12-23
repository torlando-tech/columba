package network.columba.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.NetworkStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [IdentityViewModel].
 *
 * Pins the contract that replaces DebugViewModel's polled identity flows:
 * - [IdentityUiState.Ready] only when the Room identity and the stack's LXMF
 *   identity agree (the old throwaway-identity fallback is gone for good),
 * - the load is event-driven (waits for stack READY, no retry window),
 * - a missing identity routes to unlock only after onboarding completed,
 * - failures surface an error state instead of silently doing nothing,
 * - share text is built from destination hash + public key.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IdentityViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var mockIdentityRepo: IdentityRepository
    private lateinit var mockSettingsRepo: SettingsRepository
    private lateinit var mockRnsCore: RnsCore
    private lateinit var mockRnsLxmf: RnsLxmf

    private val identityHashBytes = ByteArray(16) { it.toByte() }
    private val identityHashHex = "000102030405060708090a0b0c0d0e0f"
    private val publicKeyBytes = ByteArray(64) { it.toByte() }
    private val publicKeyHex = (0..63).joinToString("") { "%02x".format(it) }
    private val destinationHashHex = "aabbccddeeff00112233445566778899"

    private fun entity(
        hashHex: String = identityHashHex,
        destHex: String = destinationHashHex,
    ) = LocalIdentityEntity(
        identityHash = hashHex,
        displayName = "TestIdentity",
        destinationHash = destHex,
        filePath = "",
        createdTimestamp = 0L,
        lastUsedTimestamp = 0L,
        isActive = true,
    )

    private fun stackIdentity(hash: ByteArray = identityHashBytes) =
        Identity(
            hash = hash,
            publicKey = publicKeyBytes,
            privateKey = ByteArray(32) { (it + 1).toByte() },
        )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockIdentityRepo = mockk()
        mockSettingsRepo = mockk()
        mockRnsCore = mockk()
        mockRnsLxmf = mockk()

        every { mockRnsCore.networkStatus } returns MutableStateFlow(NetworkStatus.READY)
        coEvery { mockRnsLxmf.getLxmfIdentity() } returns Result.success(stackIdentity())
        every { mockIdentityRepo.activeIdentity } returns flowOf(entity())
        every { mockSettingsRepo.hasCompletedOnboardingFlow } returns flowOf(true)
        coEvery { mockSettingsRepo.setNeedsIdentityUnlock(any()) } returns Unit
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildViewModel() = IdentityViewModel(mockIdentityRepo, mockSettingsRepo, mockRnsCore, mockRnsLxmf)

    @Test
    fun `ready state combines Room identity with stack public key`() =
        runTest(testDispatcher) {
            val viewModel = buildViewModel()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue("Expected Ready, got $state", state is IdentityUiState.Ready)
            state as IdentityUiState.Ready
            assertEquals(identityHashHex, state.identityHash)
            assertEquals(destinationHashHex, state.destinationHash)
            assertTrue(state.publicKey.contentEquals(publicKeyBytes))
            assertEquals("lxma://$destinationHashHex:$publicKeyHex", state.qrCodeData)
        }

    @Test
    fun `missing identity routes to unlock when onboarding is complete`() =
        runTest(testDispatcher) {
            every { mockIdentityRepo.activeIdentity } returns flowOf(null)

            val viewModel = buildViewModel()
            advanceUntilIdle()

            assertEquals(IdentityUiState.NoIdentity, viewModel.uiState.value)
            coVerify { mockSettingsRepo.setNeedsIdentityUnlock(true) }
            // Never fabricate a substitute identity (the old throwaway fallback).
            coVerify(exactly = 0) { mockRnsCore.createIdentity() }
        }

    @Test
    fun `missing identity during onboarding stays loading without routing`() =
        runTest(testDispatcher) {
            every { mockIdentityRepo.activeIdentity } returns flowOf(null)
            every { mockSettingsRepo.hasCompletedOnboardingFlow } returns flowOf(false)

            val viewModel = buildViewModel()
            advanceUntilIdle()

            assertEquals(IdentityUiState.Loading, viewModel.uiState.value)
            coVerify(exactly = 0) { mockSettingsRepo.setNeedsIdentityUnlock(any()) }
        }

    @Test
    fun `stack error surfaces error state without fetching identity`() =
        runTest(testDispatcher) {
            every { mockRnsCore.networkStatus } returns MutableStateFlow(NetworkStatus.ERROR("boom"))

            val viewModel = buildViewModel()
            advanceUntilIdle()

            assertTrue("Expected Error, got ${viewModel.uiState.value}", viewModel.uiState.value is IdentityUiState.Error)
            coVerify(exactly = 0) { mockRnsLxmf.getLxmfIdentity() }
        }

    @Test
    fun `stack identity mismatch surfaces error instead of rendering the other identity`() =
        runTest(testDispatcher) {
            coEvery { mockRnsLxmf.getLxmfIdentity() } returns
                Result.success(stackIdentity(hash = ByteArray(16) { (it + 9).toByte() }))

            val viewModel = buildViewModel()
            advanceUntilIdle()

            assertTrue("Expected Error, got ${viewModel.uiState.value}", viewModel.uiState.value is IdentityUiState.Error)
        }

    @Test
    fun `invalid saved destination hash surfaces error`() =
        runTest(testDispatcher) {
            every { mockIdentityRepo.activeIdentity } returns flowOf(entity(destHex = "not-hex"))

            val viewModel = buildViewModel()
            advanceUntilIdle()

            assertTrue("Expected Error, got ${viewModel.uiState.value}", viewModel.uiState.value is IdentityUiState.Error)
        }

    @Test
    fun `shareText uses destination hash and public key once ready`() =
        runTest(testDispatcher) {
            val viewModel = buildViewModel()
            advanceUntilIdle()

            val text = viewModel.shareText("TestIdentity")
            assertTrue("Expected share text, got null", text != null)
            assertTrue(text!!.contains("lxma://$destinationHashHex:$publicKeyHex"))
            assertTrue(text.contains(destinationHashHex))
            assertTrue(text.contains(publicKeyHex))
            assertTrue(text.contains("TestIdentity"))
        }

    @Test
    fun `shareText is null while identity is not ready`() =
        runTest(testDispatcher) {
            every { mockRnsCore.networkStatus } returns MutableStateFlow(NetworkStatus.SHUTDOWN)

            val viewModel = buildViewModel()
            advanceUntilIdle()

            assertNull(viewModel.shareText("TestIdentity"))
        }

    @Test
    fun `stays loading until stack is ready then loads without a retry window`() =
        runTest(testDispatcher) {
            val statusFlow = MutableStateFlow<NetworkStatus>(NetworkStatus.SHUTDOWN)
            every { mockRnsCore.networkStatus } returns statusFlow

            val viewModel = buildViewModel()
            advanceUntilIdle()

            assertEquals(IdentityUiState.Loading, viewModel.uiState.value)
            coVerify(exactly = 0) { mockRnsLxmf.getLxmfIdentity() }

            statusFlow.value = NetworkStatus.READY
            advanceUntilIdle()

            assertTrue("Expected Ready, got ${viewModel.uiState.value}", viewModel.uiState.value is IdentityUiState.Ready)
        }

    @Test
    fun `a later READY recovers from a stack error without user action`() =
        runTest(testDispatcher) {
            val statusFlow = MutableStateFlow<NetworkStatus>(NetworkStatus.ERROR("boom"))
            every { mockRnsCore.networkStatus } returns statusFlow

            val viewModel = buildViewModel()
            advanceUntilIdle()
            assertTrue("Expected Error, got ${viewModel.uiState.value}", viewModel.uiState.value is IdentityUiState.Error)

            // The stack recovers on its own; the VM keeps watching the status
            // flow, so the error clears without a retry tap even though the
            // Room identity row never changed.
            statusFlow.value = NetworkStatus.READY
            advanceUntilIdle()

            assertTrue("Expected Ready, got ${viewModel.uiState.value}", viewModel.uiState.value is IdentityUiState.Ready)
        }

    @Test
    fun `retry re-runs the load through the same cancellable pipeline`() =
        runTest(testDispatcher) {
            coEvery { mockRnsLxmf.getLxmfIdentity() } returnsMany
                listOf(
                    Result.failure<Identity>(Exception("binder down")),
                    Result.success(stackIdentity()),
                )

            val viewModel = buildViewModel()
            advanceUntilIdle()
            assertTrue("Expected Error, got ${viewModel.uiState.value}", viewModel.uiState.value is IdentityUiState.Error)

            // Retry bumps the tick; the combined pipeline re-renders from the
            // current Room row and stack status — no parallel load, no stale
            // identity data.
            viewModel.retry()
            advanceUntilIdle()

            assertTrue("Expected Ready, got ${viewModel.uiState.value}", viewModel.uiState.value is IdentityUiState.Ready)
        }
}
