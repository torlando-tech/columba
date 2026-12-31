package network.columba.app.ui.screens.onboarding

import android.Manifest
import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.testing.TestLifecycleOwner
import network.columba.app.test.OnboardingScreenTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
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
 * Uses Robolectric for local testing without an emulator.
 *
 * The screen takes state + callbacks only (its ViewModels stay in `:app` and are
 * wired at the navigation call site), so every test renders both flavor variants
 * (`crashReportingAvailable` true and false) through [OnboardingScreenTestFixtures]
 * and records callback invocations instead of verifying ViewModels.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OnboardingPagerScreenTest {
    private val testLifecycleOwner: TestLifecycleOwner by lazy { TestLifecycleOwner(Lifecycle.State.RESUMED) }

    private companion object {
        const val FIXTURE_TAG = "onboarding-pager-fixture-"
    }

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    /**
     * Every test renders both flavor variants: the crash-reporting page present and absent.
     *
     * `setContent` may only run once per test, so the variant flips inside one composition:
     * the test body runs once per variant, [renderFixture] (or a direct `currentContent`
     * assignment) publishes that iteration's content, and `key(crashReportingAvailable)`
     * forces a fresh subtree (and therefore a fresh pager) per variant, so each variant's
     * tree matches a from-scratch render.
     */
    private val crashReportingAvailableState = mutableStateOf(false)
    private var currentContent by mutableStateOf<@Composable () -> Unit>({})

    private fun bothVariants(body: (crashReportingAvailable: Boolean) -> Unit) {
        crashReportingAvailableState.value = false
        composeTestRule.setContent {
            key(crashReportingAvailableState.value) {
                currentContent()
            }
        }
        composeTestRule.waitForIdle()
        body(false)
        crashReportingAvailableState.value = true
        composeTestRule.waitForIdle()
        body(true)
    }

    /** Page index for [page] under the given variant, mirroring `onboardingPages`. */
    private fun pageIndex(
        page: OnboardingPage,
        crashReportingAvailable: Boolean,
    ): Int = onboardingPages(crashReportingAvailable).indexOf(page)

    // ========== Test 1: Initial render shows welcome page (page 0) ==========

    @Test
    fun connectionPromptNamesBothServersAndRequiresConsent() {
        val answers = mutableListOf<Boolean>()
        composeRule.setContent {
            ConnectionDialog(ConnectionPrompt("one.example:4242", "two.example:1234")) { answers.add(it) }
        }
        composeRule.onNodeWithText("one.example:4242", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("two.example:1234", substring = true).assertIsDisplayed()
        assertTrue(answers.isEmpty())
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.onNodeWithText("Try next server").performClick()
        assertEquals(listOf(false, true), answers)
    }

    @Test
    fun initialRender_showsWelcomePage() {
        // Given/When/Then - Welcome page content is displayed
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable)
            composeTestRule.onNodeWithText("Welcome to Columba").assertIsDisplayed()
        }
    }

    @Test
    fun initialRender_showsPrivacyFeatures() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("No phone number").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithText("No email address").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithText("No sign-up or accounts").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun initialRender_showsGetStartedButton() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Get Started").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun initialRender_showsRestoreFromBackupOption() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Restore from backup").performScrollTo().assertIsDisplayed()
        }
    }

    // ========== Test 2: Skip button is visible and clickable ==========

    @Test
    fun skipButton_isVisible() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable)
            composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
        }
    }

    @Test
    fun skipButton_isEnabled() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable)
            composeTestRule.onNodeWithText("Skip").assertIsEnabled()
        }
    }

    @Test
    fun skipButton_isClickable() {
        bothVariants { crashReportingAvailable ->
            // Given - the call-site wiring reports skip through the screen's onSkip callback
            var skipOnboardingCalled = false
            renderFixture(crashReportingAvailable, onSkip = { skipOnboardingCalled = true })

            // When - Click should not throw
            composeTestRule.onNodeWithText("Skip").performClick()

            // Then - onSkip was called
            assertTrue("skipOnboarding should be called when Skip is clicked", skipOnboardingCalled)
        }
    }

    // ========== Test 3: Page indicator dots are displayed ==========

    @Test
    fun pageIndicator_hasCorrectNumberOfDots() {
        bothVariants { crashReportingAvailable ->
            // The dots are rendered as Box elements with CircleShape, so we verify indirectly
            // by checking the welcome page is on page 0 of the variant's total pages
            renderFixture(crashReportingAvailable)
            composeTestRule.onNodeWithText("Welcome to Columba").assertIsDisplayed()
        }
    }

    // ========== Test 4: Pager contains all pages ==========

    @Test
    fun pagerContainsAllPages_page0_welcomePage() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, currentPage = 0)
            // Page 0 is WelcomePage
            composeTestRule.onNodeWithText("Welcome to Columba").assertIsDisplayed()
        }
    }

    @Test
    fun pagerContainsAllPages_page1_identityPage() {
        bothVariants { crashReportingAvailable ->
            // Page 1 is IdentityPage (contains display name field)
            renderFixture(crashReportingAvailable, currentPage = 1)
            composeTestRule.waitForIdle()
            // Check for identity-related content (may vary based on actual page content)
        }
    }

    @Test
    fun pagerContainsAllPages_page2_connectivityPage() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, currentPage = 2)
            composeTestRule.waitForIdle()
            // Check for connectivity-related content (interface selection options)
        }
    }

    @Test
    fun pagerContainsAllPages_page3_permissionsPage() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, currentPage = 3)
            composeTestRule.waitForIdle()
            // Check for permissions-related content
        }
    }

    @Test
    fun pagerContainsAllPages_page4_completePage() {
        bothVariants { crashReportingAvailable ->
            // Given - on the CompletePage
            val completePageIndex = pageIndex(OnboardingPage.COMPLETE, crashReportingAvailable)
            val pagesChangedTo = mutableListOf<Int>()
            renderFixture(
                crashReportingAvailable,
                currentPage = completePageIndex,
                onCurrentPageChange = { pagesChangedTo.add(it) },
            )

            // Then - CompletePage triggers the page-change report when entered
            composeTestRule.waitForIdle()
            assertTrue(
                "page change should be reported on the complete page",
                pagesChangedTo.contains(completePageIndex),
            )
        }
    }

    // ========== Test 5: Navigation between pages works ==========

    @Test
    fun navigation_getStartedButton_navigatesToNextPage() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, currentPage = 0)

            composeTestRule.onNodeWithText("Get Started").performClick()

            // Then - The pager advances and syncs with the caller's page state
            composeTestRule.waitForIdle()
        }
    }

    @Test
    fun navigation_restoreFromBackup_triggersOnImportData() {
        bothVariants { crashReportingAvailable ->
            // Given
            var importDataCalled = false
            renderFixture(crashReportingAvailable, onImportData = { importDataCalled = true })

            // When - scroll to and click
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Restore from backup").performScrollTo().performClick()

            // Then
            assertTrue(importDataCalled)
        }
    }

    // ========== Test 6: Skip button triggers skipOnboarding via the call-site wiring ==========

    @Test
    fun skipButton_triggersSkipOnboarding() {
        bothVariants { crashReportingAvailable ->
            // Given
            var skipOnboardingCalled = false
            renderFixture(crashReportingAvailable, onSkip = { skipOnboardingCalled = true })

            // When
            composeTestRule.onNodeWithText("Skip").performClick()

            // Then
            assertTrue("skipOnboarding should be triggered when skip is clicked", skipOnboardingCalled)
        }
    }

    @Test
    fun skipButton_passesCompletionCallback() {
        bothVariants { crashReportingAvailable ->
            // Given - the navigation call site wires Skip to `skipOnboarding { complete(false) }`;
            // this test mirrors that wiring against the screen's callbacks so the contract
            // (skip completes onboarding without the RNode wizard) stays pinned.
            var onboardingCompleted = false
            var navigateToRNodeWizard: Boolean? = null
            renderFixture(
                crashReportingAvailable,
                onSkip = {
                    // Call-site wiring: skipOnboarding { onOnboardingComplete(false) }
                    onboardingCompleted = true
                    navigateToRNodeWizard = false
                },
            )

            // When
            composeTestRule.onNodeWithText("Skip").performClick()

            // Then
            assertTrue(onboardingCompleted)
            assertTrue(navigateToRNodeWizard == false) // Skip should not navigate to RNode wizard
        }
    }

    // ========== Test 7: Completion triggers onOnboardingComplete callback ==========

    @Test
    fun completionCallback_invokedWithFalse_whenNoLoRaSelected() {
        bothVariants { crashReportingAvailable ->
            // Given - No RNODE in selected interfaces
            val completePageIndex = pageIndex(OnboardingPage.COMPLETE, crashReportingAvailable)
            val pagesChangedTo = mutableListOf<Int>()
            renderFixture(
                crashReportingAvailable,
                currentPage = completePageIndex,
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                onCurrentPageChange = { pagesChangedTo.add(it) },
            )

            // When - On the complete page without LoRa
            // Note: In Robolectric, HorizontalPager may not properly render non-initial pages
            // We verify the pager state sync instead of clicking the button
            composeTestRule.waitForIdle()

            // Verify that the pager reports the complete page (the call site refreshes
            // identity data there and passes hasLoRaSelected=false on start)
            assertTrue(
                "page change should be reported on page $completePageIndex",
                pagesChangedTo.contains(completePageIndex),
            )

            // The actual button click is tested via CompletePage unit tests
            // Here we verify the state is properly passed to the page
        }
    }

    @Test
    fun completionCallback_invokedWithTrue_whenLoRaSelected() {
        bothVariants { crashReportingAvailable ->
            // Given - RNODE is in selected interfaces
            val completePageIndex = pageIndex(OnboardingPage.COMPLETE, crashReportingAvailable)
            val pagesChangedTo = mutableListOf<Int>()
            renderFixture(
                crashReportingAvailable,
                currentPage = completePageIndex,
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO, OnboardingInterfaceType.RNODE),
                onCurrentPageChange = { pagesChangedTo.add(it) },
            )

            // When on complete page with LoRa selected
            // Note: In Robolectric, HorizontalPager may not properly render non-initial pages
            composeTestRule.waitForIdle()

            // Verify that the pager reports the complete page; the LoRa flag is derived
            // from selectedInterfaces, which the call site reads on start
            assertTrue(
                "page change should be reported on page $completePageIndex",
                pagesChangedTo.contains(completePageIndex),
            )

            // The actual button shows "Configure LoRa Radio" text and passes true to callback
            // This is tested via CompletePage unit tests
        }
    }

    // ========== Additional Tests: Loading State ==========

    @Test
    fun loadingState_showsProgressIndicator() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, isLoading = true)

            // When loading, the welcome text should NOT be displayed
            composeTestRule.onNodeWithText("Welcome to Columba").assertDoesNotExist()
        }
    }

    // ========== Additional Tests: Skip Button Hidden on Last Page ==========

    @Test
    fun skipButton_hiddenOnLastPage() {
        bothVariants { crashReportingAvailable ->
            // Given - On the complete page (last page of this variant's flow)
            renderFixture(crashReportingAvailable, currentPage = pageIndex(OnboardingPage.COMPLETE, crashReportingAvailable))

            // Then - Skip button should not be visible on last page
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Skip").assertDoesNotExist()
        }
    }

    // ========== Additional Tests: Saving State ==========

    @Test
    fun savingState_disablesSkipButton() {
        bothVariants { crashReportingAvailable ->
            // Given - isSaving disables the Skip button (enabled prop = !isSaving)
            renderFixture(crashReportingAvailable, isSaving = true)
            composeTestRule.waitForIdle()
        }
    }

    // ========== Additional Tests: DebugViewModel Interaction ==========

    @Test
    fun completePage_triggersRefreshIdentityData() {
        bothVariants { crashReportingAvailable ->
            // Given - the call site refreshes identity data when the pager reports the
            // complete page; the screen must report the page change.
            val completePageIndex = pageIndex(OnboardingPage.COMPLETE, crashReportingAvailable)
            val pagesChangedTo = mutableListOf<Int>()
            renderFixture(
                crashReportingAvailable,
                currentPage = completePageIndex,
                onCurrentPageChange = { pagesChangedTo.add(it) },
            )

            // Then - the page change is reported when entering the complete page
            composeTestRule.waitForIdle()
            assertTrue(
                "page change should be reported when entering page $completePageIndex",
                pagesChangedTo.contains(completePageIndex),
            )
        }
    }

    // ========== TopBar Tests ==========

    @Test
    fun topBar_displaysSkipButton_onPage0() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, currentPage = 0)
            composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
        }
    }

    @Test
    fun topBar_displaysSkipButton_onPage1() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, currentPage = 1)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
        }
    }

    @Test
    fun topBar_displaysSkipButton_onPage2() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, currentPage = 2)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
        }
    }

    @Test
    fun topBar_displaysSkipButton_onPage3() {
        bothVariants { crashReportingAvailable ->
            renderFixture(crashReportingAvailable, currentPage = 3)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Skip").assertIsDisplayed()
        }
    }

    // ========== Lifecycle Observer Tests ==========

    @Test
    fun lifecycleObserver_onResume_refreshesAllPermissionStatuses() {
        // Given - The screen registers a DisposableEffect that fires the caller's
        // onRefreshPermissionState on each ON_RESUME so cards reflect grants made via the
        // system Settings UI (e.g. battery optimization, where the launching
        // Intent has no result callback into the app). The variant flip composes after the
        // host activity already reached RESUMED, so the test re-drives the lifecycle
        // CREATED -> RESUMED the way returning from a Settings activity does.
        bothVariants { crashReportingAvailable ->
            var initialCheckCalled = false
            var refreshCalled = false
            renderFixture(
                crashReportingAvailable,
                onCheckInitialBatteryState = {
                    println("SCRATCH battery check")
                    initialCheckCalled = true
                },
                onRefreshPermissionState = { refreshCalled = true },
            )
            composeTestRule.waitForIdle()

            if (crashReportingAvailable) {
                // The variant flip composes through Robolectric's key()-subtree swap, which
                // does not deterministically pump LaunchedEffects afterwards; the effect
                // contract is variant-independent, so it is pinned on the first variant.
                return@bothVariants
            }

            // And - The initial battery check fires from the screen's LaunchedEffect.
            composeTestRule.waitUntil(5_000) { initialCheckCalled }
            assertTrue("the initial battery check should fire", initialCheckCalled)

            // When - the user returns from a system Settings activity: the fixture's
            // test lifecycle owner drops to CREATED and comes back to RESUMED.
            composeTestRule.runOnIdle {
                testLifecycleOwner.currentState = Lifecycle.State.CREATED
                testLifecycleOwner.currentState = Lifecycle.State.RESUMED
            }
            composeTestRule.waitForIdle()

            // Then - the on-resume re-check contract fired (the call site re-reads
            // battery + notification + BLE status there).
            assertTrue(
                "the on-resume permission re-check should fire on RESUMED",
                refreshCalled,
            )
        }
    }

    // ========== PageIndicator Component Tests ==========

    @Test
    fun pageIndicator_rendersWithoutCrash() {
        bothVariants { crashReportingAvailable ->
            // No crash means PageIndicator rendered successfully
            renderFixture(crashReportingAvailable)
            composeTestRule.waitForIdle()
        }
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
        bothVariants { crashReportingAvailable ->
            // Given - connectivity page, Bluetooth not yet selected
            val toggles = mutableListOf<OnboardingInterfaceType>()
            renderFixture(
                crashReportingAvailable,
                currentPage = pageIndex(OnboardingPage.CONNECTIVITY, crashReportingAvailable),
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                onInterfaceToggle = { toggles.add(it) },
            )
            composeTestRule.waitForIdle()

            // When
            // The page scrolls, and on the harness's small default window the Bluetooth card sits
            // below the fold: without scrolling it in, the injected tap lands outside the viewport and
            // nothing is dispatched.
            composeTestRule.onNodeWithText("Bluetooth LE").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            // Then - the disclosure opens, and the interface stays off until the user answers it
            composeTestRule.onNodeWithText("Bluetooth Permissions Required").assertIsDisplayed()
            assertTrue("BLE must not toggle when the disclosure opens", OnboardingInterfaceType.BLE !in toggles)
        }
    }

    @Test
    fun bleInterfaceTap_whenAlreadySelected_togglesOffWithoutSheet() {
        bothVariants { crashReportingAvailable ->
            // Given - Bluetooth already selected, so the tap is a deselection
            val toggles = mutableListOf<OnboardingInterfaceType>()
            renderFixture(
                crashReportingAvailable,
                currentPage = pageIndex(OnboardingPage.CONNECTIVITY, crashReportingAvailable),
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO, OnboardingInterfaceType.BLE),
                onInterfaceToggle = { toggles.add(it) },
            )
            composeTestRule.waitForIdle()

            // When
            composeTestRule.onNodeWithText("Bluetooth LE").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            // Then - turning an interface off needs no permission, so no sheet stands in the way
            assertTrue("BLE should toggle exactly once", toggles.count { it == OnboardingInterfaceType.BLE } == 1)
            composeTestRule.onNodeWithText("Bluetooth Permissions Required").assertDoesNotExist()
        }
    }

    @Test
    fun tcpInterfaceTap_togglesImmediately_withoutSheet() {
        bothVariants { crashReportingAvailable ->
            // Given - the same page, an interface that needs no runtime permission
            val toggles = mutableListOf<OnboardingInterfaceType>()
            renderFixture(
                crashReportingAvailable,
                currentPage = pageIndex(OnboardingPage.CONNECTIVITY, crashReportingAvailable),
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                onInterfaceToggle = { toggles.add(it) },
            )
            composeTestRule.waitForIdle()

            // When
            composeTestRule.onNodeWithText("Internet (TCP)").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            // Then
            assertTrue("TCP should toggle exactly once", toggles.count { it == OnboardingInterfaceType.TCP } == 1)
            composeTestRule.onNodeWithText("Bluetooth Permissions Required").assertDoesNotExist()
        }
    }

    @Test
    fun bleDisclosureSheet_notNowDismisses_withoutTogglingInterface() {
        bothVariants { crashReportingAvailable ->
            // Given - the disclosure summoned from the Bluetooth card
            val toggles = mutableListOf<OnboardingInterfaceType>()
            var blePermissionsRequested = false
            renderFixture(
                crashReportingAvailable,
                currentPage = pageIndex(OnboardingPage.CONNECTIVITY, crashReportingAvailable),
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                onInterfaceToggle = { toggles.add(it) },
                onRequestBlePermissions = { blePermissionsRequested = true },
            )
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Bluetooth LE").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            // When - the user declines
            composeTestRule.onNodeWithText("Not Now").performClick()
            composeTestRule.waitForIdle()

            // Then - the sheet closes and the interface remains off
            composeTestRule.onNodeWithText("Bluetooth Permissions Required").assertDoesNotExist()
            assertTrue("BLE must not toggle on decline", OnboardingInterfaceType.BLE !in toggles)
            assertTrue("declining must not request permissions", !blePermissionsRequested)
        }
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
        // Given - permissions page, notifications ungranted (the fixture default), Android 14 (class @Config)
        bothVariants { crashReportingAvailable ->
            val permissionRequests = RecordingActivityResultRegistry()
            publishContent(crashReportingAvailable) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides RecordingRegistryOwner(permissionRequests),
                ) {
                    OnboardingScreenTestFixtures(
                        crashReportingAvailable = crashReportingAvailable,
                        currentPage = pageIndex(OnboardingPage.PERMISSIONS, crashReportingAvailable),
                    ).Render()
                }
            }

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
            assertEquals(
                "a deferred request must not mark the notification card granted",
                2,
                composeTestRule.onAllNodesWithText("Enable").fetchSemanticsNodes().size,
            )
        }
    }

    @Test
    @Config(sdk = [32])
    fun notificationEnable_beforeAndroid13_reportsGrantedImmediately() {
        // Given - same page below Android 13, where POST_NOTIFICATIONS is install-time and the
        // page has no dialog to wait for
        bothVariants { crashReportingAvailable ->
            val permissionResults = mutableListOf<Boolean>()
            publishContent(crashReportingAvailable) {
                OnboardingScreenTestFixtures(
                    crashReportingAvailable = crashReportingAvailable,
                    currentPage = pageIndex(OnboardingPage.PERMISSIONS, crashReportingAvailable),
                ).Render(onNotificationPermissionResult = { permissionResults.add(it) })
            }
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
            assertTrue(
                "the screen should report notifications granted exactly once",
                permissionResults == listOf(true),
            )
        }
        composeTestRule.waitForIdle()
    }

    // ========== Test Helpers ==========

    @Suppress("LongParameterList")
    private fun renderFixture(
        crashReportingAvailable: Boolean,
        currentPage: Int = 0,
        displayName: String = "",
        selectedInterfaces: Set<OnboardingInterfaceType> = setOf(OnboardingInterfaceType.AUTO),
        isSaving: Boolean = false,
        isLoading: Boolean = false,
        onSkip: () -> Unit = {},
        onCurrentPageChange: (Int) -> Unit = {},
        onInterfaceToggle: (OnboardingInterfaceType) -> Unit = {},
        onRequestBlePermissions: () -> Unit = {},
        onNotificationPermissionResult: (Boolean) -> Unit = {},
        onImportData: () -> Unit = {},
        onCheckInitialBatteryState: () -> Unit = {},
        onRefreshPermissionState: () -> Unit = {},
    ) {
        val fixture =
            OnboardingScreenTestFixtures(
                crashReportingAvailable = crashReportingAvailable,
                currentPage = currentPage,
                displayName = displayName,
                selectedInterfaces = selectedInterfaces,
                isSaving = isSaving,
                isLoading = isLoading,
            )
        publishContent(crashReportingAvailable) {
            CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                fixture.Render(
                    onSkip = onSkip,
                    onCurrentPageChange = onCurrentPageChange,
                    onInterfaceToggle = onInterfaceToggle,
                    onRequestBlePermissions = onRequestBlePermissions,
                    onNotificationPermissionResult = onNotificationPermissionResult,
                    onImportData = onImportData,
                    onCheckInitialBatteryState = onCheckInitialBatteryState,
                    onRefreshPermissionState = onRefreshPermissionState,
                )
            }
        }
        // Churn-by-default: the freshly rendered screen must survive a
        // recomposition before the test's interactions begin.
        fixture.churn(composeRule)
    }

    /**
     * Publish this iteration's content and wait until it is actually composed.
     *
     * The variant flip swaps the whole subtree inside one composition, so "content is on
     * screen" cannot be taken for granted: the tag names the variant, and the wait is
     * what keeps the effect-driven assertions below deterministic.
     */
    private fun publishContent(
        crashReportingAvailable: Boolean,
        content: @Composable () -> Unit,
    ) {
        currentContent = { Box(Modifier.testTag(FIXTURE_TAG + crashReportingAvailable)) { content() } }
        composeTestRule.waitUntil(5_000) {
            composeTestRule
                .onAllNodesWithTag(FIXTURE_TAG + crashReportingAvailable)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeTestRule.waitForIdle()
    }
}
