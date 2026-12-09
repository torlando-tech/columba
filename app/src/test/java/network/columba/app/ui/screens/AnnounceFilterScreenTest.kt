package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.SettingsViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [AnnounceFilterScreen] (issue 046): every persist callback and
 * the guarded paths — the Auto-Discovery-locked discovery toggle (disabled,
 * forced-on, no callback on click), the hop dialog's range validation (out of
 * range disables Apply), the add-aspect dialog's rejected-result path (stays
 * open with the invalid hint), the hosting-paused card, the per-aspect remove
 * callback, and the pending restart bar (absent when not pending).
 *
 * The ViewModel is the seam; composition only reads `state`, so no relaxed
 * mocks are needed — every method these tests reach is stubbed explicitly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceFilterScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun masterToggle_off_persistsFalse() {
        val viewModel = render(SettingsState(announceFilterEnabled = true))

        composeRule.onNodeWithTag("announce_filter_master_toggle").assertIsOn().performClick()

        verify(exactly = 1) { viewModel.setAnnounceFilterEnabled(false) }
    }

    @Test
    fun callsToggle_enabled_persistsFalse() {
        val viewModel = render(SettingsState(announceFilterAllowCalls = true))

        composeRule
            .onNodeWithTag("announce_filter_calls_toggle")
            .performScrollTo()
            .assertIsOn()
            .performClick()

        verify(exactly = 1) { viewModel.setAnnounceFilterAllowCalls(false) }
    }

    @Test
    fun discoveryToggle_enabled_persistsFalse() {
        val viewModel = render(SettingsState(announceFilterAllowDiscovery = true))

        composeRule
            .onNodeWithTag("announce_filter_discovery_toggle")
            .performScrollTo()
            .assertIsOn()
            .performClick()

        verify(exactly = 1) { viewModel.setAnnounceFilterAllowDiscovery(false) }
    }

    @Test
    fun whileHostingToggle_on_persistsTrue() {
        val viewModel = render(SettingsState(announceFilterWhileHosting = false))

        composeRule
            .onNodeWithTag("announce_filter_while_hosting_toggle")
            .performScrollTo()
            .assertIsOff()
            .performClick()

        verify(exactly = 1) { viewModel.setAnnounceFilterWhileHosting(true) }
    }

    @Test
    fun nodesToggle_on_persistsTrue() {
        val viewModel = render(SettingsState(announceFilterAllowNodes = false))

        composeRule.onNodeWithTag("announce_filter_nodes_toggle").assertIsOff().performClick()

        verify(exactly = 1) { viewModel.setAnnounceFilterAllowNodes(true) }
    }

    @Test
    fun discoveryToggle_lockedWhileAutoDiscovery_clickIsIgnored() {
        val state =
            SettingsState(
                discoverInterfacesEnabled = true,
                announceFilterAllowDiscovery = false,
            )
        val viewModel = render(state)

        // forced through by Auto Discovery: checked but not actionable
        composeRule.onNodeWithTag("announce_filter_discovery_toggle").performScrollTo().assertIsOn().assertIsNotEnabled()

        composeRule.onNodeWithTag("announce_filter_discovery_toggle").performClick()

        verify(exactly = 0) { viewModel.setAnnounceFilterAllowDiscovery(any()) }
        composeRule.onNodeWithText("Announce Filtering").assertIsDisplayed()
    }

    @Test
    fun hostingPausedCard_shownWhileSharingWithoutFiltering() {
        render(
            SettingsState(
                isHostingSharedInstance = true,
                announceFilterWhileHosting = false,
            ),
        )

        composeRule
            .onNodeWithText(
                "Sharing your instance; filtering is paused so other connected apps may receive the announces they need.",
            ).performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun aspectRemove_click_removesThatAspect() {
        val viewModel = render(SettingsState(announceFilterCustomAspects = listOf("myapp.feature")))

        composeRule.onNodeWithContentDescription("Remove myapp.feature").performScrollTo().performClick()

        verify(exactly = 1) { viewModel.removeAnnounceFilterAspect("myapp.feature") }
        // the row is removed by the ViewModel, not by the screen; with the state
        // pinned here the row must survive the click
        composeRule.onNodeWithText("myapp.feature").assertExists()
    }

    @Test
    fun hopsRow_click_opensDialogWithCurrentValue() {
        val viewModel = render(SettingsState(announceFilterMaxHops = 24))

        openHopsDialog()

        // row + dialog title + field label share the string; the helper line is dialog-only
        composeRule
            .onNodeWithText(
                "Announces heard beyond this many hops are dropped before any further processing. 0–128.",
            ).assertIsDisplayed()
        val input = composeRule.onNodeWithTag("announce_filter_hops_input").fetchSemanticsNode()
        org.junit.Assert.assertEquals(
            "the dialog must be pre-filled with the persisted hops value",
            "24",
            input.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text,
        )
        verify(exactly = 0) { viewModel.setAnnounceFilterMaxHops(any()) }
    }

    @Test
    fun hopsDialog_outOfRange_showsRangeErrorAndDisablesApply() {
        val viewModel = render(SettingsState(announceFilterMaxHops = 0))
        openHopsDialog()

        composeRule.onNodeWithTag("announce_filter_hops_input").performTextInput("999")

        composeRule
            .onNodeWithText("Enter a number between 0 and 128 (0 = unlimited)")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("announce_filter_hops_confirm").assertIsNotEnabled()
        verify(exactly = 0) { viewModel.setAnnounceFilterMaxHops(any()) }
    }

    @Test
    fun hopsDialog_validValue_appliesThroughViewModel() {
        val viewModel = render(SettingsState(announceFilterMaxHops = 0))
        openHopsDialog()

        // pre-filled "0"; clear first so the typed value is exact
        composeRule.onNodeWithTag("announce_filter_hops_input").performTextClearance()
        composeRule.onNodeWithTag("announce_filter_hops_input").performTextInput("24")

        composeRule.onNodeWithTag("announce_filter_hops_confirm").assertIsEnabled().performClick()

        verify(exactly = 1) { viewModel.setAnnounceFilterMaxHops(24) }
        composeRule.onNodeWithTag("announce_filter_hops_input").assertDoesNotExist()
    }

    @Test
    fun addAspectDialog_validResult_addsAndCloses() {
        val viewModel = render(SettingsState())
        every { viewModel.addAnnounceFilterAspect(any(), any()) } answers {
            secondArg<(Boolean) -> Unit>().invoke(true)
        }
        // the add button sits at the content bottom: bring it into view first
        composeRule.onNodeWithTag("announce_filter_add_aspect").performScrollTo().performClick()

        composeRule.onNodeWithTag("announce_filter_aspect_field").performTextInput("myapp.feature")
        composeRule.onNodeWithTag("announce_filter_aspect_confirm").performClick()

        verify(exactly = 1) { viewModel.addAnnounceFilterAspect("myapp.feature", any()) }
        composeRule.onNodeWithTag("announce_filter_aspect_field").assertDoesNotExist()
    }

    @Test
    fun addAspectDialog_rejectedResult_staysOpenWithInvalidHint() {
        val viewModel = render(SettingsState())
        every { viewModel.addAnnounceFilterAspect(any(), any()) } answers {
            secondArg<(Boolean) -> Unit>().invoke(false)
        }
        // the add button sits at the content bottom: bring it into view first
        composeRule.onNodeWithTag("announce_filter_add_aspect").performScrollTo().performClick()

        composeRule.onNodeWithTag("announce_filter_aspect_field").performTextInput("Bad Aspect!")
        composeRule.onNodeWithTag("announce_filter_aspect_confirm").performClick()

        composeRule
            .onNodeWithText("Use lowercase letters, digits, dots, hyphens or underscores — e.g. myapp.feature")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("announce_filter_aspect_field").assertIsDisplayed()
    }

    @Test
    fun restartBar_absentWhenAppliedMatchesPersisted() {
        render(SettingsState())

        composeRule.onNodeWithText("Restart required to apply").assertDoesNotExist()
    }

    @Test
    fun restartBar_whenPending_clickRestartsService() {
        val viewModel = render(SettingsState(announceFilterMaxHops = 8))

        // near the content bottom: exists, then scrolled into view by the click
        composeRule.onNodeWithText("Restart required to apply").assertExists()
        composeRule.onNodeWithTag("announce_filter_restart").performScrollTo().performClick()

        verify(exactly = 1) { viewModel.restartService() }
    }

    /** The hops row lives mid-scroll; clicking it blind lands nowhere (Wave-1 idiom). */
    private fun openHopsDialog() {
        composeRule.onNodeWithTag("announce_filter_hops_row").performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun render(state: SettingsState): SettingsViewModel {
        val viewModel = mockk<SettingsViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.setAnnounceFilterEnabled(any()) } just Runs
        every { viewModel.setAnnounceFilterAllowNodes(any()) } just Runs
        every { viewModel.setAnnounceFilterAllowCalls(any()) } just Runs
        every { viewModel.setAnnounceFilterAllowDiscovery(any()) } just Runs
        every { viewModel.setAnnounceFilterWhileHosting(any()) } just Runs
        every { viewModel.setAnnounceFilterMaxHops(any()) } just Runs
        every { viewModel.removeAnnounceFilterAspect(any()) } just Runs
        every { viewModel.restartService() } just Runs
        composeRule.setContent {
            MaterialTheme {
                AnnounceFilterScreen(
                    viewModel = viewModel,
                    onNavigateBack = {},
                )
            }
        }
        composeRule.waitForIdle()
        return viewModel
    }
}
