package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.service.AppUpdateResult
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.SystemInfo
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AboutCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private val fullSystemInfo =
        SystemInfo(
            appVersion = "3.0.7",
            appBuildCode = 30007,
            buildType = "debug",
            gitCommitHash = "abc1234",
            buildDate = "2025-01-16 10:30",
            androidVersion = "14",
            apiLevel = 34,
            deviceModel = "Pixel 7",
            manufacturer = "Google",
            identityHash = "a1b2c3d4e5f6",
            reticulumVersion = "1.0.4",
            lxmfVersion = "0.9.2",
            bleReticulumVersion = "0.2.2",
        )

    private val minimalSystemInfo =
        SystemInfo(
            appVersion = "3.0.1",
            appBuildCode = 30001,
            buildType = "release",
            gitCommitHash = "xyz9999",
            buildDate = "2025-01-15 09:00",
            androidVersion = "13",
            apiLevel = 33,
            deviceModel = "Samsung S21",
            manufacturer = "Samsung",
            identityHash = null,
            reticulumVersion = null,
            lxmfVersion = null,
            bleReticulumVersion = null,
        )

    @Test
    fun `displays Columba logo`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Columba Logo").assertExists()
    }

    @Test
    fun `displays app name`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Columba").assertExists()
    }

    @Test
    fun `displays tagline`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText(
            "Native Android messaging app using Bluetooth LE, TCP, or RNode (LoRa) over LXMF and Reticulum",
        ).assertExists()
    }

    @Test
    fun `displays app information section header`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("App Information").assertExists()
    }

    @Test
    fun `displays copy system info button`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Copy System Info").assertExists()
    }

    @Test
    fun `displays report bug button`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Report Bug").assertExists()
    }

    @Test
    fun `view license handles missing external activity without crashing`() {
        assertMissingExternalActivityHandled("View License")
    }

    @Test
    fun `resource link handles missing external activity without crashing`() {
        assertMissingExternalActivityHandled("GitHub Repository")
    }

    @Test
    fun `view release handles missing external activity without crashing`() {
        assertMissingExternalActivityHandled(
            buttonText = "View Release",
            updateCheckResult =
                AppUpdateResult.UpdateAvailable(
                    currentVersion = "3.0.7",
                    tagName = "v3.0.8",
                    htmlUrl = "https://example.invalid/release",
                    isPrerelease = false,
                ),
        )
    }

    @Test
    fun `external links handle security exception without crashing`() {
        assertMissingExternalActivityHandled(
            buttonText = "View License",
            launchFailure = SecurityException("External activities blocked"),
        )
    }

    private fun assertMissingExternalActivityHandled(
        buttonText: String,
        updateCheckResult: AppUpdateResult = AppUpdateResult.Idle,
        launchFailure: RuntimeException = ActivityNotFoundException("No browser installed"),
    ) {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        var launchAttempts = 0
        val noExternalActivityContext =
            object : ContextWrapper(baseContext) {
                override fun startActivity(intent: Intent) {
                    launchAttempts += 1
                    throw launchFailure
                }
            }

        composeTestRule.setContent {
            CompositionLocalProvider(LocalContext provides noExternalActivityContext) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ColumbaTheme {
                        AboutCard(
                            isExpanded = true,
                            onExpandedChange = {},
                            systemInfo = fullSystemInfo,
                            onCopySystemInfo = {},
                            onReportBug = {},
                            updateCheckResult = updateCheckResult,
                        )
                    }
                }
            }
        }

        composeTestRule
            .onNodeWithText(buttonText)
            .performScrollTo()
            .performClick()

        assertEquals(1, launchAttempts)
        assertEquals(
            baseContext.getString(R.string.error_no_app_for_link),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun `renders without crashing with full system info`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        // If we get here without crashing, the test passes
        composeTestRule.onNodeWithText("Columba").assertExists()
    }

    @Test
    fun `renders without crashing with minimal system info`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = minimalSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        // Should still render the basic structure
        composeTestRule.onNodeWithText("Columba").assertExists()
        composeTestRule.onNodeWithText("Copy System Info").assertExists()
    }

    @Test
    fun `renders without crashing with null protocol versions`() {
        val infoWithNullVersions =
            fullSystemInfo.copy(
                reticulumVersion = null,
                lxmfVersion = null,
                bleReticulumVersion = null,
            )

        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = infoWithNullVersions,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Columba").assertExists()
    }

    @Test
    fun `renders without crashing with null identity hash`() {
        val infoWithNullIdentity = fullSystemInfo.copy(identityHash = null)

        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = infoWithNullIdentity,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Columba").assertExists()
    }

    @Test
    fun `displays version number from system info`() {
        val customVersionInfo = fullSystemInfo.copy(appVersion = "9.9.9")

        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = customVersionInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("9.9.9").assertExists()
    }

    @Test
    fun `card renders with all edge cases`() {
        val edgeCaseInfo =
            SystemInfo(
                appVersion = "",
                appBuildCode = 0,
                buildType = "",
                gitCommitHash = "",
                buildDate = "",
                androidVersion = "",
                apiLevel = 0,
                deviceModel = "",
                manufacturer = "",
                identityHash = null,
                reticulumVersion = null,
                lxmfVersion = null,
                bleReticulumVersion = null,
            )

        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = edgeCaseInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        // Should still render basic structure without crashing
        composeTestRule.onNodeWithText("Columba").assertExists()
        composeTestRule.onNodeWithText("Copy System Info").assertExists()
    }

    @Test
    fun `card contains section headers`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        // Verify key section headers exist
        composeTestRule.onNodeWithText("App Information").assertExists()
        composeTestRule.onNodeWithText("Device Information").assertExists()
        composeTestRule.onNodeWithText("Protocol Versions").assertExists()
        composeTestRule.onNodeWithText("Links & Resources").assertExists()
        composeTestRule.onNodeWithText("Built With").assertExists()
    }

    @Test
    fun `card contains identity section when hash is present`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Identity").assertExists()
        composeTestRule.onNodeWithText("a1b2c3d4e5f6").assertExists()
    }

    @Test
    fun `card omits identity section when hash is null`() {
        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = minimalSystemInfo,
                    onCopySystemInfo = {},
                    onReportBug = {},
                )
            }
        }

        // Identity section should not exist
        composeTestRule.onNodeWithText("Identity Hash").assertDoesNotExist()
    }

    @Test
    fun `callback is not invoked when card is first rendered`() {
        var callbackInvoked = false

        composeTestRule.setContent {
            ColumbaTheme {
                AboutCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    systemInfo = fullSystemInfo,
                    onCopySystemInfo = { callbackInvoked = true },
                    onReportBug = {},
                )
            }
        }

        // Wait for composition to settle
        composeTestRule.waitForIdle()

        // Callback should not be invoked during initial render
        assert(!callbackInvoked)
    }

    // -- Layer B extension (issue 116): the callbacks and guarded paths the tests above never fire. --

    @Test
    fun `copy system info button invokes onCopySystemInfo exactly once`() {
        var invocations = 0
        renderForInteractions(calls = CardCalls(onCopySystemInfo = { invocations += 1 }))

        composeTestRule
            .onNodeWithText(resText(R.string.about_copy_system_info), substring = false)
            .performScrollTo()
            .performClick()

        assertEquals(1, invocations)
    }

    @Test
    fun `report bug button invokes onReportBug exactly once`() {
        var invocations = 0
        renderForInteractions(calls = CardCalls(onReportBug = { invocations += 1 }))

        composeTestRule
            .onNodeWithText(resText(R.string.about_report_bug), substring = false)
            .performScrollTo()
            .performClick()

        assertEquals(1, invocations)
    }

    @Test
    fun `check for updates button invokes onCheckForUpdates exactly once`() {
        var invocations = 0
        renderForInteractions(calls = CardCalls(onCheckForUpdates = { invocations += 1 }))

        composeTestRule
            .onNodeWithText(resText(R.string.about_check_for_updates), substring = false)
            .performScrollTo()
            .performClick()

        assertEquals(1, invocations)
    }

    /**
     * The switch is stateless: it hands the intent back and renders what it was given. Clicking it
     * with the flag off therefore fires once with `true` and leaves it off until the caller says so.
     */
    @Test
    fun `prerelease switch reports true and does not own the flag`() {
        val requests = mutableListOf<Boolean>()
        renderForInteractions(calls = CardCalls(onSetIncludePrereleaseUpdates = { requests += it }))

        composeTestRule
            .onNode(isToggleable())
            .performScrollTo()
            .performClick()

        assertEquals(listOf(true), requests)
        composeTestRule.onNode(isToggleable()).assertIsOff()
    }

    @Test
    fun `prerelease switch reflects an enabled flag from the caller`() {
        renderForInteractions(state = CardState(includePrereleaseUpdates = true))

        composeTestRule.onNode(isToggleable()).assertIsOn()
    }

    /**
     * The guarded update path from both sides: no check running leaves the update button enabled, a
     * running check leaves it not (`AboutCard.kt:208-211`), which is what stops a second request
     * stacking on the one in flight.
     *
     * Neither test taps that button, and that is deliberate rather than an omission. The Checking
     * render needs the test clock parked, because its indeterminate progress indicator never reaches
     * idle (plan §2.1 item 5); and with the clock parked, a scroll or gesture call does not return —
     * `performScrollTo` sits in `Espresso.onIdle` accumulating spans until the test fork dies of heap
     * exhaustion (`.scratch/ui-extraction-harness/findings/parked-main-clock-input-calls-never-return.md`).
     * A disabled Material 3 button also keeps publishing its `OnClick` semantics action, and invoking
     * that action directly *does* fire `onCheckForUpdates`, so bypassing the viewport that way would
     * characterize the framework, not the card.
     */
    @Test
    fun `check for updates button is enabled when no check runs`() {
        renderForInteractions()

        composeTestRule
            .onNodeWithText(resText(R.string.about_check_for_updates), substring = false)
            .assertIsEnabled()
    }

    @Test
    fun `check for updates button is disabled while a check runs`() {
        renderForInteractions(state = CardState(updateCheckResult = AppUpdateResult.Checking), settleToIdle = false)

        composeTestRule
            .onNodeWithText(resText(R.string.about_check_for_updates), substring = false)
            .assertIsNotEnabled()
    }

    @Test
    fun `tapping the card title requests collapse`() {
        val requests = mutableListOf<Boolean>()
        renderForInteractions(calls = CardCalls(onExpandedChange = { requests += it }))

        composeTestRule
            .onNodeWithText(resText(R.string.about_title), substring = false)
            .performClick()

        assertEquals(listOf(false), requests)
    }

    @Test
    fun `tapping the collapse chevron requests collapse`() {
        val requests = mutableListOf<Boolean>()
        renderForInteractions(calls = CardCalls(onExpandedChange = { requests += it }))

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .performClick()

        assertEquals(listOf(false), requests)
    }

    @Test
    fun `collapsed card exposes only its header`() {
        renderForInteractions(state = CardState(isExpanded = false))

        composeTestRule.onNodeWithText(resText(R.string.about_title), substring = false).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.about_copy_system_info), substring = false).assertDoesNotExist()
        composeTestRule.onNodeWithText(resText(R.string.about_report_bug), substring = false).assertDoesNotExist()
    }

    @Test
    fun `up to date result names the current version`() {
        renderForInteractions(state = CardState(updateCheckResult = AppUpdateResult.UpToDate("3.0.7")))

        composeTestRule
            .onNodeWithText(resText(R.string.about_up_to_date, "3.0.7"), substring = false)
            .assertExists()
    }

    @Test
    fun `update available result names the tag and offers the release action`() {
        renderForInteractions(
            state =
                CardState(
                    updateCheckResult =
                        AppUpdateResult.UpdateAvailable(
                            currentVersion = "3.0.7",
                            tagName = "v3.0.8",
                            htmlUrl = "https://example.invalid/release",
                            isPrerelease = false,
                        ),
                ),
        )

        composeTestRule
            .onNodeWithText(resText(R.string.about_update_available, "v3.0.8"), substring = false)
            .assertExists()
        composeTestRule.onNodeWithText(resText(R.string.about_view_release), substring = false).assertExists()
    }

    @Test
    fun `error result renders the resolved message without a release action`() {
        renderForInteractions(
            state = CardState(updateCheckResult = AppUpdateResult.Error(UiMessage.Text(R.string.update_network_error))),
        )

        composeTestRule.onNodeWithText(resText(R.string.update_network_error), substring = false).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.about_view_release), substring = false).assertDoesNotExist()
    }

    /**
     * Each protocol row is gated on its own probe: an unprobed version leaves no label behind, which
     * is what separates an empty version string from a version the app never learned.
     */
    @Test
    fun `protocol and identity rows render only for probed values`() {
        renderForInteractions(state = CardState(systemInfo = minimalSystemInfo))

        listOf(
            R.string.about_reticulum,
            R.string.about_lxmf,
            R.string.about_ble_reticulum,
            R.string.about_lxst,
            R.string.about_identity,
        ).forEach { id ->
            composeTestRule.onNodeWithText(resText(id), substring = false).assertDoesNotExist()
        }
    }

    /**
     * Each protocol row and the identity section is gated on its OWN probe (`AboutCard.kt:112-125`). The
     * all-probed render (layer-A `expanded`) and the no-probe render (the test above) cannot tell that
     * apart: gate every row on `systemInfo.reticulumVersion != null` and both of those still look right,
     * while a known LXST version would silently vanish from a screen whose Reticulum version was never
     * learned. So each probe is rendered alone here — its own row present, the other four absent.
     */
    @Test
    fun `reticulum row renders alone when only it is probed`() {
        assertSoleProbeRow(R.string.about_reticulum, minimalSystemInfo.copy(reticulumVersion = "1.0.4"))
    }

    @Test
    fun `lxmf row renders alone when only it is probed`() {
        assertSoleProbeRow(R.string.about_lxmf, minimalSystemInfo.copy(lxmfVersion = "0.9.2"))
    }

    @Test
    fun `ble reticulum row renders alone when only it is probed`() {
        assertSoleProbeRow(R.string.about_ble_reticulum, minimalSystemInfo.copy(bleReticulumVersion = "0.2.2"))
    }

    @Test
    fun `lxst row renders alone when only it is probed`() {
        assertSoleProbeRow(R.string.about_lxst, minimalSystemInfo.copy(lxstVersion = "0.1.3"))
    }

    @Test
    fun `identity section renders alone when only it is probed`() {
        assertSoleProbeRow(R.string.about_identity, minimalSystemInfo.copy(identityHash = "a1b2c3d4e5f6"))
    }

    private fun assertSoleProbeRow(
        visibleLabel: Int,
        systemInfo: SystemInfo,
    ) {
        renderForInteractions(state = CardState(systemInfo = systemInfo))

        val probeLabels =
            listOf(
                R.string.about_reticulum,
                R.string.about_lxmf,
                R.string.about_ble_reticulum,
                R.string.about_lxst,
                R.string.about_identity,
            )
        composeTestRule
            .onNodeWithText(resText(visibleLabel), substring = false)
            .assertExists()
        probeLabels
            .filterNot { it == visibleLabel }
            .forEach { id ->
                composeTestRule
                    .onNodeWithText(resText(id), substring = false)
                    .assertDoesNotExist()
            }
    }

    /** The card title-cases the raw build type for display; drop that and the row reads `debug`. */
    @Test
    fun `build type row is title cased`() {
        renderForInteractions(state = CardState(systemInfo = fullSystemInfo.copy(buildType = "debug")))

        composeTestRule.onNodeWithText("Debug", substring = false).assertExists()
    }

    /**
     * The card's inputs as one value. `detekt` caps a function at 8 parameters and `AboutCard` takes
     * nine, so state and callbacks travel as bundles and the render helper stays readable.
     *
     * A `null` [systemInfo] means "the full one this class renders by default" — a nested class cannot
     * name an instance member of its outer class as a default value.
     */
    private data class CardState(
        val isExpanded: Boolean = true,
        val systemInfo: SystemInfo? = null,
        val updateCheckResult: AppUpdateResult = AppUpdateResult.Idle,
        val includePrereleaseUpdates: Boolean = false,
    )

    /** The card's callbacks; each records nothing unless the test hands it a recorder. */
    private data class CardCalls(
        val onCopySystemInfo: () -> Unit = {},
        val onReportBug: () -> Unit = {},
        val onCheckForUpdates: () -> Unit = {},
        val onSetIncludePrereleaseUpdates: (Boolean) -> Unit = {},
        val onExpandedChange: (Boolean) -> Unit = {},
    )

    private fun renderForInteractions(
        state: CardState = CardState(),
        calls: CardCalls = CardCalls(),
        settleToIdle: Boolean = true,
    ) {
        // The Checking state's indeterminate progress indicator never idles: settle by frame instead
        // (plan §2.1 item 5), otherwise waitForIdle advances the test clock forever.
        if (!settleToIdle) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            ColumbaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AboutCard(
                        isExpanded = state.isExpanded,
                        onExpandedChange = calls.onExpandedChange,
                        systemInfo = state.systemInfo ?: fullSystemInfo,
                        onCopySystemInfo = calls.onCopySystemInfo,
                        onReportBug = calls.onReportBug,
                        updateCheckResult = state.updateCheckResult,
                        includePrereleaseUpdates = state.includePrereleaseUpdates,
                        onCheckForUpdates = calls.onCheckForUpdates,
                        onSetIncludePrereleaseUpdates = calls.onSetIncludePrereleaseUpdates,
                    )
                }
            }
        }
        if (settleToIdle) {
            composeRule.waitForIdle()
        } else {
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        }
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)
}
