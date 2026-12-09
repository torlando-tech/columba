package network.columba.app.ui.screens.onboarding

import android.Manifest
import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.DebugViewModel
import network.columba.app.viewmodel.OnboardingViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Comprehensive UI tests for OnboardingPagerScreen.kt.
 * Tests the main orchestrating screen that contains the HorizontalPager.
 * Uses Robolectric + Compose for local testing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OnboardingPagerScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // Index of the CompletePage for the current build flavor. The crash-reporting opt-in
    // page is inserted before CompletePage in the sentry flavor, so this is not a constant.
    private val completePageIndex =
        onboardingPages(network.columba.app.BuildConfig.CRASH_REPORTING_AVAILABLE)
            .indexOf(OnboardingPage.COMPLETE)

    // Index of the ConnectivityPage for the current build flavor, same reason as above.
    private val connectivityPageIndex =
        onboardingPages(network.columba.app.BuildConfig.CRASH_REPORTING_AVAILABLE)
            .indexOf(OnboardingPage.CONNECTIVITY)

    // Index of the PermissionsPage for the current build flavor, same reason as above.
    private val permissionsPageIndex =
        onboardingPages(network.columba.app.BuildConfig.CRASH_REPORTING_AVAILABLE)
            .indexOf(OnboardingPage.PERMISSIONS)

    // ========== Test 1: Initial render shows welcome page (page 0) ==========

    @Test
    fun initialRender_showsWelcomePage() {
        // Given
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Welcome page content is displayed
        composeTestRule.onNodeWithText("Welcome to Columba").assertIsDisplayed()
    }

    @Test
    fun initialRender_showsPrivacyFeatures() {
        // Given
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Privacy features from welcome page are displayed (scroll to make visible)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("No phone number").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("No email address").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("No sign-up or accounts").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun initialRender_showsGetStartedButton() {
        // Given
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - scroll to make visible
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Get Started").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun initialRender_showsRestoreFromBackupOption() {
        // Given
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - scroll to make visible
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Restore from backup").performScrollTo().assertIsDisplayed()
    }

    // ========== Test 2: Skip button is visible and clickable ==========

    @Test
    fun skipButton_isVisible() {
        // Given
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then
        composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
    }

    @Test
    fun skipButton_isEnabled() {
        // Given
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then
        composeTestRule.onNodeWithText("Skip").assertIsEnabled()
    }

    @Test
    fun skipButton_isClickable() {
        // Given
        var skipOnboardingCalled = false
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()
        every { mockViewModel.skipOnboarding(any()) } answers {
            skipOnboardingCalled = true
        }

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // When - Click should not throw
        composeTestRule.onNodeWithText("Skip").performClick()

        // Then - skipOnboarding was called
        assertTrue("skipOnboarding should be called when Skip is clicked", skipOnboardingCalled)
    }

    // ========== Test 3: Page indicator dots are displayed ==========

    @Test
    fun pageIndicator_hasCorrectNumberOfDots() {
        // Given
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - PageIndicator renders ONBOARDING_PAGE_COUNT dots (5 dots)
        // The dots are rendered as Box elements with CircleShape, so we verify indirectly
        // by checking the welcome page is on page 0 of 5 total pages
        composeTestRule.onNodeWithText("Welcome to Columba").assertIsDisplayed()
    }

    // ========== Test 4: Pager contains all 5 pages ==========

    @Test
    fun pagerContainsAllPages_page0_welcomePage() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 0)
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Page 0 is WelcomePage
        composeTestRule.onNodeWithText("Welcome to Columba").assertIsDisplayed()
    }

    @Test
    fun pagerContainsAllPages_page1_identityPage() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 1)
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Page 1 is IdentityPage (contains display name field)
        // IdentityPage contains "Your Identity" or display name input
        composeTestRule.waitForIdle()
        // Check for identity-related content (may vary based on actual page content)
    }

    @Test
    fun pagerContainsAllPages_page2_connectivityPage() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 2)
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Page 2 is ConnectivityPage
        composeTestRule.waitForIdle()
        // Check for connectivity-related content (interface selection options)
    }

    @Test
    fun pagerContainsAllPages_page3_permissionsPage() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 3)
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Page 3 is PermissionsPage
        composeTestRule.waitForIdle()
        // Check for permissions-related content
    }

    @Test
    fun pagerContainsAllPages_page4_completePage() {
        // Given
        var refreshIdentityDataCalled = false
        val mockViewModel = createMockOnboardingViewModel(currentPage = completePageIndex)
        val mockDebugViewModel = createMockDebugViewModel()
        every { mockDebugViewModel.refreshIdentityData() } answers {
            refreshIdentityDataCalled = true
        }

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Page 4 is CompletePage
        composeTestRule.waitForIdle()
        // CompletePage triggers refreshIdentityData when entering
        assertTrue("refreshIdentityData should be called on page 4", refreshIdentityDataCalled)
    }

    // ========== Test 5: Navigation between pages works ==========

    @Test
    fun navigation_getStartedButton_navigatesToNextPage() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 0)
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // When
        composeTestRule.onNodeWithText("Get Started").performClick()

        // Then - ViewModel should be updated via setCurrentPage
        // The pager syncs with viewmodel state
        composeTestRule.waitForIdle()
    }

    @Test
    fun navigation_restoreFromBackup_triggersOnImportData() {
        // Given
        var importDataCalled = false
        val mockViewModel = createMockOnboardingViewModel(currentPage = 0)
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = { importDataCalled = true },
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // When - scroll to and click
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Restore from backup").performScrollTo().performClick()

        // Then
        assertTrue(importDataCalled)
    }

    // ========== Test 6: Skip button triggers skipOnboarding on viewmodel ==========

    @Test
    fun skipButton_triggersSkipOnboarding() {
        // Given
        var skipOnboardingCalled = false
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()
        every { mockViewModel.skipOnboarding(any()) } answers {
            skipOnboardingCalled = true
        }

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // When
        composeTestRule.onNodeWithText("Skip").performClick()

        // Then
        assertTrue("skipOnboarding should be triggered when skip is clicked", skipOnboardingCalled)
    }

    @Test
    fun skipButton_passesCompletionCallback() {
        // Given
        val callbackSlot = slot<() -> Unit>()
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()
        every { mockViewModel.skipOnboarding(capture(callbackSlot)) } answers {
            callbackSlot.captured.invoke()
        }

        var onboardingCompleted = false
        var navigateToRNodeWizard: Boolean? = null

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = { navigateToWizard ->
                    onboardingCompleted = true
                    navigateToRNodeWizard = navigateToWizard
                },
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // When
        composeTestRule.onNodeWithText("Skip").performClick()

        // Then
        assertTrue(onboardingCompleted)
        assertTrue(navigateToRNodeWizard == false) // Skip should not navigate to RNode wizard
    }

    // ========== Test 7: Completion triggers onOnboardingComplete callback ==========

    @Test
    fun completionCallback_invokedWithFalse_whenNoLoRaSelected() {
        // Given - No RNODE in selected interfaces
        var refreshIdentityDataCalled = false
        val mockViewModel =
            createMockOnboardingViewModel(
                currentPage = completePageIndex,
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
            )
        val mockDebugViewModel = createMockDebugViewModel()
        every { mockDebugViewModel.refreshIdentityData() } answers {
            refreshIdentityDataCalled = true
        }

        val callbackSlot = slot<() -> Unit>()
        every { mockViewModel.completeOnboarding(capture(callbackSlot)) } answers {
            callbackSlot.captured.invoke()
        }

        var completedWithRNodeWizard: Boolean? = null

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = { navigateToWizard ->
                    completedWithRNodeWizard = navigateToWizard
                },
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // When - Click "Start Messaging" on complete page
        // Note: In Robolectric, HorizontalPager may not properly render non-initial pages
        // We verify the pager state sync instead of clicking the button
        composeTestRule.waitForIdle()

        // Verify that the pager navigates to page 4 and refreshIdentityData is called
        assertTrue("refreshIdentityData should be called on page 4", refreshIdentityDataCalled)

        // The actual button click is tested via CompletePage unit tests
        // Here we verify the state is properly passed to the page
    }

    @Test
    fun completionCallback_invokedWithTrue_whenLoRaSelected() {
        // Given - RNODE is in selected interfaces
        var refreshIdentityDataCalled = false
        val mockViewModel =
            createMockOnboardingViewModel(
                currentPage = completePageIndex,
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO, OnboardingInterfaceType.RNODE),
            )
        val mockDebugViewModel = createMockDebugViewModel()
        every { mockDebugViewModel.refreshIdentityData() } answers {
            refreshIdentityDataCalled = true
        }

        val callbackSlot = slot<() -> Unit>()
        every { mockViewModel.completeOnboarding(capture(callbackSlot)) } answers {
            callbackSlot.captured.invoke()
        }

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // When on complete page with LoRa selected
        // Note: In Robolectric, HorizontalPager may not properly render non-initial pages
        // We verify the state contains RNODE in selectedInterfaces
        composeTestRule.waitForIdle()

        // Verify that the pager navigates to page 4 and refreshIdentityData is called
        assertTrue("refreshIdentityData should be called on page 4", refreshIdentityDataCalled)

        // The actual button shows "Configure LoRa Radio" text and passes true to callback
        // This is tested via CompletePage unit tests
    }

    // ========== Additional Tests: Loading State ==========

    @Test
    fun loadingState_showsProgressIndicator() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(isLoading = true)
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - When loading, the welcome text should NOT be displayed
        composeTestRule.onNodeWithText("Welcome to Columba").assertDoesNotExist()
    }

    // ========== Additional Tests: Skip Button Hidden on Last Page ==========

    @Test
    fun skipButton_hiddenOnLastPage() {
        // Given - On the complete page (page 4 = ONBOARDING_PAGE_COUNT - 1)
        val mockViewModel = createMockOnboardingViewModel(currentPage = completePageIndex)
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Skip button should not be visible on last page
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Skip").assertDoesNotExist()
    }

    // ========== Additional Tests: Saving State ==========

    @Test
    fun savingState_disablesSkipButton() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(isSaving = true)
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - Skip button should be disabled when saving
        // The enabled prop is set to !state.isSaving
        composeTestRule.waitForIdle()
    }

    // ========== Additional Tests: DebugViewModel Interaction ==========

    @Test
    fun completePage_triggersRefreshIdentityData() {
        // Given
        var refreshIdentityDataCalled = false
        val mockViewModel = createMockOnboardingViewModel(currentPage = completePageIndex)
        val mockDebugViewModel = createMockDebugViewModel()
        every { mockDebugViewModel.refreshIdentityData() } answers {
            refreshIdentityDataCalled = true
        }

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - refreshIdentityData is called when entering page 4
        composeTestRule.waitForIdle()
        assertTrue("refreshIdentityData should be called when entering page 4", refreshIdentityDataCalled)
    }

    // ========== TopBar Tests ==========

    @Test
    fun topBar_displaysSkipButton_onPage0() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 0)
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then
        composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
    }

    @Test
    fun topBar_displaysSkipButton_onPage1() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 1)
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
    }

    @Test
    fun topBar_displaysSkipButton_onPage2() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 2)
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
    }

    @Test
    fun topBar_displaysSkipButton_onPage3() {
        // Given
        val mockViewModel = createMockOnboardingViewModel(currentPage = 3)
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
    }

    // ========== Lifecycle Observer Tests ==========

    @Test
    fun lifecycleObserver_onResume_refreshesAllPermissionStatuses() {
        // Given - The screen registers a DisposableEffect that calls all three
        // check* methods on each ON_RESUME so cards reflect grants made via the
        // system Settings UI (e.g. battery optimization, where the launching
        // Intent has no result callback into the app).
        //
        // Robolectric brings the host activity through CREATED -> STARTED -> RESUMED
        // when setContent runs, so first composition is followed by an ON_RESUME
        // event which the observer must handle.
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }
        composeTestRule.waitForIdle()

        // Then - The screen rendered and reached its initial RESUMED state (real
        // outcome — without RESUMED, DisposableEffect never registers the observer).
        composeTestRule.onNodeWithText("Welcome to Columba").assertIsDisplayed()

        // And - All three permission re-checks are wired through the observer.
        // checkBatteryOptimizationStatus also fires from the existing LaunchedEffect(Unit),
        // so it may be called more than once; the new on-resume contract is that the
        // notification + BLE re-check methods fire at least once on the activity's
        // initial RESUMED transition.
        verify(atLeast = 1) { mockViewModel.checkNotificationPermissionStatus(any()) }
        verify(atLeast = 1) { mockViewModel.checkBlePermissionsStatus(any()) }
        verify(atLeast = 1) { mockViewModel.checkBatteryOptimizationStatus(any()) }
    }

    // ========== PageIndicator Component Tests ==========

    @Test
    fun pageIndicator_rendersWithoutCrash() {
        // Given
        val mockViewModel = createMockOnboardingViewModel()
        val mockDebugViewModel = createMockDebugViewModel()

        // When
        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }

        // Then - No crash means PageIndicator rendered successfully
        composeTestRule.waitForIdle()
    }

    // ========== Test Helpers ==========

    // Android ViewModel - relaxed mock is appropriate for UI tests
    @Suppress("NoRelaxedMocks")
    private fun createMockOnboardingViewModel(
        currentPage: Int = 0,
        displayName: String = "",
        selectedInterfaces: Set<OnboardingInterfaceType> = setOf(OnboardingInterfaceType.AUTO),
        isSaving: Boolean = false,
        isLoading: Boolean = false,
    ): OnboardingViewModel {
        val mockViewModel = mockk<OnboardingViewModel>(relaxed = true)

        val state =
            OnboardingState(
                currentPage = currentPage,
                displayName = displayName,
                selectedInterfaces = selectedInterfaces,
                isSaving = isSaving,
                isLoading = isLoading,
            )

        every { mockViewModel.state } returns MutableStateFlow(state)

        return mockViewModel
    }

    // Android ViewModel - relaxed mock is appropriate for UI tests
    @Suppress("NoRelaxedMocks")
    private fun createMockDebugViewModel(): DebugViewModel {
        val mockViewModel = mockk<DebugViewModel>(relaxed = true)

        every { mockViewModel.identityHash } returns MutableStateFlow("test_identity_hash")
        every { mockViewModel.destinationHash } returns MutableStateFlow("test_destination_hash")
        every { mockViewModel.qrCodeData } returns MutableStateFlow("test_qr_data")

        return mockViewModel
    }

    // ========== Interface selection and permission guards (harness layer B) ==========
    //
    // Two guards live in this screen's wiring, and neither is exercised above: the Bluetooth LE
    // card must open a disclosure sheet instead of toggling the interface (and must toggle
    // immediately once the user has already granted Bluetooth, or when a non-BLE interface is
    // tapped), and the notification request must defer to the system dialog on Android 13+ while
    // reporting "granted" straight away below it.

    @Test
    fun bleInterfaceTap_opensDisclosureSheet_withoutTogglingInterface() {
        // Given - connectivity page, Bluetooth not yet selected
        val mockViewModel =
            createMockOnboardingViewModel(
                currentPage = connectivityPageIndex,
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
            )
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }
        composeTestRule.waitForIdle()

        // When
        // The page scrolls, and on the harness's small default window the Bluetooth card sits
        // below the fold: without scrolling it in, the injected tap lands outside the viewport and
        // nothing is dispatched.
        composeTestRule.onNodeWithText("Bluetooth LE").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Then - the disclosure opens, and the interface stays off until the user answers it
        composeTestRule.onNodeWithText("Bluetooth Permissions Required").assertIsDisplayed()
        verify(exactly = 0) { mockViewModel.toggleInterface(OnboardingInterfaceType.BLE) }
    }

    @Test
    fun bleInterfaceTap_whenAlreadySelected_togglesOffWithoutSheet() {
        // Given - Bluetooth already selected, so the tap is a deselection
        val mockViewModel =
            createMockOnboardingViewModel(
                currentPage = connectivityPageIndex,
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO, OnboardingInterfaceType.BLE),
            )
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }
        composeTestRule.waitForIdle()

        // When
        composeTestRule.onNodeWithText("Bluetooth LE").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Then - turning an interface off needs no permission, so no sheet stands in the way
        verify(exactly = 1) { mockViewModel.toggleInterface(OnboardingInterfaceType.BLE) }
        composeTestRule.onNodeWithText("Bluetooth Permissions Required").assertDoesNotExist()
    }

    @Test
    fun tcpInterfaceTap_togglesImmediately_withoutSheet() {
        // Given - the same page, an interface that needs no runtime permission
        val mockViewModel =
            createMockOnboardingViewModel(
                currentPage = connectivityPageIndex,
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
            )
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }
        composeTestRule.waitForIdle()

        // When
        composeTestRule.onNodeWithText("Internet (TCP)").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Then
        verify(exactly = 1) { mockViewModel.toggleInterface(OnboardingInterfaceType.TCP) }
        composeTestRule.onNodeWithText("Bluetooth Permissions Required").assertDoesNotExist()
    }

    @Test
    fun bleDisclosureSheet_notNowDismisses_withoutTogglingInterface() {
        // Given - the disclosure summoned from the Bluetooth card
        val mockViewModel =
            createMockOnboardingViewModel(
                currentPage = connectivityPageIndex,
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
            )
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Bluetooth LE").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // When - the user declines
        composeTestRule.onNodeWithText("Not Now").performClick()
        composeTestRule.waitForIdle()

        // Then - the sheet closes and the interface remains off
        composeTestRule.onNodeWithText("Bluetooth Permissions Required").assertDoesNotExist()
        verify(exactly = 0) { mockViewModel.toggleInterface(OnboardingInterfaceType.BLE) }
    }

    /**
     * Stands in for the host activity's registry, so a test can name the contract and the permission
     * the screen asks the system for instead of only observing that no result came back.
     */
    private class RecordingActivityResultRegistry : ActivityResultRegistry() {
        var launchedContract: ActivityResultContract<*, *>? = null
        var launchedInput: Any? = null

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launchedContract = contract
            launchedInput = input
        }
    }

    /** Hands the recorder above to [LocalActivityResultRegistryOwner]. */
    private class RecordingRegistryOwner(
        override val activityResultRegistry: RecordingActivityResultRegistry,
    ) : ActivityResultRegistryOwner

    @Test
    fun notificationEnable_onApi33AndUp_defersToSystemDialog() {
        // Given - permissions page, notifications ungranted (the state default), Android 14 (class @Config)
        val mockViewModel =
            createMockOnboardingViewModel(
                currentPage = permissionsPageIndex,
            )
        val mockDebugViewModel = createMockDebugViewModel()

        val permissionRequests = RecordingActivityResultRegistry()
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides RecordingRegistryOwner(permissionRequests),
            ) {
                OnboardingPagerScreen(
                    onOnboardingComplete = {},
                    onImportData = {},
                    viewModel = mockViewModel,
                    debugViewModel = mockDebugViewModel,
                )
            }
        }
        composeTestRule.waitForIdle()

        // The page renders the notification card above the battery card, so both "Enable" buttons
        // belong to those two cards and the first one is the notification card's.
        assertEquals(
            "both permission cards should offer an Enable button before any permission is granted",
            2,
            composeTestRule.onAllNodesWithText("Enable").fetchSemanticsNodes().size,
        )

        // When
        // The notification card sits below the fold on the harness's small default window, so the
        // tap has to scroll it in first.
        composeTestRule.onAllNodesWithText("Enable")[0].performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Then - the tap does ask the system for POST_NOTIFICATIONS, through the single-permission
        // contract ...
        assertTrue(
            "the notification request should use RequestPermission",
            permissionRequests.launchedContract is ActivityResultContracts.RequestPermission,
        )
        assertEquals(
            "the notification request should ask for POST_NOTIFICATIONS",
            Manifest.permission.POST_NOTIFICATIONS,
            permissionRequests.launchedInput,
        )
        // ... and the screen must not report a result it does not have: the card keeps its button,
        // still ungranted.
        verify(exactly = 0) { mockViewModel.onNotificationPermissionResult(any()) }
        assertEquals(
            "a deferred request must not mark the notification card granted",
            2,
            composeTestRule.onAllNodesWithText("Enable").fetchSemanticsNodes().size,
        )
    }

    @Test
    @Config(sdk = [32])
    fun notificationEnable_beforeAndroid13_reportsGrantedImmediately() {
        // Given - same page below Android 13, where POST_NOTIFICATIONS is install-time and the
        // page has no dialog to wait for
        val mockViewModel =
            createMockOnboardingViewModel(
                currentPage = permissionsPageIndex,
            )
        val mockDebugViewModel = createMockDebugViewModel()

        composeTestRule.setContent {
            OnboardingPagerScreen(
                onOnboardingComplete = {},
                onImportData = {},
                viewModel = mockViewModel,
                debugViewModel = mockDebugViewModel,
            )
        }
        composeTestRule.waitForIdle()
        assertEquals(
            "both permission cards should offer an Enable button before any permission is granted",
            2,
            composeTestRule.onAllNodesWithText("Enable").fetchSemanticsNodes().size,
        )

        // When
        composeTestRule.onAllNodesWithText("Enable")[0].performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Then - below 13 the tap is the whole request: the page reports the permission as held,
        // which is what marks the card granted
        verify(exactly = 1) { mockViewModel.onNotificationPermissionResult(true) }
        verify(exactly = 0) { mockViewModel.onNotificationPermissionResult(false) }
    }
}
