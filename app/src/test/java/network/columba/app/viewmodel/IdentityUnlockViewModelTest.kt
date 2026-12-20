package network.columba.app.viewmodel

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import network.columba.app.R
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class IdentityUnlockViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val mainDispatcher = UnconfinedTestDispatcher()
    private val keyData = ByteArray(64) { index -> index.toByte() }
    private val activeHash = "bab3608daf86147268c8ef9bf62c0e08"
    private val destinationHash = "73908a7266dd03521b47f2473f38481b"

    private lateinit var context: Context
    private lateinit var contentResolver: ContentResolver
    private lateinit var uri: Uri
    private lateinit var identityRepository: IdentityRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var rnsCore: RnsCore
    private lateinit var identityKeyProvider: network.columba.app.data.crypto.IdentityKeyProvider

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        context = mockk()
        contentResolver = mockk()
        uri = mockk()
        identityRepository = mockk()
        settingsRepository = mockk()
        rnsCore = mockk()
        identityKeyProvider = mockk()
        every { context.contentResolver } returns contentResolver
        coEvery { settingsRepository.setNeedsIdentityUnlock(any()) } just Runs
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()
    }

    @Test
    fun `matching identity rewraps existing row and clears recovery flag`() = runBlocking {
        val active = activeIdentity()
        stubActive(active)
        stubFile(keyData)
        coEvery { rnsCore.importIdentityFile(keyData, active.displayName) } returns successResult(activeHash)
        coEvery { identityRepository.rewrapKeyWithDeviceKey(activeHash, keyData) } returns Result.success(Unit)
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)

        assertEquals(IdentityUnlockUiState.Restored, viewModel.awaitTerminalState())
        coVerify(exactly = 1) { identityRepository.rewrapKeyWithDeviceKey(activeHash, keyData) }
        coVerify(exactly = 1) { settingsRepository.setNeedsIdentityUnlock(false) }
        verifyNoDestructiveIdentityCalls()
    }

    @Test
    fun `matching identity rewrap failure leaves recovery flag set`() = runBlocking {
        val active = activeIdentity()
        stubActive(active)
        stubFile(keyData)
        coEvery { rnsCore.importIdentityFile(keyData, active.displayName) } returns successResult(activeHash)
        coEvery { identityRepository.rewrapKeyWithDeviceKey(activeHash, keyData) } returns
            Result.failure(IllegalStateException("keystore unavailable"))
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)

        val state = viewModel.awaitTerminalState()
        assertTrue(state is IdentityUnlockUiState.Error)
        assertEquals(
            UiMessage.Text(R.string.identity_unlock_save_key_failed, listOf("keystore unavailable")),
            (state as IdentityUnlockUiState.Error).message,
        )
        coVerify(exactly = 0) { settingsRepository.setNeedsIdentityUnlock(false) }
        verifyNoDestructiveIdentityCalls()
    }

    @Test
    fun `mismatched identity is rejected without any persistence mutation`() = runBlocking {
        val active = activeIdentity()
        val importedHash = "11111111111111111111111111111111"
        stubActive(active)
        stubFile(keyData)
        coEvery { rnsCore.importIdentityFile(keyData, active.displayName) } returns successResult(importedHash)
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)

        assertEquals(
            IdentityUnlockUiState.HashMismatch(importedHash, activeHash),
            viewModel.awaitTerminalState(),
        )
        coVerify(exactly = 0) { identityRepository.rewrapKeyWithDeviceKey(any(), any()) }
        coVerify(exactly = 0) { settingsRepository.setNeedsIdentityUnlock(any()) }
        verifyNoDestructiveIdentityCalls()

        viewModel.cancelHashMismatch()
        assertEquals(IdentityUnlockUiState.Idle, viewModel.uiState.value)
        verifyNoDestructiveIdentityCalls()
    }

    @Test
    fun `short identity file is rejected before backend or persistence`() = runBlocking {
        stubActive(activeIdentity())
        stubFile(ByteArray(63))
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)

        val state = viewModel.awaitTerminalState()
        assertTrue(state is IdentityUnlockUiState.Error)
        assertEquals(
            UiMessage.Text(R.string.identity_file_error_wrong_size, listOf(63)),
            (state as IdentityUnlockUiState.Error).message,
        )
        coVerify(exactly = 0) { rnsCore.importIdentityFile(any(), any()) }
        verifyNoPersistenceCalls()
    }

    @Test
    fun `overlong identity file is rejected before backend or persistence`() = runBlocking {
        stubActive(activeIdentity())
        // 125+ bytes: larger than both a native key (64) and a portable blob (124)
        stubFile(ByteArray(200))
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)

        val state = viewModel.awaitTerminalState()
        assertTrue(state is IdentityUnlockUiState.Error)
        assertEquals(
            UiMessage.Text(R.string.identity_file_error_too_large),
            (state as IdentityUnlockUiState.Error).message,
        )
        coVerify(exactly = 0) { rnsCore.importIdentityFile(any(), any()) }
        verifyNoPersistenceCalls()
    }

    @Test
    fun `portable backup asks for the password before touching backend or persistence`() = runBlocking {
        stubActive(activeIdentity())
        stubFile(ByteArray(124))
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)

        val state = viewModel.awaitTerminalState()
        assertTrue(state is IdentityUnlockUiState.ImportPasswordRequired)
        coVerify(exactly = 0) { rnsCore.importIdentityFile(any(), any()) }
        verifyNoPersistenceCalls()
    }

    @Test
    fun `portable backup with wrong password surfaces error without persistence`() = runBlocking {
        stubActive(activeIdentity())
        stubFile(ByteArray(124))
        val blob = ByteArray(124)
        every {
            identityKeyProvider.decryptPortableBlob(blob, "wrong".toCharArray())
        } throws network.columba.app.data.crypto.WrongPasswordException("bad password")
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)
        val state = viewModel.awaitTerminalStateAfter {
            viewModel.continuePortableImport(blob, "wrong".toCharArray())
        }
        assertTrue("state=$state", state is IdentityUnlockUiState.Error)
        assertEquals(
            UiMessage.Text(R.string.identity_password_wrong),
            (state as IdentityUnlockUiState.Error).message,
        )
        coVerify(exactly = 0) { rnsCore.importIdentityFile(any(), any()) }
        verifyNoPersistenceCalls()
    }

    @Test
    fun `portable backup with correct password rewraps and clears recovery flag`() = runBlocking {
        val active = activeIdentity()
        stubActive(active)
        stubFile(ByteArray(124))
        val blob = ByteArray(124)
        every { identityKeyProvider.decryptPortableBlob(blob, "right".toCharArray()) } returns keyData
        coEvery { rnsCore.importIdentityFile(keyData, active.displayName) } returns successResult(activeHash)
        coEvery { identityRepository.rewrapKeyWithDeviceKey(activeHash, keyData) } returns Result.success(Unit)
        coEvery {
            identityKeyProvider.enablePasswordProtection(activeHash, "right".toCharArray())
        } returns Result.success(Unit)
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)
        val state = viewModel.awaitTerminalStateAfter {
            viewModel.continuePortableImport(blob, "right".toCharArray())
        }
        assertEquals(IdentityUnlockUiState.Restored, state)
        coVerify(exactly = 1) { identityRepository.rewrapKeyWithDeviceKey(activeHash, keyData) }
        coVerify(exactly = 1) { identityKeyProvider.enablePasswordProtection(activeHash, "right".toCharArray()) }
        coVerify(exactly = 1) { settingsRepository.setNeedsIdentityUnlock(false) }
        verifyNoDestructiveIdentityCalls()
    }

    @Test
    fun `portable backup recovery keeps the recovery flag when re-protection fails`() = runBlocking {
        val active = activeIdentity()
        stubActive(active)
        stubFile(ByteArray(124))
        val blob = ByteArray(124)
        every { identityKeyProvider.decryptPortableBlob(blob, "right".toCharArray()) } returns keyData
        coEvery { rnsCore.importIdentityFile(keyData, active.displayName) } returns successResult(activeHash)
        coEvery { identityRepository.rewrapKeyWithDeviceKey(activeHash, keyData) } returns Result.success(Unit)
        coEvery {
            identityKeyProvider.enablePasswordProtection(activeHash, "right".toCharArray())
        } returns Result.failure(IllegalStateException("db write failed"))
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)
        val state = viewModel.awaitTerminalStateAfter {
            viewModel.continuePortableImport(blob, "right".toCharArray())
        }
        assertTrue(state is IdentityUnlockUiState.Error)
        coVerify(exactly = 0) { settingsRepository.setNeedsIdentityUnlock(false) }
        coVerify(exactly = 1) { identityKeyProvider.enablePasswordProtection(activeHash, "right".toCharArray()) }
    }

    @Test
    fun `backend parse error is surfaced without persistence mutation`() = runBlocking {
        val active = activeIdentity()
        stubActive(active)
        stubFile(keyData)
        coEvery { rnsCore.importIdentityFile(keyData, active.displayName) } returns
            mapOf("success" to false, "error" to "Invalid private key data")
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)

        val state = viewModel.awaitTerminalState()
        assertTrue(state is IdentityUnlockUiState.Error)
        assertEquals(UiMessage.Raw("Invalid private key data"), (state as IdentityUnlockUiState.Error).message)
        verifyNoPersistenceCalls()
    }

    @Test
    fun `missing active identity rejects import before opening selected file`() = runBlocking {
        stubActive(null)
        val viewModel = createViewModel()

        viewModel.importIdentityFile(uri)

        val state = viewModel.awaitTerminalState()
        assertTrue(state is IdentityUnlockUiState.Error)
        assertEquals(UiMessage.Text(R.string.identity_unlock_no_active), (state as IdentityUnlockUiState.Error).message)
        verify(exactly = 0) { contentResolver.openInputStream(any()) }
        coVerify(exactly = 0) { rnsCore.importIdentityFile(any(), any()) }
        verifyNoPersistenceCalls()
    }

    private fun activeIdentity() =
        LocalIdentityEntity(
            identityHash = activeHash,
            displayName = "Recovered identity",
            destinationHash = destinationHash,
            filePath = "",
            encryptedKeyData = byteArrayOf(1, 2, 3),
            keyEncryptionVersion = 1,
            createdTimestamp = 1L,
            lastUsedTimestamp = 2L,
            isActive = true,
        )

    private fun stubActive(active: LocalIdentityEntity?) {
        every { identityRepository.activeIdentity } returns flowOf(active)
        coEvery { identityRepository.getActiveIdentitySync() } returns active
    }

    private fun stubFile(bytes: ByteArray) {
        every { contentResolver.openInputStream(uri) } answers { ByteArrayInputStream(bytes) }
    }

    private fun successResult(identityHash: String): Map<String, Any> =
        mapOf(
            "success" to true,
            "identity_hash" to identityHash,
            "destination_hash" to destinationHash,
            "key_data" to keyData,
        )

    private fun createViewModel() =
        IdentityUnlockViewModel(
            context = context,
            identityRepository = identityRepository,
            settingsRepository = settingsRepository,
            rnsCore = rnsCore,
            identityKeyProvider = identityKeyProvider,
        )

    private suspend fun IdentityUnlockViewModel.awaitTerminalState(): IdentityUnlockUiState =
        withTimeout(3_000) {
            uiState
                .filter { state ->
                    state !is IdentityUnlockUiState.Idle &&
                        state !is IdentityUnlockUiState.Loading
                }.first()
        }

    /**
     * Terminal state reached after [action] runs. `awaitTerminalState` alone
     * returns the current terminal state, which for the portable-import flow
     * is the `ImportPasswordRequired` prompt the action replaces: two eager
     * coroutines race their Dispatchers.IO hops (file parse vs password
     * decrypt), and under load the parse can land after the decrypt, in
     * either order relative to the pre-action snapshot. Waiting for a state
     * that is neither the snapshot nor the prompt observes the action's
     * actual outcome (`Error` / `Restored`).
     */
    private suspend fun IdentityUnlockViewModel.awaitTerminalStateAfter(
        action: () -> Unit,
    ): IdentityUnlockUiState {
        val before = uiState.value
        action()
        return withTimeout(3_000) {
            uiState
                .filter { state ->
                    state != before &&
                        state !is IdentityUnlockUiState.Idle &&
                        state !is IdentityUnlockUiState.Loading &&
                        state !is IdentityUnlockUiState.ImportPasswordRequired
                }.first()
        }
    }

    private fun verifyNoPersistenceCalls() {
        coVerify(exactly = 0) { identityRepository.rewrapKeyWithDeviceKey(any(), any()) }
        coVerify(exactly = 0) { settingsRepository.setNeedsIdentityUnlock(any()) }
        verifyNoDestructiveIdentityCalls()
    }

    private fun verifyNoDestructiveIdentityCalls() {
        coVerify(exactly = 0) { identityRepository.deleteIdentity(any()) }
        coVerify(exactly = 0) {
            identityRepository.createIdentity(any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) { identityRepository.switchActiveIdentity(any()) }
    }

    @Test
    fun `start fresh on a protected identity rejects the wrong password without deleting`() =
        runBlocking {
            val active = activeIdentity()
            stubActive(active)
            coEvery { identityRepository.requiresPassword(activeHash) } returns true
            coEvery { identityRepository.verifyPassword(activeHash, any()) } returns false
            val viewModel = createViewModel()

            viewModel.confirmStartFresh("wrong".toCharArray())

            assertEquals(
                IdentityUnlockUiState.Error(UiMessage.Text(R.string.app_lock_wrong_password)),
                viewModel.awaitTerminalState(),
            )
            verifyNoDestructiveIdentityCalls()
        }

    @Test
    fun `start fresh on a protected identity proceeds after the correct password`() = runBlocking {
        // startFresh() ends by killing the process; neutralize that for the test JVM.
        mockkStatic(android.os.Process::class)
        every { android.os.Process.myPid() } returns 12345
        every { android.os.Process.killProcess(any()) } just Runs
        every { context.startActivity(any()) } just Runs
        try {
            val active = activeIdentity()
            stubActive(active)
            coEvery { identityRepository.requiresPassword(activeHash) } returns true
            coEvery { identityRepository.verifyPassword(activeHash, any()) } returns true
            coEvery { identityRepository.deleteIdentity(activeHash) } returns Result.success(Unit)
            coEvery { settingsRepository.clearOnboardingCompleted() } just Runs
            val viewModel = createViewModel()

            viewModel.confirmStartFresh("right".toCharArray())

            assertEquals(IdentityUnlockUiState.StartedFresh, viewModel.awaitTerminalState())
            coVerify(exactly = 1) { identityRepository.deleteIdentity(activeHash) }
        } finally {
            unmockkStatic(android.os.Process::class)
        }
    }
}
