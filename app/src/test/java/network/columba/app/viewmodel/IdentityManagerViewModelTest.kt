package network.columba.app.viewmodel

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import app.cash.turbine.test
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import network.columba.app.R
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.service.InterfaceConfigManager
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * Unit tests for IdentityManagerViewModel.
 * Tests state management, Python integration, and all identity operations.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IdentityManagerViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private lateinit var mockContext: Context
    private lateinit var mockRepository: IdentityRepository
    private lateinit var mockKeyProvider: network.columba.app.data.crypto.IdentityKeyProvider
    private lateinit var mockProtocol: RnsCore
    private lateinit var mockInterfaceConfigManager: InterfaceConfigManager
    private val testDispatcher = StandardTestDispatcher()

    @Before
    @Suppress("NoRelaxedMocks") // Context is an Android framework class
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        mockContext = mockk(relaxed = true) // Android framework class
        mockRepository = mockk()
        mockKeyProvider = mockk()
        mockProtocol = mockk()
        mockInterfaceConfigManager = mockk()

        // Default stubs for repository flows
        every { mockRepository.allIdentities } returns MutableStateFlow(emptyList())
        every { mockRepository.activeIdentity } returns MutableStateFlow(null)

        // Default stub for InterfaceConfigManager. The new signature takes an
        // `onServiceReady` callback the VM relies on to transition to Success.
        coEvery { mockInterfaceConfigManager.applyInterfaceChanges(any(), any()) } answers {
            firstArg<() -> Unit>().invoke()
            Result.success(Unit)
        }

        // Default stub: no identity is in portable (v3) encrypted form, so
        // continueExport falls through to the password-decrypt path.
        coEvery { mockKeyProvider.getPortableEncryptedKeyData(any()) } returns
            Result.failure(IllegalStateException("not portable"))

        // Default stub: any identity's Keystore-wrapped key decrypts cleanly.
        coEvery { mockKeyProvider.getDecryptedKeyData(any(), any()) } returns
            Result.success("stub_key_data".toByteArray())

        // Default stub: cache clearing (export auth) is a no-op.
        coEvery { mockRepository.clearCachedKey(any()) } just runs
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
        clearAllMocks()
    }

    /**
     * Creates a new ViewModel instance inside a test's runTest scope.
     * This ensures coroutines are properly tracked by the test infrastructure.
     */
    private val promptSettings = mockk<network.columba.app.repository.SettingsRepository>(relaxUnitFun = true)

    private fun createTestViewModel(): IdentityManagerViewModel =
        IdentityManagerViewModel(
            mockContext,
            mockRepository,
            mockKeyProvider,
            mockProtocol,
            mockInterfaceConfigManager,
            promptSettings,
        )

    // ========== Helper Functions ==========

    private fun createTestIdentity(
        hash: String = "test_hash",
        displayName: String = "Test",
        isActive: Boolean = false,
    ) = LocalIdentityEntity(
        identityHash = hash,
        displayName = displayName,
        destinationHash = "dest_$hash",
        filePath = "/data/identity_$hash",
        createdTimestamp = System.currentTimeMillis(),
        lastUsedTimestamp = System.currentTimeMillis(),
        isActive = isActive,
    )

    private fun mockPythonCreateSuccess(
        identityHash: String = "new_hash",
        destinationHash: String = "new_dest",
    ): Map<String, Any> =
        mapOf(
            "identity_hash" to identityHash,
            "destination_hash" to destinationHash,
            // Empty file_path = "no plaintext key on disk"; see
            // NativeReticulumProtocol.buildIdentityResult.
            "file_path" to "",
            "display_name" to "Test",
            // key_data is the 64-byte raw private key the protocol hands
            // to the caller for Keystore-wrapping. Must be non-null here so
            // tests exercise the in-memory create/import path.
            "key_data" to ByteArray(64) { it.toByte() },
        )

    private fun mockPythonError(): Map<String, Any> =
        mapOf(
            "error" to "Python error occurred",
        )

    // ========== Initial State Tests ==========

    @Test
    fun initialState_isIdle() =
        runTest {
            val viewModel = createTestViewModel()
            // When/Then
            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)
            }
        }

    @Test
    fun identities_exposesRepositoryFlow() =
        runTest {
            // Given
            val testIdentities = listOf(createTestIdentity(hash = "id1"))
            every { mockRepository.allIdentities } returns MutableStateFlow(testIdentities)
            every { mockRepository.activeIdentity } returns MutableStateFlow(null)

            // Create ViewModel with configured mocks
            val viewModel = createTestViewModel()

            // When/Then
            viewModel.identities.test {
                // First item is the initialValue (emptyList) from stateIn
                val initial = awaitItem()
                assertEquals(0, initial.size)

                // Second item is the actual value from the repository flow
                val identities = awaitItem()
                assertEquals(1, identities.size)
                assertEquals("id1", identities[0].identityHash)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun activeIdentity_exposesRepositoryFlow() =
        runTest {
            // Given
            val activeIdentity = createTestIdentity(hash = "active", isActive = true)
            every { mockRepository.allIdentities } returns MutableStateFlow(emptyList())
            every { mockRepository.activeIdentity } returns MutableStateFlow(activeIdentity)

            val viewModel = createTestViewModel()

            // When/Then
            viewModel.activeIdentity.test {
                // First item is the initialValue (null) from stateIn
                val initial = awaitItem()
                assertNull(initial)

                // Second item is the actual value from the repository flow
                assertEquals("active", awaitItem()?.identityHash)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ========== Create Identity Tests ==========

    @Test
    fun createNewIdentity_success_transitionsToSuccessState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val pythonResult = mockPythonCreateSuccess()
            coEvery { mockProtocol.createIdentityWithName("Work") } returns pythonResult
            coEvery { mockRepository.createIdentity(any(), any(), any(), any(), any()) } returns
                Result.success(
                    createTestIdentity(),
                )

            viewModel.uiState.test {
                // Initial state
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.createNewIdentity("Work")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val successState = awaitItem()
                assertTrue(successState is IdentityManagerUiState.Success)
                assertEquals(
                    UiMessage.Text(R.string.identity_created),
                    (successState as IdentityManagerUiState.Success).message,
                )
            }
        }

    @Test
    fun createNewIdentity_pythonError_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.createIdentityWithName(any()) } returns mockPythonError()

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.createNewIdentity("Work")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("Python error occurred"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    @Test
    fun createNewIdentity_missingIdentityHash_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given - Python returns success but missing identity_hash
            coEvery { mockProtocol.createIdentityWithName(any()) } returns
                mapOf(
                    "destination_hash" to "dest",
                    "file_path" to "/path",
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.createNewIdentity("Work")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertTrue(
                    ((errorState as IdentityManagerUiState.Error).message as UiMessage.Raw)
                        .text.contains("identity_hash"),
                )
            }
        }

    @Test
    fun createNewIdentity_databaseError_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.createIdentityWithName(any()) } returns mockPythonCreateSuccess()
            coEvery { mockRepository.createIdentity(any(), any(), any(), any(), any()) } returns
                Result.failure(
                    RuntimeException("DB error"),
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.createNewIdentity("Work")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("DB error"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    // ========== Switch Identity Tests ==========

    @Test
    fun switchToIdentity_success_transitionsToSuccess() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockRepository.getIdentity("id2") } returns null
            coEvery { mockRepository.switchActiveIdentity("id2") } returns Result.success(Unit)
            coEvery { mockInterfaceConfigManager.applyInterfaceChanges(any(), any()) } answers {
                firstArg<() -> Unit>().invoke()
                Result.success(Unit)
            }

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.switchToIdentity("id2")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then - The ViewModel now calls applyInterfaceChanges() instead of RequiresRestart
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                // Second loading state: "Restarting service..."
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.Success)
            }
        }

    @Test
    fun switchToIdentity_failure_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockRepository.getIdentity(any()) } returns null
            coEvery { mockRepository.switchActiveIdentity(any()) } returns
                Result.failure(
                    RuntimeException("Switch failed"),
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.switchToIdentity("id2")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("Switch failed"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    @Test
    fun switchToLockedProtectedIdentity_promptsForPasswordWithoutFlipping() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — the target key is not cached and the identity is
            // password-protected: the probe cannot decrypt it.
            coEvery { mockRepository.getIdentity(any()) } returns null
            coEvery { mockKeyProvider.getDecryptedKeyData("id2", any()) } returns
                Result.failure(network.columba.app.data.crypto.WrongPasswordException("locked"))
            coEvery { mockKeyProvider.requiresPassword("id2") } returns true

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.switchToIdentity("id2")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then — password requested, active row untouched
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val prompt = awaitItem()
                assertTrue(prompt is IdentityManagerUiState.SwitchPasswordRequired)
                assertEquals("id2", (prompt as IdentityManagerUiState.SwitchPasswordRequired).identityHash)
            }
            coVerify(exactly = 0) { mockRepository.switchActiveIdentity(any()) }
        }

    @Test
    fun switchToProtectedIdentity_wrongPassword_errorWithoutFlipping() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — the supplied password is rejected
            coEvery { mockRepository.getIdentity(any()) } returns null
            coEvery { mockKeyProvider.getDecryptedKeyData("id2", any()) } returns
                Result.failure(network.columba.app.data.crypto.WrongPasswordException("bad password"))
            coEvery { mockKeyProvider.requiresPassword("id2") } returns true

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.switchToIdentity("id2", "nope".toCharArray())
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Text(R.string.identity_password_wrong),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
            coVerify(exactly = 0) { mockRepository.switchActiveIdentity(any()) }
        }

    @Test
    fun switchToProtectedIdentity_correctPassword_proceedsWithSwitch() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — the password decrypts the key (and caches it)
            coEvery { mockRepository.getIdentity(any()) } returns null
            coEvery { mockKeyProvider.getDecryptedKeyData("id2", any()) } returns
                Result.success("stub_key_data".toByteArray())
            coEvery { mockRepository.switchActiveIdentity("id2") } returns Result.success(Unit)
            coEvery { mockInterfaceConfigManager.applyInterfaceChanges(any(), any()) } answers {
                firstArg<() -> Unit>().invoke()
                Result.success(Unit)
            }

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.switchToIdentity("id2", "good".toCharArray())
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.Success)
            }
        }

    @Test
    fun switchToIdentity_restartFailure_rollsBackActiveRow() =
        runTest {
            // Stub the active flow BEFORE construction: the VM subscribes to
            // `activeIdentity` in its init and keeps that flow instance.
            every { mockRepository.activeIdentity } returns
                MutableStateFlow(createTestIdentity(hash = "id1", isActive = true))
            val viewModel = createTestViewModel()

            // Given — currently on "id1"; the restart for "id2" fails
            coEvery { mockRepository.getIdentity(any()) } returns null
            coEvery { mockRepository.switchActiveIdentity("id2") } returns Result.success(Unit)
            coEvery { mockRepository.switchActiveIdentity("id1") } returns Result.success(Unit)
            coEvery { mockInterfaceConfigManager.applyInterfaceChanges(any(), any()) } answers {
                Result.failure(RuntimeException("restart failed"))
            }

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.switchToIdentity("id2")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.Error)
            }
            // The active row rolled back to the identity the service runs
            coVerify { mockRepository.switchActiveIdentity("id1") }
        }

    @Test
    fun switchToIdentity_postLoadFailure_keepsNewIdentityActive() =
        runTest {
            // Stub the active flow BEFORE construction: the VM subscribes to
            // `activeIdentity` in its init and keeps that flow instance.
            every { mockRepository.activeIdentity } returns
                MutableStateFlow(createTestIdentity(hash = "id1", isActive = true))
            val viewModel = createTestViewModel()

            // Given — Reticulum loaded the new identity (onServiceReady
            // fired), then a post-load bookkeeping step failed
            coEvery { mockRepository.getIdentity(any()) } returns null
            coEvery { mockRepository.switchActiveIdentity("id2") } returns Result.success(Unit)
            coEvery { mockInterfaceConfigManager.applyInterfaceChanges(any(), any()) } answers {
                firstArg<() -> Unit>().invoke() // onServiceReady: Step 9 done
                Result.failure(RuntimeException("step 11 failed"))
            }

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.switchToIdentity("id2")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then — service runs the new identity: no rollback, no error
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.Success)
            }
            coVerify(exactly = 1) { mockRepository.switchActiveIdentity(any()) }
        }

    // ========== Delete Identity Tests ==========

    @Test
    fun deleteIdentity_success_transitionsToSuccessState() =
        runTest {
            // Given
            every { mockRepository.allIdentities } returns MutableStateFlow(emptyList())
            every { mockRepository.activeIdentity } returns MutableStateFlow(createTestIdentity(hash = "active", isActive = true))
            val viewModel = IdentityManagerViewModel(mockContext, mockRepository, mockKeyProvider, mockProtocol, mockInterfaceConfigManager, promptSettings)

            coEvery { mockRepository.deleteIdentity("id1") } returns Result.success(Unit)

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.deleteIdentity("id1")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val successState = awaitItem()
                assertTrue(successState is IdentityManagerUiState.Success)
                assertEquals(
                    UiMessage.Text(R.string.identity_deleted),
                    (successState as IdentityManagerUiState.Success).message,
                )
            }
        }

    @Test
    fun deleteIdentity_activeIdentity_transitionsToErrorState() =
        runTest {
            // Given - trying to delete the active identity
            every { mockRepository.allIdentities } returns MutableStateFlow(emptyList())
            every { mockRepository.activeIdentity } returns MutableStateFlow(createTestIdentity(hash = "id1", isActive = true))
            val viewModel = IdentityManagerViewModel(mockContext, mockRepository, mockKeyProvider, mockProtocol, mockInterfaceConfigManager, promptSettings)

            // WhileSubscribed requires active collector - subscribe to activeIdentity to start the flow
            val identityJob =
                launch {
                    viewModel.activeIdentity.collect {}
                }
            advanceUntilIdle()

            viewModel.uiState.test {
                // Skip initial value if any, wait for Idle state
                val firstState = awaitItem()
                if (firstState !is IdentityManagerUiState.Idle) {
                    // If not Idle, wait for it
                    val idleState = awaitItem()
                    assertTrue(idleState is IdentityManagerUiState.Idle)
                } else {
                    assertTrue(firstState is IdentityManagerUiState.Idle)
                }

                // When
                viewModel.deleteIdentity("id1")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    R.string.identity_delete_active_blocked,
                    ((errorState as IdentityManagerUiState.Error).message as UiMessage.Text).id,
                )
            }

            identityJob.cancel()
        }

    // deleteIdentity_pythonError_transitionsToErrorState was removed along with
    // the ReticulumProtocol.deleteIdentityFile API: delivery keys live Keystore-
    // wrapped in Room now, no file to delete.

    @Test
    fun deleteIdentity_databaseError_transitionsToErrorState() =
        runTest {
            // Given
            every { mockRepository.allIdentities } returns MutableStateFlow(emptyList())
            every { mockRepository.activeIdentity } returns MutableStateFlow(createTestIdentity(hash = "active", isActive = true))
            val viewModel = IdentityManagerViewModel(mockContext, mockRepository, mockKeyProvider, mockProtocol, mockInterfaceConfigManager, promptSettings)

            coEvery { mockRepository.deleteIdentity("id1") } returns
                Result.failure(
                    RuntimeException("DB error"),
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.deleteIdentity("id1")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("DB error"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    // ========== Rename Identity Tests ==========

    @Test
    fun renameIdentity_success_transitionsToSuccessState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockRepository.updateDisplayName("id1", "New Name") } returns Result.success(Unit)

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.renameIdentity("id1", "New Name")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val successState = awaitItem()
                assertTrue(successState is IdentityManagerUiState.Success)
                assertEquals(
                    UiMessage.Text(R.string.identity_renamed),
                    (successState as IdentityManagerUiState.Success).message,
                )
            }
        }

    @Test
    fun renameIdentity_failure_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockRepository.updateDisplayName(any(), any()) } returns
                Result.failure(
                    RuntimeException("Rename failed"),
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.renameIdentity("id1", "New Name")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("Rename failed"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    // ========== Import Identity Tests ==========

    @Test
    fun importIdentity_success_transitionsToSuccessState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val mockUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()
            val fileData = "identity_file_data".toByteArray()
            val inputStream = ByteArrayInputStream(fileData)

            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(mockUri) } returns inputStream

            coEvery { mockProtocol.importIdentityFile(fileData, "Imported") } returns
                mapOf(
                    "identity_hash" to "imported_hash",
                    "destination_hash" to "imported_dest",
                    "file_path" to "/data/identity_imported_hash",
                    "display_name" to "Imported",
                )
            coEvery { mockRepository.importIdentity(any(), any(), any(), any()) } returns
                Result.success(
                    createTestIdentity(hash = "imported_hash"),
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentity(mockUri, "Imported")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val successState = awaitItem()
                assertTrue(successState is IdentityManagerUiState.Success)
                coVerify { promptSettings.markBackupHandled("imported_hash") }
                assertEquals(
                    UiMessage.Text(R.string.identity_imported),
                    (successState as IdentityManagerUiState.Success).message,
                )
            }
        }

    @Test
    fun importIdentity_fileReadError_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val mockUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()

            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(mockUri) } returns null

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentity(mockUri, "Imported")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    R.string.identity_read_file_failed,
                    ((errorState as IdentityManagerUiState.Error).message as UiMessage.Text).id,
                )
            }
        }

    @Test
    fun importIdentity_pythonError_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val mockUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()
            val fileData = "identity_file_data".toByteArray()
            val inputStream = ByteArrayInputStream(fileData)

            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(mockUri) } returns inputStream
            coEvery { mockProtocol.importIdentityFile(any(), any()) } returns mockPythonError()

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentity(mockUri, "Imported")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("Python error occurred"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    // ========== Export Identity Tests ==========

    @Test
    fun exportIdentity_success_transitionsToExportReadyState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val fileData = "identity_data".toByteArray()
            val mockUri = mockk<Uri>()

            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns fileData
            coEvery { mockRepository.exportIdentity("id1", fileData) } returns Result.success(mockUri)

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = false, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val exportState = awaitItem()
                assertTrue(exportState is IdentityManagerUiState.ExportReady)
                assertEquals(mockUri, (exportState as IdentityManagerUiState.ExportReady).uri)
            }
        }

    @Test
    fun exportIdentity_emptyFileData_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns byteArrayOf()

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = false, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Text(R.string.identity_export_failed),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    @Test
    fun exportIdentity_repositoryError_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val fileData = "identity_data".toByteArray()
            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns fileData
            coEvery { mockRepository.exportIdentity("id1", fileData) } returns
                Result.failure(
                    RuntimeException("FileProvider error"),
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = false, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("FileProvider error"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    // ========== Export Auth Gate Tests ==========

    @Test
    fun continueExport_wrongPassword_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — the encrypted blob rejects the (null) password
            coEvery { mockKeyProvider.getDecryptedKeyData(any(), any()) } returns
                Result.failure(network.columba.app.data.crypto.WrongPasswordException("bad password"))

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = false, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then — error state, never key material
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Text(R.string.identity_password_wrong),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    @Test
    fun continueExport_correctPassword_transitionsToExportReadyState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — the supplied password decrypts the key
            val fileData = "identity_data".toByteArray()
            val mockUri = mockk<Uri>()
            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns fileData
            coEvery { mockRepository.exportIdentity("id1", fileData) } returns Result.success(mockUri)

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = false, password = "pw".toCharArray())
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val exportState = awaitItem()
                assertTrue(exportState is IdentityManagerUiState.ExportReady)
                assertEquals(mockUri, (exportState as IdentityManagerUiState.ExportReady).uri)
            }
        }

    @Test
    fun continueExport_clearsCachedKeyBeforeDecrypt() =
        runTest {
            val viewModel = createTestViewModel()

            val fileData = "identity_data".toByteArray()
            val mockUri = mockk<Uri>()
            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns fileData
            coEvery { mockRepository.exportIdentity("id1", fileData) } returns Result.success(mockUri)

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = false, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then — the export completed AND the cache clear MUST have happened
                // before the decrypt, otherwise a stale cached key bypasses the
                // password check entirely.
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.ExportReady)
                coVerifyOrder {
                    mockRepository.clearCachedKey("id1")
                    mockKeyProvider.getDecryptedKeyData("id1", null)
                }
            }
        }

    @Test
    fun continueExport_portableIdentity_exportsEncryptedBlobWithoutDecrypt() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — the identity is in portable (v3) encrypted form: the
            // device layer peels without any password, and the exported
            // artifact is the password blob itself, never the plaintext.
            val portableBlob = ByteArray(124) { it.toByte() }
            val mockUri = mockk<Uri>()
            coEvery { mockKeyProvider.getPortableEncryptedKeyData("id1") } returns
                Result.success(portableBlob)
            coEvery { mockRepository.exportIdentity("id1", portableBlob) } returns Result.success(mockUri)

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When — password is null: no password is required to export.
                viewModel.continueExport("id1", "/test/path", asText = false, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then — the blob goes to the share flow and the native
                // plaintext export path is never touched.
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val exportState = awaitItem()
                assertTrue(exportState is IdentityManagerUiState.ExportReady)
                assertEquals(mockUri, (exportState as IdentityManagerUiState.ExportReady).uri)
                coVerify(exactly = 0) { mockRepository.clearCachedKey("id1") }
                coVerify(exactly = 0) { mockKeyProvider.getDecryptedKeyData(any(), any()) }
                coVerify(exactly = 0) { mockProtocol.exportIdentityFile(any(), any()) }
            }
        }

    @Test
    fun requestExport_protectedIdentity_emitsAuthRequiredNeedingPassword() =
        runTest {
            val viewModel = createTestViewModel()

            coEvery { mockRepository.requiresPassword("id1") } returns true

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.requestExport("id1", "/test/path", asText = false)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                val authState = awaitItem()
                assertTrue(authState is IdentityManagerUiState.ExportAuthRequired)
                assertTrue((authState as IdentityManagerUiState.ExportAuthRequired).needsPassword)
            }
        }

    @Test
    fun requestExport_unprotectedIdentity_emitsAuthRequiringDeviceCredential() =
        runTest {
            val viewModel = createTestViewModel()

            coEvery { mockRepository.requiresPassword("id1") } returns false

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.requestExport("id1", "/test/path", asText = true)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                val authState = awaitItem()
                assertTrue(authState is IdentityManagerUiState.ExportAuthRequired)
                assertEquals(false, (authState as IdentityManagerUiState.ExportAuthRequired).needsPassword)
                assertEquals(true, (authState as IdentityManagerUiState.ExportAuthRequired).asText)
            }
        }

    // ========== Import Identity from Base32 Tests ==========

    /** A valid 64-byte identity key encoded as Base32. */
    private val testIdentityBytes = ByteArray(64) { (it * 3 + 17).toByte() }
    private val testBase32Key =
        network.columba.app.util.Base32
            .encode(testIdentityBytes)

    @Test
    fun importIdentityFromBase32_success_transitionsToSuccessState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.importIdentityFile(testIdentityBytes, "Shared Key") } returns
                mapOf(
                    "identity_hash" to "b32_hash",
                    "destination_hash" to "b32_dest",
                    "file_path" to "/data/identity_b32_hash",
                )
            coEvery { mockRepository.importIdentity(any(), any(), any(), any()) } returns
                Result.success(createTestIdentity(hash = "b32_hash"))

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentityFromBase32(testBase32Key, "Shared Key")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val successState = awaitItem()
                assertTrue(successState is IdentityManagerUiState.Success)
                assertEquals(
                    UiMessage.Text(R.string.identity_imported),
                    (successState as IdentityManagerUiState.Success).message,
                )
            }
        }

    @Test
    fun importIdentityFromBase32_invalidBase32_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When — garbage that isn't valid Base32
                viewModel.importIdentityFromBase32("not-valid-base32!@#", "Test")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    R.string.identity_invalid_base32_key,
                    ((errorState as IdentityManagerUiState.Error).message as UiMessage.Text).id,
                )
            }
        }

    @Test
    fun importIdentityFromBase32_wrongSize_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — valid Base32 but only 32 bytes (not 64)
            val shortKey =
                network.columba.app.util.Base32
                    .encode(ByteArray(32) { it.toByte() })

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentityFromBase32(shortKey, "Test")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    R.string.identity_invalid_key_size,
                    ((errorState as IdentityManagerUiState.Error).message as UiMessage.Text).id,
                )
            }
        }

    @Test
    fun importIdentityFromBase32_pythonError_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.importIdentityFile(any(), any()) } returns mockPythonError()

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentityFromBase32(testBase32Key, "Test")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("Python error occurred"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    @Test
    fun importIdentityFromBase32_duplicateIdentity_transitionsToErrorState() =
        runTest {
            // Given — identity already exists in the repository
            val existingIdentity = createTestIdentity(hash = "existing_hash", displayName = "My Key")
            every { mockRepository.allIdentities } returns MutableStateFlow(listOf(existingIdentity))
            val viewModel = createTestViewModel()

            // WhileSubscribed requires an active collector for identities to populate
            val identitiesJob = launch { viewModel.identities.collect {} }
            advanceUntilIdle()

            coEvery { mockProtocol.importIdentityFile(any(), any()) } returns
                mapOf(
                    "identity_hash" to "existing_hash",
                    "destination_hash" to "existing_dest",
                    "file_path" to "/data/identity_existing",
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentityFromBase32(testBase32Key, "Duplicate")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Text(R.string.identity_already_exists, listOf("My Key")),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }

            identitiesJob.cancel()
        }

    @Test
    fun importIdentityFromBase32_databaseError_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.importIdentityFile(any(), any()) } returns
                mapOf(
                    "identity_hash" to "new_hash",
                    "destination_hash" to "new_dest",
                    "file_path" to "/data/identity_new",
                )
            coEvery { mockRepository.importIdentity(any(), any(), any(), any()) } returns
                Result.failure(RuntimeException("DB write failed"))

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentityFromBase32(testBase32Key, "Test")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("DB write failed"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    // ========== Export Identity as Text Tests ==========

    @Test
    fun exportIdentityAsText_success_transitionsToExportTextReadyState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val fileData = ByteArray(64) { it.toByte() }
            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), "/test/path") } returns fileData

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = true, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val exportState = awaitItem()
                assertTrue(exportState is IdentityManagerUiState.ExportTextReady)
                coVerify(exactly = 0) { promptSettings.markBackupHandled(any()) }

                // Verify round-trip: decode the Base32 string back to bytes
                val decoded =
                    network.columba.app.util.Base32.decode(
                        (exportState as IdentityManagerUiState.ExportTextReady).base32String,
                    )
                assertArrayEquals(fileData, decoded)
            }
        }

    @Test
    fun exportIdentityAsText_emptyFileData_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns byteArrayOf()

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = true, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Text(R.string.identity_export_failed),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    @Test
    fun exportIdentityAsText_protocolException_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.exportIdentityFile(any(), any()) } throws
                RuntimeException("Service not connected")

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.continueExport("id1", "/test/path", asText = true, password = null)
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    UiMessage.Raw("Service not connected"),
                    (errorState as IdentityManagerUiState.Error).message,
                )
            }
        }

    // ========== Import Identity from Backup Tests ==========

    @Test
    fun importIdentityFromBackup_success_transitionsToSuccessState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — build a gzipped tar containing a 64-byte identity
            val identityData = ByteArray(64) { (it * 5).toByte() }
            val tarBytes = buildTestTar("Sideband Backup/primary_identity", identityData)
            val gzipBytes = gzipCompress(tarBytes)

            val mockUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()
            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(mockUri) } returns ByteArrayInputStream(gzipBytes)

            coEvery { mockProtocol.importIdentityFile(identityData, "From Backup") } returns
                mapOf(
                    "identity_hash" to "backup_hash",
                    "destination_hash" to "backup_dest",
                    "file_path" to "/data/identity_backup",
                )
            coEvery { mockRepository.importIdentity(any(), any(), any(), any()) } returns
                Result.success(createTestIdentity(hash = "backup_hash"))

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentityFromBackup(mockUri, "From Backup")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                // Second loading state: "Importing identity..."
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val successState = awaitItem()
                assertTrue(successState is IdentityManagerUiState.Success)
                assertEquals(
                    UiMessage.Text(R.string.identity_imported_from_backup),
                    (successState as IdentityManagerUiState.Success).message,
                )
            }
        }

    @Test
    fun importIdentityFromBackup_wrongIdentitySize_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — tar contains a 32-byte file (not 64)
            val shortData = ByteArray(32) { it.toByte() }
            val tarBytes = buildTestTar("Sideband Backup/primary_identity", shortData)
            val gzipBytes = gzipCompress(tarBytes)

            val mockUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()
            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(mockUri) } returns ByteArrayInputStream(gzipBytes)

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentityFromBackup(mockUri, "Bad Backup")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    R.string.identity_invalid_backup_key_size,
                    ((errorState as IdentityManagerUiState.Error).message as UiMessage.Text).id,
                )
            }
        }

    @Test
    fun importIdentityFromBackup_nullInputStream_transitionsToErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val mockUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()
            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(mockUri) } returns null

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                // When
                viewModel.importIdentityFromBackup(mockUri, "Test")
                testDispatcher.scheduler.advanceUntilIdle()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                val errorState = awaitItem()
                assertTrue(errorState is IdentityManagerUiState.Error)
                assertEquals(
                    R.string.identity_open_backup_failed,
                    ((errorState as IdentityManagerUiState.Error).message as UiMessage.Text).id,
                )
            }
        }

    // ========== Backup Test Helpers ==========

    /** Build a minimal tar archive with one entry. */
    private fun buildTestTar(
        name: String,
        data: ByteArray,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val header = ByteArray(512)
        // Name field (0-99)
        name.toByteArray(Charsets.US_ASCII).copyInto(header, 0, 0, minOf(name.length, 100))
        // Size field (124-135), octal
        data.size
            .toString(8)
            .padStart(11, '0')
            .toByteArray(Charsets.US_ASCII)
            .copyInto(header, 124)
        header[156] = '0'.code.toByte()
        out.write(header)
        out.write(data)
        val remainder = data.size % 512
        if (remainder > 0) out.write(ByteArray(512 - remainder))
        out.write(ByteArray(1024)) // end-of-archive
        return out.toByteArray()
    }

    /** Gzip-compress a byte array. */
    private fun gzipCompress(data: ByteArray): ByteArray {
        val bos = java.io.ByteArrayOutputStream()
        java.util.zip
            .GZIPOutputStream(bos)
            .use { it.write(data) }
        return bos.toByteArray()
    }

    // ========== SAF Export Save Tests ==========

    @Test
    fun exportIdentity_storesExportedUriForSAFSave() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            val fileData = "identity_data".toByteArray()
            val mockUri = mockk<Uri>()

            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns fileData
            coEvery { mockRepository.exportIdentity("id1", fileData) } returns Result.success(mockUri)

            // When
            viewModel.continueExport("id1", "/test/path", asText = false, password = null)
            testDispatcher.scheduler.advanceUntilIdle()

            // Then — state is ExportReady (URI stored internally for subsequent SAF save)
            viewModel.uiState.test {
                val state = awaitItem()
                coVerify(exactly = 0) { promptSettings.markBackupHandled(any()) }
                assertTrue(state is IdentityManagerUiState.ExportReady)
                assertEquals(mockUri, (state as IdentityManagerUiState.ExportReady).uri)
            }
        }

    @Test
    fun saveExportedIdentityToFile_success_copiesFileAndSetsSuccess() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — export first to populate _exportedIdentityUri
            val fileData = "identity_data".toByteArray()
            val sourceUri = mockk<Uri>()
            val destinationUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()

            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns fileData
            coEvery { mockRepository.exportIdentity("id1", fileData) } returns Result.success(sourceUri)

            viewModel.continueExport("id1", "/test/path", asText = false, password = null)
            testDispatcher.scheduler.advanceUntilIdle()

            // Mock ContentResolver streams for the save operation
            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(sourceUri) } returns ByteArrayInputStream(fileData)
            every { mockContentResolver.openOutputStream(destinationUri) } returns java.io.ByteArrayOutputStream()

            // When
            viewModel.saveExportedIdentityToFile(destinationUri)
            // Wait for Dispatchers.IO work on real threads
            testDispatcher.scheduler.advanceUntilIdle()
            withContext(Dispatchers.Default) { kotlinx.coroutines.delay(200) }
            testDispatcher.scheduler.advanceUntilIdle()

            // Then
            viewModel.uiState.test {
                val state = awaitItem()
                coVerify { promptSettings.markBackupHandled("id1") }
                assertTrue("Expected Success but was $state", state is IdentityManagerUiState.Success)
                assertEquals(
                    UiMessage.Text(R.string.identity_exported),
                    (state as IdentityManagerUiState.Success).message,
                )
            }
        }

    @Test
    fun saveExportedIdentityToFile_failure_setsErrorState() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — export first to populate _exportedIdentityUri
            val fileData = "identity_data".toByteArray()
            val sourceUri = mockk<Uri>()
            val destinationUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()

            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns fileData
            coEvery { mockRepository.exportIdentity("id1", fileData) } returns Result.success(sourceUri)

            viewModel.continueExport("id1", "/test/path", asText = false, password = null)
            testDispatcher.scheduler.advanceUntilIdle()

            // Mock ContentResolver to return null (simulates file open failure)
            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(sourceUri) } returns null

            // When
            viewModel.saveExportedIdentityToFile(destinationUri)
            // Wait for Dispatchers.IO work on real threads
            testDispatcher.scheduler.advanceUntilIdle()
            withContext(Dispatchers.Default) { kotlinx.coroutines.delay(200) }
            testDispatcher.scheduler.advanceUntilIdle()

            // Then
            viewModel.uiState.test {
                val state = awaitItem()
                assertTrue("Expected Error but was $state", state is IdentityManagerUiState.Error)
                coVerify(exactly = 0) { promptSettings.markBackupHandled(any()) }
                assertEquals(
                    R.string.identity_open_file_failed,
                    ((state as IdentityManagerUiState.Error).message as UiMessage.Text).id,
                )
            }
        }

    @Test
    fun saveExportedIdentityToFile_noExportedUri_doesNothing() =
        runTest {
            val viewModel = createTestViewModel()

            val destinationUri = mockk<Uri>()

            // When — no prior export, so _exportedIdentityUri is null
            viewModel.saveExportedIdentityToFile(destinationUri)
            testDispatcher.scheduler.advanceUntilIdle()

            // Then — state remains Idle
            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)
            }
        }

    @Test
    fun saveExportedIdentityToFile_clearsUriAfterSuccess() =
        runTest {
            val viewModel = createTestViewModel()

            // Given — export first
            val fileData = "identity_data".toByteArray()
            val sourceUri = mockk<Uri>()
            val destinationUri = mockk<Uri>()
            val secondDestinationUri = mockk<Uri>()
            val mockContentResolver = mockk<ContentResolver>()

            coEvery { mockProtocol.exportIdentityFile(any<ByteArray>(), any()) } returns fileData
            coEvery { mockRepository.exportIdentity("id1", fileData) } returns Result.success(sourceUri)

            viewModel.continueExport("id1", "/test/path", asText = false, password = null)
            testDispatcher.scheduler.advanceUntilIdle()

            every { mockContext.contentResolver } returns mockContentResolver
            every { mockContentResolver.openInputStream(sourceUri) } returns ByteArrayInputStream(fileData)
            every { mockContentResolver.openOutputStream(destinationUri) } returns java.io.ByteArrayOutputStream()

            // Save once — should succeed
            viewModel.saveExportedIdentityToFile(destinationUri)
            // Wait for Dispatchers.IO work on real threads
            testDispatcher.scheduler.advanceUntilIdle()
            withContext(Dispatchers.Default) { kotlinx.coroutines.delay(200) }
            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Success)
            }

            // When — try to save again (URI should be cleared)
            viewModel.saveExportedIdentityToFile(secondDestinationUri)
            testDispatcher.scheduler.advanceUntilIdle()

            // Then — state stays Success (no-op because URI was nulled)
            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Success)
            }
        }

    // ========== Reset UI State Tests ==========

    @Test
    fun resetUiState_transitionsToIdle() =
        runTest {
            val viewModel = createTestViewModel()

            // Given - set state to Error
            coEvery { mockRepository.updateDisplayName(any(), any()) } returns
                Result.failure(
                    RuntimeException("Error"),
                )

            viewModel.uiState.test {
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)

                viewModel.renameIdentity("id1", "Name")
                testDispatcher.scheduler.advanceUntilIdle()

                assertTrue(awaitItem() is IdentityManagerUiState.Loading)
                assertTrue(awaitItem() is IdentityManagerUiState.Error)

                // When
                viewModel.resetUiState()

                // Then
                assertTrue(awaitItem() is IdentityManagerUiState.Idle)
            }
        }

    // ========== Python Integration Verification ==========

    @Test
    fun createNewIdentity_callsPythonWithCorrectDisplayName() =
        runTest {
            val viewModel = createTestViewModel()

            // Given
            coEvery { mockProtocol.createIdentityWithName("My Work Identity") } returns mockPythonCreateSuccess()
            coEvery { mockRepository.createIdentity(any(), any(), any(), any(), any()) } returns
                Result.success(
                    createTestIdentity(),
                )

            // When
            viewModel.createNewIdentity("My Work Identity")
            testDispatcher.scheduler.advanceUntilIdle()

            // Then - verify the call was made and assert final state
            coVerify { mockProtocol.createIdentityWithName("My Work Identity") }
            viewModel.uiState.test {
                val state = awaitItem()
                assertTrue("Expected Success state after identity creation", state is IdentityManagerUiState.Success)
            }
        }

    @Test
    fun deleteIdentity_callsPythonWithCorrectHash() =
        runTest {
            // Given
            every { mockRepository.allIdentities } returns MutableStateFlow(emptyList())
            every { mockRepository.activeIdentity } returns MutableStateFlow(createTestIdentity(hash = "active", isActive = true))
            val viewModel = IdentityManagerViewModel(mockContext, mockRepository, mockKeyProvider, mockProtocol, mockInterfaceConfigManager, promptSettings)

            coEvery { mockRepository.deleteIdentity(any()) } returns Result.success(Unit)

            // When
            viewModel.deleteIdentity("id_to_delete")
            testDispatcher.scheduler.advanceUntilIdle()

            // Then - verify the calls were made and assert final state
            coVerify { mockRepository.deleteIdentity("id_to_delete") }
            viewModel.uiState.test {
                val state = awaitItem()
                assertTrue("Expected Success state after identity deletion", state is IdentityManagerUiState.Success)
            }
        }
}
