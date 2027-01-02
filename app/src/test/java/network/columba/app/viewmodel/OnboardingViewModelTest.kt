package network.columba.app.viewmodel

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import app.cash.turbine.test
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.notifications.NotificationHelper
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.SyncAttempt
import network.columba.app.service.SyncAttemptUpdate
import network.columba.app.service.SyncProgress
import network.columba.app.service.SyncResult
import network.columba.app.ui.screens.onboarding.OnboardingConnectionStatus
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import network.columba.app.ui.screens.onboarding.OnboardingRetrievalStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Unit tests for OnboardingViewModel.
 * Tests state management, interface creation, and onboarding flow.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private lateinit var mockSettingsRepository: SettingsRepository
    private lateinit var mockIdentityRepository: IdentityRepository
    private lateinit var mockInterfaceRepository: InterfaceRepository
    private lateinit var mockInterfaceConfigManager: InterfaceConfigManager
    private lateinit var mockNotificationHelper: NotificationHelper
    private val propagationNodes = mockk<PropagationNodeManager>()
    private val transportAdmin = mockk<RnsTransportAdmin>()
    private lateinit var mockRnsCore: network.columba.app.rns.api.RnsCore
    private lateinit var mockRnsLxmf: network.columba.app.rns.api.RnsLxmf
    private lateinit var savedStateHandle: androidx.lifecycle.SavedStateHandle
    private lateinit var propagationFlow: MutableStateFlow<PropagationState>
    private lateinit var rnodeAvailableFlow: MutableStateFlow<Boolean>
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        mockSettingsRepository = mockk()
        coEvery { mockSettingsRepository.getAutoRetrieveEnabled() } returns false
        mockIdentityRepository = mockk()
        mockInterfaceRepository = mockk()
        mockInterfaceConfigManager = mockk()
        mockNotificationHelper = mockk()
        mockRnsCore = mockk()
        mockRnsLxmf = mockk()
        savedStateHandle = androidx.lifecycle.SavedStateHandle()
        propagationFlow = MutableStateFlow(PropagationState.IDLE)
        rnodeAvailableFlow = MutableStateFlow(false)
        every { mockRnsCore.networkStatus } returns
            MutableStateFlow(network.columba.app.rns.api.model.NetworkStatus.READY)
        every { mockRnsCore.observeAnnounces() } returns emptyFlow()
        every { mockRnsLxmf.propagationStateFlow } returns propagationFlow
        every { transportAdmin.interfaceStatusChanged } returns MutableSharedFlow()
        every { transportAdmin.rnodeAvailableFlow } returns rnodeAvailableFlow
        every { transportAdmin.getBleConnectionDetails() } returns "[]"
        coEvery { transportAdmin.isSharedInstanceAvailable() } returns false
        coEvery { transportAdmin.isHostingSharedInstance() } returns false
        coEvery { mockNotificationHelper.setMessagePrivacyLevel(any()) } just Runs

        // Default stubs for SettingsRepository
        coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(false)
        coEvery { mockSettingsRepository.notificationPrivacyLevelFlow } returns MutableStateFlow(NotificationPrivacyLevel.FULL)
        coEvery { mockSettingsRepository.needsIdentityUnlockFlow } returns MutableStateFlow(false)
        coEvery { mockSettingsRepository.markOnboardingCompleted() } just Runs
        coEvery { mockSettingsRepository.markCrashReportingPromptSeen() } just Runs

        // Default stubs for IdentityRepository
        coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
        coEvery { mockIdentityRepository.updateDisplayName(any(), any()) } returns Result.success(Unit)

        // Default stubs for InterfaceRepository
        every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(emptyList())
        every { mockInterfaceRepository.allInterfaces } returns MutableStateFlow(emptyList())
        coEvery { mockInterfaceRepository.toggleInterfaceEnabled(any(), any()) } just Runs
        coEvery { mockInterfaceRepository.insertInterface(any()) } returns 1L

        coEvery { mockInterfaceConfigManager.applyInterfaceChanges() } returns Result.success(Unit)
        coEvery { mockInterfaceConfigManager.applyForOnboarding() } returns Result.success(Unit)
        coEvery { transportAdmin.getInterfaceStats(any()) } returns mapOf("online" to true)
        coEvery { mockInterfaceRepository.replaceOnboardingTcp(any(), any(), any()) } returns true
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
        clearAllMocks()
    }

    private fun createViewModel(): OnboardingViewModel =
        OnboardingViewModel(
            mockSettingsRepository,
            mockIdentityRepository,
            mockInterfaceRepository,
            mockInterfaceConfigManager,
            mockNotificationHelper,
            transportAdmin,
            mockRnsCore,
            mockRnsLxmf,
            savedStateHandle,
            propagationNodes,
        )

    private fun createTestIdentity(
        hash: String = "test_hash",
        displayName: String = "Test",
    ) = LocalIdentityEntity(
        identityHash = hash,
        displayName = displayName,
        destinationHash = "dest_$hash",
        filePath = "/data/identity_$hash",
        createdTimestamp = System.currentTimeMillis(),
        lastUsedTimestamp = System.currentTimeMillis(),
        isActive = true,
    )

    private fun createInterfaceEntity(
        id: Long,
        type: String,
        name: String,
        enabled: Boolean = true,
    ) = InterfaceEntity(
        id = id,
        name = name,
        type = type,
        enabled = enabled,
        configJson = "{}",
        displayOrder = id.toInt(),
    )

    // ========== Initial State Tests ==========

    @Test
    fun `initial state has loading true`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isLoading) // After init, loading should be false
            }
        }

    @Test
    fun `initial state has AUTO interface selected by default`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.selectedInterfaces.contains(OnboardingInterfaceType.AUTO))
                assertEquals(1, state.selectedInterfaces.size)
            }
        }

    @Test
    fun `initial state has empty display name`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("", state.displayName)
            }
        }

    @Test
    fun `checks onboarding status on init`() =
        runTest {
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.hasCompletedOnboarding)
            }
        }

    // ========== Onboarding Status Tests ==========

    @Test
    fun `shows onboarding on fresh install even if an identity already exists`() =
        runTest {
            // Cold boot of the app creates a Reticulum identity before the user hits Welcome,
            // so "identity exists + hasCompleted=false" is the fresh-install shape — not a
            // pre-onboarding upgrade. Trusting the persisted flag alone keeps the welcome
            // flow visible; users upgrading from the brief pre-onboarding window can Skip.
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(false)
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns createTestIdentity()

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertFalse("Should show onboarding regardless of existing identity", state.hasCompletedOnboarding)
                assertFalse(state.isLoading)
            }
            coVerify(exactly = 0) { mockSettingsRepository.markOnboardingCompleted() }
        }

    @Test
    fun `does not mark upgrade when no identity exists`() =
        runTest {
            // Given: DataStore has no onboarding key and no identity exists (fresh install)
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(false)
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null

            // When: ViewModel is created
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Then: Should show onboarding wizard
            viewModel.state.test {
                val state = awaitItem()
                assertFalse("Fresh install should not skip onboarding", state.hasCompletedOnboarding)
                assertFalse(state.isLoading)
            }
            coVerify(exactly = 0) { mockSettingsRepository.markOnboardingCompleted() }
        }

    @Test
    fun `skips identity check when onboarding already completed`() =
        runTest {
            // Given: Onboarding already marked complete in DataStore
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)

            // When: ViewModel is created
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Then: Should skip identity check entirely
            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.hasCompletedOnboarding)
                assertFalse(state.isLoading)
            }
            coVerify(exactly = 0) { mockIdentityRepository.getActiveIdentitySync() }
        }

    @Test
    fun `onboarding status read failure still dismisses loading and does not mark onboarding complete`() =
        runTest {
            // Given: DataStore read throws (Keystore/DB/etc. error)
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } throws RuntimeException("DataStore error")

            // When: ViewModel is created
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Then: Should not be stuck loading, and onboarding should not be marked complete
            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.hasCompletedOnboarding)
                assertFalse(state.isLoading)
            }
            coVerify(exactly = 0) { mockSettingsRepository.markOnboardingCompleted() }
        }

    // ========== Display Name Tests ==========

    @Test
    fun `updateDisplayName updates state`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.updateDisplayName("Tyler")
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("Tyler", state.displayName)
            }
        }

    @Test
    fun `updateDisplayName clears error`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            // First update with a name
            viewModel.updateDisplayName("Test")
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertNull(state.error)
            }
        }

    // ========== Interface Toggle Tests ==========

    @Test
    fun `toggleInterface adds interface when not selected`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.toggleInterface(OnboardingInterfaceType.BLE)
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.selectedInterfaces.contains(OnboardingInterfaceType.BLE))
                assertTrue(state.selectedInterfaces.contains(OnboardingInterfaceType.AUTO))
            }
        }

    @Test
    fun `toggleInterface removes interface when already selected`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            // AUTO is selected by default, toggle it off
            viewModel.toggleInterface(OnboardingInterfaceType.AUTO)
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.selectedInterfaces.contains(OnboardingInterfaceType.AUTO))
            }
        }

    @Test
    fun `toggleInterface can select multiple interfaces`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.toggleInterface(OnboardingInterfaceType.BLE)
            viewModel.toggleInterface(OnboardingInterfaceType.TCP)
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(3, state.selectedInterfaces.size)
                assertTrue(state.selectedInterfaces.contains(OnboardingInterfaceType.AUTO))
                assertTrue(state.selectedInterfaces.contains(OnboardingInterfaceType.BLE))
                assertTrue(state.selectedInterfaces.contains(OnboardingInterfaceType.TCP))
            }
        }

    // ========== Permission Result Tests ==========

    @Test
    fun `onBlePermissionsResult updates state when granted`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onBlePermissionsResult(allGranted = true, anyDenied = false)
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.blePermissionsGranted)
                assertFalse(state.blePermissionsDenied)
            }
        }

    @Test
    fun `onBlePermissionsResult removes BLE from selection when denied`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            // First add BLE
            viewModel.toggleInterface(OnboardingInterfaceType.BLE)
            advanceUntilIdle()

            // Then deny permissions
            viewModel.onBlePermissionsResult(allGranted = false, anyDenied = true)
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.selectedInterfaces.contains(OnboardingInterfaceType.BLE))
                assertTrue(state.blePermissionsDenied)
            }
        }

    // ========== Page Navigation Tests ==========

    @Test
    fun `setCurrentPage updates state`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.setCurrentPage(3)
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(3, state.currentPage)
            }
        }

    // ========== Complete Onboarding Tests ==========

    @Test
    fun `completeOnboarding saves display name`() =
        runTest {
            val viewModel = createViewModel()
            val testIdentity = createTestIdentity()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery { mockIdentityRepository.updateDisplayName(any(), any()) } returns Result.success(Unit)
            advanceUntilIdle()

            viewModel.updateDisplayName("Tyler")
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            coVerify { mockIdentityRepository.updateDisplayName(testIdentity.identityHash, "Tyler") }
            assertTrue(callbackCalled)
        }

    @Test
    fun `completeOnboarding uses default name when empty`() =
        runTest {
            val viewModel = createViewModel()
            val testIdentity = createTestIdentity()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery { mockIdentityRepository.updateDisplayName(any(), any()) } returns Result.success(Unit)
            advanceUntilIdle()

            // Don't set display name - should use default
            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            coVerify { mockIdentityRepository.updateDisplayName(testIdentity.identityHash, "Anonymous Peer") }
            assertTrue(callbackCalled)
        }

    @Test
    fun `completeOnboarding marks onboarding completed`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            assertTrue("Callback should be called on completion", callbackCalled)
            coVerify { mockSettingsRepository.markOnboardingCompleted() }
        }

    @Test
    fun `completeOnboarding persists the message privacy level`() =
        runTest {
            val requestedLevel = slot<NotificationPrivacyLevel>()
            coEvery { mockNotificationHelper.setMessagePrivacyLevel(capture(requestedLevel)) } just Runs
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.setNotificationPrivacyLevel(NotificationPrivacyLevel.NONE)
            viewModel.completeOnboarding { }
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("Level must be saved on completion", NotificationPrivacyLevel.NONE, requestedLevel.captured)
                assertEquals(NotificationPrivacyLevel.NONE, state.notificationPrivacyLevel)
            }
        }

    @Test
    fun `skipOnboarding persists the message privacy level`() =
        runTest {
            coEvery { mockInterfaceConfigManager.applyForOnboarding() } returns Result.success(Unit)
            val requestedLevel = slot<NotificationPrivacyLevel>()
            coEvery { mockNotificationHelper.setMessagePrivacyLevel(capture(requestedLevel)) } just Runs
            val viewModel = createViewModel()
            advanceUntilIdle()

            // The Permissions page's Skip action leaves through this path.
            viewModel.setNotificationPrivacyLevel(NotificationPrivacyLevel.NAME_ONLY)
            viewModel.skipOnboarding { }
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals("Skip must not discard the chosen level", NotificationPrivacyLevel.NAME_ONLY, requestedLevel.captured)
                assertTrue(state.hasCompletedOnboarding)
            }
        }

    @Test
    fun `completeOnboarding keeps the stored level when the initial read failed`() =
        runTest {
            // A failed settings read leaves the in-memory default; writing it would
            // re-enable message previews the user had turned off.
            coEvery { mockSettingsRepository.notificationPrivacyLevelFlow } throws IllegalStateException("read failed")
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.completeOnboarding { }
            advanceUntilIdle()

            assertTrue(viewModel.state.value.hasCompletedOnboarding)
            coVerify(exactly = 0) { mockNotificationHelper.setMessagePrivacyLevel(any()) }
        }

    @Test
    fun `skipOnboarding keeps the stored level when the initial read failed`() =
        runTest {
            coEvery { mockSettingsRepository.notificationPrivacyLevelFlow } throws IllegalStateException("read failed")
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.skipOnboarding { }
            advanceUntilIdle()

            assertTrue(viewModel.state.value.hasCompletedOnboarding)
            coVerify(exactly = 0) { mockNotificationHelper.setMessagePrivacyLevel(any()) }
        }

    @Test
    fun `completeOnboarding applies interface changes`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            assertTrue("Callback should be called on completion", callbackCalled)
            coVerify { mockInterfaceConfigManager.applyForOnboarding() }
        }

    @Test
    fun `completeOnboarding updates hasCompletedOnboarding state`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            advanceUntilIdle()

            viewModel.completeOnboarding { }
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.hasCompletedOnboarding)
                assertFalse(state.isSaving)
            }
        }

    // ========== Interface Creation Tests ==========

    @Test
    fun `completeOnboarding enables existing interface when selected`() =
        runTest {
            // Given: BLE interface exists but is disabled
            val existingBle = createInterfaceEntity(id = 1, type = "AndroidBLE", name = "Bluetooth LE", enabled = false)
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(existingBle))
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null

            val viewModel = createViewModel()
            advanceUntilIdle()

            // When: User selects BLE
            viewModel.toggleInterface(OnboardingInterfaceType.BLE)
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            // Then: BLE should be enabled
            assertTrue("Callback should be called on completion", callbackCalled)
            coVerify { mockInterfaceRepository.toggleInterfaceEnabled(1, true) }
        }

    @Test
    fun `completeOnboarding disables existing interface when not selected`() =
        runTest {
            // Given: BLE interface exists and is enabled
            val existingBle = createInterfaceEntity(id = 1, type = "AndroidBLE", name = "Bluetooth LE", enabled = true)
            val existingAuto = createInterfaceEntity(id = 2, type = "AutoInterface", name = "Local WiFi", enabled = true)
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(existingBle, existingAuto))
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null

            val viewModel = createViewModel()
            advanceUntilIdle()

            // When: User only has AUTO selected (default), BLE is not selected
            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            // Then: BLE should be disabled, AUTO should be enabled
            assertTrue("Callback should be called on completion", callbackCalled)
            coVerify { mockInterfaceRepository.toggleInterfaceEnabled(1, false) }
            coVerify { mockInterfaceRepository.toggleInterfaceEnabled(2, true) }
        }

    @Test
    fun `completeOnboarding creates interface when missing and selected`() =
        runTest {
            // Given: No interfaces exist
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(emptyList())
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            coEvery { mockInterfaceRepository.insertInterface(any()) } returns 1L

            val viewModel = createViewModel()
            advanceUntilIdle()

            // When: User has AUTO selected (default)
            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            // Then: AutoInterface should be created
            assertTrue("Callback should be called on completion", callbackCalled)
            coVerify { mockInterfaceRepository.insertInterface(match { it is InterfaceConfig.AutoInterface }) }
        }

    @Test
    fun `unchecked Internet disables all enabled saved TCP clients without replacing them`() =
        runTest {
            val saved =
                listOf(
                    createInterfaceEntity(10, "TCPClient", "Home"),
                    createInterfaceEntity(11, "TCPClient", "Work"),
                    createInterfaceEntity(12, "TCPClient", "Disabled", enabled = false),
                )
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(saved)
            val vm = createViewModel()
            advanceUntilIdle()

            var completions = 0
            vm.completeOnboarding { completions++ }
            advanceUntilIdle()
            vm.completeOnboarding { completions++ }
            vm.skipOnboarding { completions++ }
            advanceUntilIdle()

            assertEquals(1, completions)
            coVerify(exactly = 1) { mockInterfaceRepository.toggleInterfaceEnabled(10, false) }
            coVerify(exactly = 1) { mockInterfaceRepository.toggleInterfaceEnabled(11, false) }
            coVerify(exactly = 0) { mockInterfaceRepository.toggleInterfaceEnabled(12, any()) }
            coVerify(exactly = 0) { mockInterfaceRepository.replaceOnboardingTcp(any(), any(), any()) }
            coVerify(exactly = 0) { transportAdmin.getInterfaceStats(any()) }
            coVerify(exactly = 1) { mockInterfaceConfigManager.applyForOnboarding() }
        }

    @Test
    fun `completeOnboarding creates TCP interface with default server`() =
        runTest {
            // Given: No interfaces exist
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(emptyList())
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            coEvery { mockInterfaceRepository.insertInterface(any()) } returns 1L

            val viewModel = createViewModel()
            advanceUntilIdle()

            // When: User selects TCP
            viewModel.toggleInterface(OnboardingInterfaceType.TCP)
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            // Then: TCPClient should be created with default server
            assertTrue("Callback should be called on completion", callbackCalled)
            coVerify {
                mockInterfaceRepository.insertInterface(
                    match {
                        it is InterfaceConfig.TCPClient && it.enabled
                    },
                )
            }
        }

    @Test
    fun `completeOnboarding does not auto-create RNode interface`() =
        runTest {
            // Given: No interfaces exist
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(emptyList())
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            coEvery { mockInterfaceRepository.insertInterface(any()) } returns 1L

            val viewModel = createViewModel()
            advanceUntilIdle()

            // When: User selects RNODE
            viewModel.toggleInterface(OnboardingInterfaceType.RNODE)
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            // Then: RNode should NOT be auto-created (requires wizard)
            assertTrue("Callback should be called on completion", callbackCalled)
            coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(match { it is InterfaceConfig.RNode }) }
        }

    @Test
    fun `completeOnboarding handles all selected interfaces correctly`() =
        runTest {
            // Given: Some interfaces exist
            val existingAuto = createInterfaceEntity(id = 1, type = "AutoInterface", name = "Local WiFi", enabled = true)
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(existingAuto))
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            coEvery { mockInterfaceRepository.insertInterface(any()) } returns 2L

            val viewModel = createViewModel()
            advanceUntilIdle()

            // When: User selects AUTO, BLE, TCP
            viewModel.toggleInterface(OnboardingInterfaceType.BLE)
            viewModel.toggleInterface(OnboardingInterfaceType.TCP)
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.completeOnboarding { callbackCalled = true }
            advanceUntilIdle()

            // Then:
            assertTrue("Callback should be called on completion", callbackCalled)
            // - AUTO exists -> enable
            coVerify { mockInterfaceRepository.toggleInterfaceEnabled(1, true) }
            // - BLE doesn't exist -> create
            coVerify { mockInterfaceRepository.insertInterface(match { it is InterfaceConfig.AndroidBLE }) }
            // - TCP doesn't exist -> create
            coVerify { mockInterfaceRepository.insertInterface(match { it is InterfaceConfig.TCPClient }) }
        }

    // ========== Skip Onboarding Tests ==========

    @Test
    fun `skipOnboarding sets default display name`() =
        runTest {
            val viewModel = createViewModel()
            val testIdentity = createTestIdentity()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery { mockIdentityRepository.updateDisplayName(any(), any()) } returns Result.success(Unit)
            every { mockInterfaceRepository.allInterfaces } returns MutableStateFlow(emptyList())
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.skipOnboarding { callbackCalled = true }
            advanceUntilIdle()

            coVerify { mockIdentityRepository.updateDisplayName(testIdentity.identityHash, "Anonymous Peer") }
            assertTrue(callbackCalled)
        }

    @Test
    fun `skipOnboarding creates only AutoInterface`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            every { mockInterfaceRepository.allInterfaces } returns MutableStateFlow(emptyList())
            coEvery { mockInterfaceRepository.insertInterface(any()) } returns 1L
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.skipOnboarding { callbackCalled = true }
            advanceUntilIdle()

            // Only AutoInterface should be created
            assertTrue("Callback should be called on skip", callbackCalled)
            coVerify(exactly = 1) { mockInterfaceRepository.insertInterface(match { it is InterfaceConfig.AutoInterface }) }
            coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(match { it is InterfaceConfig.AndroidBLE }) }
            coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(match { it is InterfaceConfig.TCPClient }) }
        }

    @Test
    fun `skipOnboarding does not create duplicate AutoInterface`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            val existingAuto = createInterfaceEntity(1, "AutoInterface", "Local WiFi")
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(existingAuto))
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.skipOnboarding { callbackCalled = true }
            advanceUntilIdle()

            // Should not insert new interface since AutoInterface already exists
            assertTrue("Callback should be called on skip", callbackCalled)
            coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(any()) }
        }

    @Test
    fun `skipOnboarding marks onboarding completed`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            every { mockInterfaceRepository.allInterfaces } returns MutableStateFlow(emptyList())
            advanceUntilIdle()

            var callbackCalled = false
            viewModel.skipOnboarding { callbackCalled = true }
            advanceUntilIdle()

            assertTrue("Callback should be called on skip", callbackCalled)
            coVerify { mockSettingsRepository.markOnboardingCompleted() }
        }

    @Test
    fun `skipOnboarding updates hasCompletedOnboarding state`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            every { mockInterfaceRepository.allInterfaces } returns MutableStateFlow(emptyList())
            advanceUntilIdle()

            viewModel.skipOnboarding { }
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.hasCompletedOnboarding)
                assertFalse(state.isSaving)
            }
        }

    // ========== Error Handling Tests ==========

    @Test
    fun `completeOnboarding sets error state on exception`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } throws RuntimeException("Test error")
            advanceUntilIdle()

            viewModel.completeOnboarding { }
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(UiMessage.Raw("Test error"), state.error)
                assertFalse(state.isSaving)
            }
        }

    @Test
    fun `skipOnboarding sets error state on exception`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } throws RuntimeException("Skip error")
            advanceUntilIdle()

            viewModel.skipOnboarding { }
            advanceUntilIdle()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(UiMessage.Raw("Skip error"), state.error)
                assertFalse(state.isSaving)
            }
        }

    // ========== isSaving State Tests ==========

    @Test
    fun `completeOnboarding sets isSaving to true during operation`() =
        runTest {
            val viewModel = createViewModel()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
            advanceUntilIdle()

            assertFalse(viewModel.state.value.isSaving)

            viewModel.completeOnboarding { }

            // completeOnboarding sets the flag before launching its suspend work.
            assertTrue(viewModel.state.value.isSaving)

            advanceUntilIdle()
            assertFalse(viewModel.state.value.isSaving)
        }

    @Test
    fun `offline after successful apply offers a second host and blocks duplicate completion`() =
        runTest {
            savedStateHandle["onboarding_server_order"] = listOf("rns.kin.earth", "rmap.world")
            coEvery { transportAdmin.getInterfaceStats("rns.kin.earth") } returns mapOf("online" to false)
            val vm = createViewModel()
            advanceUntilIdle()
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            var completions = 0
            vm.completeOnboarding { completions++ }
            vm.completeOnboarding { completions++ }
            advanceUntilIdle()
            assertTrue(vm.state.value.isSaving)
            assertEquals(
                "rmap.world:4242",
                vm.state.value.connectionPrompt
                    ?.alternative,
            )
            assertEquals(0, completions)
            coVerify(exactly = 0) { mockSettingsRepository.markOnboardingCompleted() }
            coVerify(exactly = 0) { mockInterfaceRepository.replaceOnboardingTcp(any(), any(), any()) }
            vm.completeOnboarding { completions++ }
            vm.answerConnectionPrompt(true)
            advanceUntilIdle()
            coVerify(exactly = 1) {
                mockInterfaceRepository.replaceOnboardingTcp(
                    1L,
                    match { it.targetHost == "rns.kin.earth" },
                    match { it.targetHost == "rmap.world" },
                )
            }
            coVerify(exactly = 2) { mockInterfaceConfigManager.applyForOnboarding() }
            coVerify { transportAdmin.getInterfaceStats("rmap.world") }
            assertFalse(vm.state.value.isSaving)
            assertEquals(1, completions)
        }

    @Test
    fun `no more than three hosts even when all are offline`() =
        runTest {
            coEvery { transportAdmin.getInterfaceStats(any()) } returns null
            val vm = createViewModel()
            advanceUntilIdle()
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            vm.completeOnboarding {}
            advanceUntilIdle()
            repeat(2) {
                assertTrue(
                    vm.state.value.connectionPrompt
                        ?.alternative != null,
                )
                vm.answerConnectionPrompt(true)
                advanceUntilIdle()
            }
            assertEquals(3, vm.state.value.tcpAttemptedHosts.size)
            assertNull(
                vm.state.value.connectionPrompt
                    ?.alternative,
            )
            vm.answerConnectionPrompt(false)
            advanceUntilIdle()
            coVerify(exactly = 3) { mockInterfaceConfigManager.applyForOnboarding() }
            assertTrue(vm.state.value.hasCompletedOnboarding)
        }

    @Test
    fun `apply failure never rotates the server`() =
        runTest {
            coEvery { mockInterfaceConfigManager.applyForOnboarding() } returns Result.failure(IllegalStateException("snapshot"))
            val vm = createViewModel()
            advanceUntilIdle()
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            vm.completeOnboarding {}
            advanceUntilIdle()
            assertTrue(vm.state.value.connectionPrompt != null)
            assertNull(
                vm.state.value.connectionPrompt
                    ?.alternative,
            )
            vm.answerConnectionPrompt(false)
            advanceUntilIdle()
            coVerify(exactly = 1) { mockInterfaceConfigManager.applyForOnboarding() }
            coVerify(exactly = 0) { mockInterfaceRepository.replaceOnboardingTcp(any(), any(), any()) }
            assertFalse(vm.state.value.hasCompletedOnboarding)
            assertFalse(vm.state.value.isSaving)
            assertFalse(vm.state.value.verification.configured)
            coVerify(exactly = 0) { transportAdmin.getInterfaceStats(any()) }
        }

    @Test
    fun `existing community hostname with custom port never participates in fallback`() =
        runTest {
            val saved = createInterfaceEntity(42, "TCPClient", "Home relay")
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(saved))
            every { mockInterfaceRepository.entityToConfig(saved) } returns
                InterfaceConfig.TCPClient(name = "Home relay", targetHost = "rns.kin.earth", targetPort = 12345)
            coEvery { transportAdmin.getInterfaceStats("Home relay") } returns mapOf("online" to false)
            val vm = createViewModel()
            advanceUntilIdle()
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            vm.completeOnboarding {}
            advanceUntilIdle()
            assertEquals(
                "rns.kin.earth:12345",
                vm.state.value.connectionPrompt
                    ?.endpoint,
            )
            assertNull(
                vm.state.value.connectionPrompt
                    ?.alternative,
            )
            vm.answerConnectionPrompt(true)
            advanceUntilIdle()
            coVerify(exactly = 0) { mockInterfaceRepository.replaceOnboardingTcp(any(), any(), any()) }
            coVerify(exactly = 1) { mockInterfaceConfigManager.applyForOnboarding() }
        }

    // ========== TCP community server fallback (first-message plan §2) ==========

    @Test
    fun `community server preview survives recreation`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()
            val server = requireNotNull(viewModel.nextCommunityServer())
            assertEquals("${server.host}:${server.port}", viewModel.state.value.tcpEndpoint)
            assertEquals(server, createViewModel().nextCommunityServer())
        }

    @Test
    fun `nextCommunityServer advances to next distinct server after attempt`() =
        runTest {
            val viewModel = createViewModel()
            val hosts = mutableSetOf<String>()
            repeat(3) {
                val host = requireNotNull(viewModel.nextCommunityServer()).host
                assertTrue(hosts.add(host))
                viewModel.recordTcpServerAttempt(host)
            }
        }

    @Test
    fun `nextCommunityServer returns null after bounded attempts`() =
        runTest {
            val viewModel = createViewModel()
            repeat(OnboardingViewModel.MAX_TCP_SERVER_ATTEMPTS) {
                viewModel.nextCommunityServer()?.let { viewModel.recordTcpServerAttempt(it.host) }
            }
            assertEquals(null, viewModel.nextCommunityServer())
        }

    @Test
    fun `retry after verification allows another apply`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            vm.completeOnboarding { }
            advanceUntilIdle()

            vm.retryConnectionVerification()
            advanceUntilIdle()

            assertTrue(vm.state.value.verification.configured)
            assertFalse(vm.state.value.isSaving)
            coVerify(exactly = 2) { mockInterfaceConfigManager.applyForOnboarding() }
        }

    @Test
    fun `editing connections allows another apply`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            vm.completeOnboarding { }
            advanceUntilIdle()

            vm.editConnections()
            vm.completeOnboarding { }
            advanceUntilIdle()

            assertTrue(vm.state.value.verification.configured)
            assertFalse(vm.state.value.isSaving)
            coVerify(exactly = 2) { mockInterfaceConfigManager.applyForOnboarding() }
        }

    @Test
    fun `offline finish persists non-network choices`() =
        runTest {
            val identity = createTestIdentity()
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns identity
            val vm = createViewModel()
            advanceUntilIdle()

            vm.updateDisplayName("Offline User")
            vm.setNotificationPrivacyLevel(NotificationPrivacyLevel.NONE)
            vm.finishOnboarding { }
            advanceUntilIdle()

            coVerify { mockIdentityRepository.updateDisplayName(identity.identityHash, "Offline User") }
            coVerify { mockNotificationHelper.setMessagePrivacyLevel(NotificationPrivacyLevel.NONE) }
            coVerify(exactly = 0) { mockSettingsRepository.markCrashReportingPromptSeen() }
            coVerify(exactly = 0) { mockSettingsRepository.setCrashReportingConsent(any()) }
            coVerify(exactly = 0) { mockInterfaceConfigManager.applyForOnboarding() }
            assertEquals("Offline User", vm.state.value.displayName)
            assertEquals(NotificationPrivacyLevel.NONE, vm.state.value.notificationPrivacyLevel)
            assertTrue(vm.state.value.hasCompletedOnboarding)
            assertFalse(vm.state.value.verificationPending)
        }

    @Test
    fun `visible pending verification refreshes periodically`() =
        runTest {
            savedStateHandle =
                androidx.lifecycle.SavedStateHandle().apply {
                    set("onboarding_verification_pending", true)
                }
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)
            val auto = createInterfaceEntity(1, "AutoInterface", "Local WiFi")
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(auto))
            every { mockInterfaceRepository.entityToConfig(auto) } returns
                InterfaceConfig.AutoInterface(name = "Local WiFi", enabled = true)

            var statsCalls = 0
            coEvery { transportAdmin.getInterfaceStats("Local WiFi") } answers {
                statsCalls++
                mapOf("online" to true)
            }
            val vm = createViewModel()
            vm.presentation.setResumed(this, true)
            runCurrent()
            val initialStatsCalls = statsCalls
            assertTrue(initialStatsCalls >= 1)

            advanceTimeBy(5_000)
            runCurrent()

            assertTrue(statsCalls > initialStatsCalls)
            assertEquals(
                OnboardingConnectionStatus.LISTENING,
                vm.state.value.verification.interfaces
                    .single { it.type == OnboardingInterfaceType.AUTO }
                    .status,
            )
            vm.presentation.setResumed(this, false)
            advanceUntilIdle()
        }

    @Test
    fun `terminal relay states are unavailable`() =
        runTest {
            val vm = createViewModel()
            propagationFlow.value =
                PropagationState(
                    state = PropagationState.STATE_IDLE,
                    stateName = "no_path",
                    progress = 0f,
                    messagesReceived = 0,
                )
            advanceUntilIdle()
            assertEquals(OnboardingRetrievalStatus.UNAVAILABLE, vm.state.value.verification.retrieval)

            propagationFlow.value =
                PropagationState(
                    state = PropagationState.STATE_IDLE,
                    stateName = "no_link",
                    progress = 0f,
                    messagesReceived = 0,
                )
            advanceUntilIdle()
            assertEquals(OnboardingRetrievalStatus.UNAVAILABLE, vm.state.value.verification.retrieval)
        }

    @Test
    fun `finishOnboarding enters chats once after verification`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            vm.completeOnboarding { }
            advanceUntilIdle()
            assertTrue(vm.state.value.verificationPending)

            var completions = 0
            vm.finishOnboarding { completions++ }
            vm.finishOnboarding { completions++ }
            advanceUntilIdle()

            assertEquals(1, completions)
            assertFalse(vm.state.value.verificationPending)
        }

    @Test
    fun `internet only offline exit disables every enabled local interface`() =
        runTest {
            val rows =
                listOf(
                    createInterfaceEntity(1, "AutoInterface", "Local"),
                    createInterfaceEntity(2, "AndroidBLE", "Bluetooth"),
                    createInterfaceEntity(3, "AutoInterface", "Other"),
                    createInterfaceEntity(4, "TCPClient", "Home"),
                )
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(rows)
            val vm = createViewModel()
            advanceUntilIdle()
            vm.toggleInterface(OnboardingInterfaceType.AUTO)
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            vm.finishOnboarding { }
            advanceUntilIdle()
            assertTrue(vm.state.value.hasCompletedOnboarding)
            assertEquals(setOf(OnboardingInterfaceType.TCP), vm.state.value.selectedInterfaces)
            for (id in 1L..3L) {
                coVerify(exactly = 1) { mockInterfaceRepository.toggleInterfaceEnabled(id, false) }
            }
            coVerify(exactly = 0) { mockInterfaceRepository.toggleInterfaceEnabled(4, any()) }
            coVerify(exactly = 1) { mockInterfaceConfigManager.applyForOnboarding() }
        }

    @Test
    fun `automatic retrieval waits for fresh evidence without blocking Chats`() =
        runTest {
            val attempt = SyncAttempt(1, "test_hash", "relay", manual = false)
            val previous = SyncAttemptUpdate(attempt, SyncProgress.Idle, SyncResult.Success(0))
            val updates = MutableStateFlow<SyncAttemptUpdate?>(previous)
            coEvery { mockSettingsRepository.getAutoRetrieveEnabled() } returns true
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns createTestIdentity()
            every { propagationNodes.syncAttemptUpdates } returns updates
            coEvery { propagationNodes.syncWithPropagationNode() } just Runs
            val vm = createViewModel()
            runCurrent()
            vm.completeOnboarding { }
            runCurrent()
            assertFalse(vm.state.value.isSaving)
            assertTrue(vm.state.value.verification.configured)
            coVerify(exactly = 1) { propagationNodes.syncWithPropagationNode() }
            updates.value = previous.copy(attempt = attempt.copy(id = 2), result = SyncResult.NoRelay)
            runCurrent()
            assertEquals(OnboardingRetrievalStatus.CHECKING, vm.state.value.verification.retrieval)
            updates.value = previous.copy(attempt = attempt.copy(id = 3, identity = "other"))
            runCurrent()
            assertEquals(OnboardingRetrievalStatus.CHECKING, vm.state.value.verification.retrieval)
            updates.value = previous.copy(attempt = attempt.copy(id = 4))
            runCurrent()
            assertEquals(OnboardingRetrievalStatus.VERIFIED, vm.state.value.verification.retrieval)
        }

    @Test
    fun `offline finish disables and applies unselected saved TCP`() =
        runTest {
            val saved = createInterfaceEntity(42, "TCPClient", "Home relay")
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(saved))
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)
            savedStateHandle =
                androidx.lifecycle.SavedStateHandle().apply {
                    set("onboarding_verification_pending", true)
                    set("onboarding_verification_configured", true)
                }
            val vm = createViewModel()
            advanceUntilIdle()
            vm.editConnections()
            vm.toggleInterface(OnboardingInterfaceType.TCP)

            vm.finishOnboarding { }
            advanceUntilIdle()

            coVerify { mockInterfaceRepository.toggleInterfaceEnabled(42, false) }
            coVerify(exactly = 1) { mockInterfaceConfigManager.applyForOnboarding() }
            assertTrue(vm.state.value.hasCompletedOnboarding)
        }

    @Test
    fun `recreation restores explicit privacy choice`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            vm.setNotificationPrivacyLevel(NotificationPrivacyLevel.NONE)

            coEvery { mockSettingsRepository.notificationPrivacyLevelFlow } returns MutableStateFlow(NotificationPrivacyLevel.FULL)
            val recreated = createViewModel()
            advanceUntilIdle()

            assertEquals(NotificationPrivacyLevel.NONE, recreated.state.value.notificationPrivacyLevel)
        }

    @Test
    fun `edited connections remain unconfigured after recreation`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            vm.completeOnboarding { }
            advanceUntilIdle()
            vm.editConnections()

            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)
            val recreated = createViewModel()
            advanceUntilIdle()

            assertFalse(recreated.state.value.verification.configured)
        }

    @Test
    fun `skip respects shared instance read only mode`() =
        runTest {
            coEvery { transportAdmin.isSharedInstanceAvailable() } returns true
            coEvery { transportAdmin.isHostingSharedInstance() } returns false
            every { mockInterfaceRepository.allInterfaces } returns MutableStateFlow(emptyList())
            val vm = createViewModel()
            advanceUntilIdle()
            assertTrue(vm.state.value.interfacesReadOnly)

            vm.skipOnboarding { }
            advanceUntilIdle()

            coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(any()) }
            coVerify(exactly = 0) { mockInterfaceConfigManager.applyForOnboarding() }
            assertTrue(vm.state.value.hasCompletedOnboarding)
        }

    @Test
    fun `early skip waits for ownership and leaves a shared client untouched`() =
        runTest {
            val ownership = CompletableDeferred<Boolean>()
            coEvery { transportAdmin.isSharedInstanceAvailable() } coAnswers { ownership.await() }
            val vm = createViewModel()
            runCurrent()
            var completed = false
            vm.skipOnboarding { completed = true }
            runCurrent()
            assertFalse(completed)
            assertTrue(vm.state.value.isSaving)
            ownership.complete(true)
            advanceUntilIdle()
            assertTrue(completed)
            assertTrue(vm.state.value.interfacesReadOnly)
            coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(any()) }
            coVerify(exactly = 0) { mockInterfaceRepository.toggleInterfaceEnabled(any(), any()) }
            coVerify(exactly = 0) { mockInterfaceConfigManager.applyForOnboarding() }
        }

    @Test
    fun `early skip enables only local discovery and waits for Reticulum before navigating`() =
        runTest {
            val ownership = CompletableDeferred<Boolean>()
            val ready = CompletableDeferred<Unit>()
            coEvery { transportAdmin.isSharedInstanceAvailable() } coAnswers { ownership.await() }
            coEvery { mockInterfaceConfigManager.applyForOnboarding() } coAnswers {
                ready.await()
                Result.success(Unit)
            }
            every { mockInterfaceRepository.allInterfaceEntities } returns
                MutableStateFlow(
                    listOf(
                        createInterfaceEntity(1, "AutoInterface", "Auto Discovery", enabled = false),
                        createInterfaceEntity(2, "AndroidBLE", "Bluetooth LE", enabled = false),
                    ),
                )
            val vm = createViewModel()
            runCurrent()
            var completions = 0
            vm.skipOnboarding { completions++ }
            runCurrent()
            assertTrue(vm.state.value.isSaving)
            coVerify(exactly = 0) { mockInterfaceRepository.toggleInterfaceEnabled(any(), any()) }

            ownership.complete(false)
            runCurrent()
            vm.skipOnboarding { completions++ }
            runCurrent()
            assertEquals(0, completions)
            assertFalse(vm.state.value.hasCompletedOnboarding)
            coVerify(exactly = 0) { mockSettingsRepository.markOnboardingCompleted() }
            coVerify(exactly = 1) { mockInterfaceRepository.toggleInterfaceEnabled(1, true) }
            coVerify(exactly = 0) { mockInterfaceRepository.toggleInterfaceEnabled(2, any()) }
            coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(any()) }
            coVerify(exactly = 1) { mockInterfaceConfigManager.applyForOnboarding() }

            ready.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, completions)
            assertTrue(vm.state.value.hasCompletedOnboarding)
            assertFalse(vm.state.value.isSaving)
        }

    @Test
    fun `skip retries failed initialization even with an enabled AutoInterface`() =
        runTest {
            every { mockInterfaceRepository.allInterfaceEntities } returns
                MutableStateFlow(listOf(createInterfaceEntity(1, "AutoInterface", "Auto Discovery")))
            coEvery { mockInterfaceConfigManager.applyForOnboarding() } returns
                Result.failure<Unit>(IllegalStateException("restart failed")) andThen Result.success(Unit)
            val vm = createViewModel()
            advanceUntilIdle()
            var completions = 0
            vm.skipOnboarding { completions++ }
            advanceUntilIdle()
            assertEquals(0, completions)
            assertFalse(vm.state.value.isSaving)
            assertTrue(vm.state.value.error != null)
            coVerify(exactly = 0) { mockSettingsRepository.markOnboardingCompleted() }
            vm.skipOnboarding { completions++ }
            advanceUntilIdle()
            assertEquals(1, completions)
            assertNull(vm.state.value.error)
            coVerify(exactly = 2) { mockInterfaceConfigManager.applyForOnboarding() }
        }

    @Test
    fun `ownership timeout leaves skip retryable without changing interfaces`() =
        runTest {
            val ownership = CompletableDeferred<Boolean>()
            coEvery { transportAdmin.isSharedInstanceAvailable() } coAnswers { ownership.await() }
            val vm = createViewModel()
            runCurrent()
            vm.skipOnboarding { }
            advanceUntilIdle()
            assertFalse(vm.state.value.isSaving)
            assertFalse(vm.state.value.hasCompletedOnboarding)
            assertTrue(vm.state.value.error != null)
            coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(any()) }
            coVerify(exactly = 0) { mockInterfaceConfigManager.applyForOnboarding() }
            ownership.complete(false)
            vm.skipOnboarding { }
            advanceUntilIdle()
            assertTrue(vm.state.value.hasCompletedOnboarding)
        }

    @Test
    fun `complete onboarding while ownership is unresolved leaves a retry`() =
        runTest {
            val ownershipRelease = CompletableDeferred<Unit>()
            coEvery { transportAdmin.isSharedInstanceAvailable() } coAnswers {
                ownershipRelease.await()
                true
            }
            val vm = createViewModel()
            runCurrent()
            var completions = 0

            try {
                vm.completeOnboarding { completions++ }
                runCurrent()

                assertFalse(vm.state.value.isSaving)
                assertFalse(vm.state.value.hasCompletedOnboarding)
                assertFalse(vm.state.value.verification.configured)
                assertEquals(0, completions)
                coVerify(exactly = 0) { mockInterfaceConfigManager.applyForOnboarding() }
                coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(any()) }
            } finally {
                ownershipRelease.complete(Unit)
                runCurrent()
            }
        }

    @Test
    fun `ownership resolving midway through setup leaves a retry`() =
        runTest {
            val ownershipRelease = CompletableDeferred<Unit>()
            val privacyStarted = CompletableDeferred<Unit>()
            val privacyRelease = CompletableDeferred<Unit>()
            coEvery { transportAdmin.isSharedInstanceAvailable() } coAnswers {
                ownershipRelease.await()
                false
            }
            coEvery { mockNotificationHelper.setMessagePrivacyLevel(any()) } coAnswers {
                privacyStarted.complete(Unit)
                privacyRelease.await()
            }
            val vm = createViewModel()
            runCurrent()
            var completions = 0

            try {
                vm.setNotificationPrivacyLevel(NotificationPrivacyLevel.NONE)
                vm.completeOnboarding { completions++ }
                runCurrent()

                assertTrue(privacyStarted.isCompleted)
                coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(any()) }

                ownershipRelease.complete(Unit)
                runCurrent()
                privacyRelease.complete(Unit)
                advanceUntilIdle()

                assertFalse(vm.state.value.isSaving)
                assertFalse(vm.state.value.hasCompletedOnboarding)
                assertFalse(vm.state.value.verification.configured)
                assertEquals(0, completions)
                coVerify(exactly = 0) { mockInterfaceRepository.insertInterface(any()) }
                coVerify(exactly = 0) { mockInterfaceConfigManager.applyForOnboarding() }
            } finally {
                ownershipRelease.complete(Unit)
                privacyRelease.complete(Unit)
                runCurrent()
            }
        }

    @Test
    fun `offline finish leaves read only interfaces untouched`() =
        runTest {
            coEvery { transportAdmin.isSharedInstanceAvailable() } returns true
            coEvery { transportAdmin.isHostingSharedInstance() } returns false
            val saved = createInterfaceEntity(42, "TCPClient", "Home relay")
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(saved))
            val vm = createViewModel()
            advanceUntilIdle()
            assertTrue(vm.state.value.interfacesReadOnly)
            var completions = 0

            vm.finishOnboarding { completions++ }
            advanceUntilIdle()

            assertEquals(1, completions)
            assertTrue(vm.state.value.hasCompletedOnboarding)
            coVerify(exactly = 0) { mockInterfaceRepository.toggleInterfaceEnabled(any(), any()) }
            coVerify(exactly = 0) { mockInterfaceConfigManager.applyForOnboarding() }
        }

    @Test
    fun `offline finish retries a failed live apply`() =
        runTest {
            val saved = createInterfaceEntity(42, "TCPClient", "Home relay")
            val entities = MutableStateFlow(listOf(saved))
            every { mockInterfaceRepository.allInterfaceEntities } returns entities
            coEvery { mockInterfaceRepository.toggleInterfaceEnabled(42, false) } answers {
                entities.value =
                    entities.value.map { entity ->
                        if (entity.id == 42L) entity.copy(enabled = false) else entity
                    }
            }
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)
            savedStateHandle =
                androidx.lifecycle.SavedStateHandle().apply {
                    set("onboarding_verification_pending", true)
                    set("onboarding_verification_configured", true)
                }
            var applyCalls = 0
            coEvery { mockInterfaceConfigManager.applyForOnboarding() } answers {
                applyCalls++
                if (applyCalls == 1) {
                    Result.failure(IllegalStateException("apply failed"))
                } else {
                    Result.success(Unit)
                }
            }
            val vm = createViewModel()
            advanceUntilIdle()
            vm.editConnections()
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            var completions = 0

            vm.finishOnboarding { completions++ }
            advanceUntilIdle()

            assertEquals(1, applyCalls)
            assertEquals(0, completions)
            assertFalse(vm.state.value.isSaving)

            vm.finishOnboarding { completions++ }
            advanceUntilIdle()

            assertEquals(2, applyCalls)
            assertEquals(1, completions)
            coVerify(exactly = 1) { mockInterfaceRepository.toggleInterfaceEnabled(42, false) }
        }

    @Test
    fun `failed verification still applies TCP disablement when continuing offline`() =
        runTest {
            val saved = createInterfaceEntity(42, "TCPClient", "Home relay")
            val entities = MutableStateFlow(listOf(saved))
            every { mockInterfaceRepository.allInterfaceEntities } returns entities
            coEvery { mockInterfaceRepository.toggleInterfaceEnabled(42, false) } answers {
                entities.value =
                    entities.value.map { entity ->
                        if (entity.id == 42L) entity.copy(enabled = false) else entity
                    }
            }
            var applyCalls = 0
            coEvery { mockInterfaceConfigManager.applyForOnboarding() } answers {
                applyCalls++
                if (applyCalls == 1) {
                    Result.failure(IllegalStateException("apply failed before shutdown"))
                } else {
                    Result.success(Unit)
                }
            }
            val vm = createViewModel()
            advanceUntilIdle()
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            var completions = 0

            vm.completeOnboarding { }
            advanceUntilIdle()

            assertEquals(1, applyCalls)
            vm.answerConnectionPrompt(false)
            advanceUntilIdle()
            assertFalse(vm.state.value.isSaving)

            vm.finishOnboarding { completions++ }
            advanceUntilIdle()

            assertEquals(2, applyCalls)
            assertEquals(1, completions)
            coVerify(exactly = 1) { mockInterfaceRepository.toggleInterfaceEnabled(42, false) }
        }

    @Test
    fun `rnode hardware availability is observed`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            vm.toggleInterface(OnboardingInterfaceType.RNODE)
            vm.completeOnboarding { }
            advanceUntilIdle()

            rnodeAvailableFlow.value = true
            advanceUntilIdle()

            assertEquals(
                true,
                vm.state.value.verification.interfaces
                    .single { it.type == OnboardingInterfaceType.RNODE }
                    .hardwareAttached,
            )
        }

    @Test
    fun `offline finish works before the first verification attempt`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            var completions = 0

            vm.finishOnboarding { completions++ }
            vm.finishOnboarding { completions++ }
            advanceUntilIdle()

            assertEquals(1, completions)
            assertTrue(vm.state.value.hasCompletedOnboarding)
            assertFalse(vm.state.value.verificationPending)
        }

    @Test
    fun `pending verification resumes without applying twice`() =
        runTest {
            savedStateHandle =
                androidx.lifecycle.SavedStateHandle().apply {
                    set("onboarding_verification_pending", true)
                }
            coEvery { mockSettingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)

            val vm = createViewModel()
            advanceUntilIdle()

            assertTrue(vm.state.value.verificationPending)
            assertTrue(vm.state.value.verification.configured)
            assertFalse(vm.state.value.isSaving)
            coVerify(exactly = 0) { mockInterfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `results keep interface peer and retrieval evidence independent`() =
        runTest {
            propagationFlow.value =
                PropagationState(
                    state = PropagationState.STATE_COMPLETE,
                    stateName = "complete",
                    progress = 1f,
                    messagesReceived = 0,
                )
            every { transportAdmin.getBleConnectionDetails() } returns "[{\"identityHash\":\"peer\"}]"
            coEvery { transportAdmin.getInterfaceStats("Local WiFi") } returns mapOf("online" to true)
            val auto = createInterfaceEntity(1, "AutoInterface", "Local WiFi")
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(auto))
            every { mockInterfaceRepository.entityToConfig(auto) } returns
                InterfaceConfig.AutoInterface(name = "Local WiFi", enabled = true)

            val vm = createViewModel()
            advanceUntilIdle()
            vm.completeOnboarding { }
            advanceUntilIdle()

            val verification = vm.state.value.verification
            assertEquals(
                OnboardingConnectionStatus.LISTENING,
                verification.interfaces.single { it.type == OnboardingInterfaceType.AUTO }.status,
            )
            assertTrue(verification.peerObserved)
            assertFalse(
                verification.interfaces.single { it.type == OnboardingInterfaceType.AUTO }.peerObserved,
            )
            assertEquals(OnboardingRetrievalStatus.VERIFIED, verification.retrieval)
        }

    @Test
    fun `failed interface stats are shown as an error`() =
        runTest {
            val auto = createInterfaceEntity(1, "AutoInterface", "Local WiFi")
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(auto))
            every { mockInterfaceRepository.entityToConfig(auto) } returns
                InterfaceConfig.AutoInterface(name = "Local WiFi", enabled = true)
            coEvery { transportAdmin.getInterfaceStats("Local WiFi") } throws IllegalStateException("stats")

            val vm = createViewModel()
            advanceUntilIdle()
            vm.completeOnboarding { }
            advanceUntilIdle()

            assertEquals(
                OnboardingConnectionStatus.ERROR,
                vm.state.value.verification.interfaces
                    .single { it.type == OnboardingInterfaceType.AUTO }
                    .status,
            )
        }

    @Test
    fun `statistics timeout finishes with unknown connectivity`() =
        runTest {
            val auto = createInterfaceEntity(1, "AutoInterface", "Local WiFi")
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(auto))
            every { mockInterfaceRepository.entityToConfig(auto) } returns
                InterfaceConfig.AutoInterface(name = "Local WiFi", enabled = true)
            val statsRelease = CompletableDeferred<Unit>()
            coEvery { transportAdmin.getInterfaceStats(any()) } coAnswers {
                statsRelease.await()
                mapOf("online" to true)
            }
            val vm = createViewModel()
            advanceUntilIdle()
            var completions = 0

            try {
                vm.completeOnboarding { completions++ }
                advanceTimeBy(5_000)
                runCurrent()

                assertFalse(vm.state.value.isSaving)
                assertTrue(vm.state.value.hasCompletedOnboarding)
                assertEquals(1, completions)
                assertEquals(
                    OnboardingConnectionStatus.UNKNOWN,
                    vm.state.value.verification.interfaces
                        .single { it.type == OnboardingInterfaceType.AUTO }
                        .status,
                )
            } finally {
                statsRelease.complete(Unit)
                runCurrent()
            }
        }

    @Test
    fun `unchecked saved TCP is disabled without replacing its endpoint`() =
        runTest {
            val saved = createInterfaceEntity(42, "TCPClient", "Home relay", enabled = true)
            every { mockInterfaceRepository.allInterfaceEntities } returns MutableStateFlow(listOf(saved))
            every { mockInterfaceRepository.entityToConfig(saved) } returns
                InterfaceConfig.TCPClient(name = "Home relay", targetHost = "rns.kin.earth", targetPort = 12345)

            val vm = createViewModel()
            advanceUntilIdle()
            // Select once to restore the saved TCP choice, then explicitly opt out.
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            vm.toggleInterface(OnboardingInterfaceType.TCP)
            vm.completeOnboarding { }
            advanceUntilIdle()

            coVerify { mockInterfaceRepository.toggleInterfaceEnabled(42, false) }
            coVerify(exactly = 0) {
                mockInterfaceRepository.insertInterface(match { it is InterfaceConfig.TCPClient })
            }
            assertEquals("rns.kin.earth:12345", vm.state.value.tcpEndpoint)
            assertEquals(42L, vm.state.value.tcpInterfaceId)
        }
}
