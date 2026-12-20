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
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.AnnounceFilterUiState
import org.junit.Assert.assertEquals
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
 * The recorded callbacks are the seam; composition only reads `state`.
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
        val rec = render(AnnounceFilterUiState(announceFilterEnabled = true))

        composeRule.onNodeWithTag("announce_filter_master_toggle").assertIsOn().performClick()

        assertEquals(listOf(false), rec.enabled)
    }

    @Test
    fun callsToggle_enabled_persistsFalse() {
        val rec = render(AnnounceFilterUiState(announceFilterAllowCalls = true))

        composeRule
            .onNodeWithTag("announce_filter_calls_toggle")
            .performScrollTo()
            .assertIsOn()
            .performClick()

        assertEquals(listOf(false), rec.allowCalls)
    }

    @Test
    fun discoveryToggle_enabled_persistsFalse() {
        val rec = render(AnnounceFilterUiState(announceFilterAllowDiscovery = true))

        composeRule
            .onNodeWithTag("announce_filter_discovery_toggle")
            .performScrollTo()
            .assertIsOn()
            .performClick()

        assertEquals(listOf(false), rec.allowDiscovery)
    }

    @Test
    fun whileHostingToggle_on_persistsTrue() {
        val rec = render(AnnounceFilterUiState(announceFilterWhileHosting = false))

        composeRule
            .onNodeWithTag("announce_filter_while_hosting_toggle")
            .performScrollTo()
            .assertIsOff()
            .performClick()

        assertEquals(listOf(true), rec.whileHosting)
    }

    @Test
    fun nodesToggle_on_persistsTrue() {
        val rec = render(AnnounceFilterUiState(announceFilterAllowNodes = false))

        composeRule.onNodeWithTag("announce_filter_nodes_toggle").assertIsOff().performClick()

        assertEquals(listOf(true), rec.allowNodes)
    }

    @Test
    fun discoveryToggle_lockedWhileAutoDiscovery_clickIsIgnored() {
        val state =
            AnnounceFilterUiState(
                discoverInterfacesEnabled = true,
                announceFilterAllowDiscovery = false,
            )
        val rec = render(state)

        // forced through by Auto Discovery: checked but not actionable
        composeRule.onNodeWithTag("announce_filter_discovery_toggle").performScrollTo().assertIsOn().assertIsNotEnabled()

        composeRule.onNodeWithTag("announce_filter_discovery_toggle").performClick()

        assertEquals(0, rec.allowDiscovery.size)
        composeRule.onNodeWithText("Announce Filtering").assertIsDisplayed()
    }

    @Test
    fun hostingPausedCard_shownWhileSharingWithoutFiltering() {
        render(
            AnnounceFilterUiState(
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
        val rec = render(AnnounceFilterUiState(announceFilterCustomAspects = listOf("myapp.feature")))

        composeRule.onNodeWithContentDescription("Remove myapp.feature").performScrollTo().performClick()

        assertEquals(listOf("myapp.feature"), rec.removedAspects)
        // the row is removed by the ViewModel, not by the screen; with the state
        // pinned here the row must survive the click
        composeRule.onNodeWithText("myapp.feature").assertExists()
    }

    @Test
    fun hopsRow_click_opensDialogWithCurrentValue() {
        val rec = render(AnnounceFilterUiState(announceFilterMaxHops = 24))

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
        assertEquals(0, rec.maxHops.size)
    }

    @Test
    fun hopsDialog_outOfRange_showsRangeErrorAndDisablesApply() {
        val rec = render(AnnounceFilterUiState(announceFilterMaxHops = 0))
        openHopsDialog()

        composeRule.onNodeWithTag("announce_filter_hops_input").performTextInput("999")

        composeRule
            .onNodeWithText("Enter a number between 0 and 128 (0 = unlimited)")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("announce_filter_hops_confirm").assertIsNotEnabled()
        assertEquals(0, rec.maxHops.size)
    }

    @Test
    fun hopsDialog_validValue_appliesThroughViewModel() {
        val rec = render(AnnounceFilterUiState(announceFilterMaxHops = 0))
        openHopsDialog()

        // pre-filled "0"; clear first so the typed value is exact
        composeRule.onNodeWithTag("announce_filter_hops_input").performTextClearance()
        composeRule.onNodeWithTag("announce_filter_hops_input").performTextInput("24")

        composeRule.onNodeWithTag("announce_filter_hops_confirm").assertIsEnabled().performClick()

        assertEquals(listOf(24), rec.maxHops)
        composeRule.onNodeWithTag("announce_filter_hops_input").assertDoesNotExist()
    }

    @Test
    fun addAspectDialog_validResult_addsAndCloses() {
        val rec = render(AnnounceFilterUiState(), addAspectResult = true)
        // the add button sits at the content bottom: bring it into view first
        composeRule.onNodeWithTag("announce_filter_add_aspect").performScrollTo().performClick()

        composeRule.onNodeWithTag("announce_filter_aspect_field").performTextInput("myapp.feature")
        composeRule.onNodeWithTag("announce_filter_aspect_confirm").performClick()

        assertEquals(listOf("myapp.feature"), rec.addedAspects)
        composeRule.onNodeWithTag("announce_filter_aspect_field").assertDoesNotExist()
    }

    @Test
    fun addAspectDialog_rejectedResult_staysOpenWithInvalidHint() {
        val rec = render(AnnounceFilterUiState(), addAspectResult = false)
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
        render(AnnounceFilterUiState())

        composeRule.onNodeWithText("Restart required to apply").assertDoesNotExist()
    }

    @Test
    fun restartBar_whenPending_clickRestartsService() {
        val rec = render(AnnounceFilterUiState(announceFilterMaxHops = 8, announceFilterPending = true))

        // near the content bottom: exists, then scrolled into view by the click
        composeRule.onNodeWithText("Restart required to apply").assertExists()
        composeRule.onNodeWithTag("announce_filter_restart").performScrollTo().performClick()

        assertEquals(1, rec.restarts)
    }

    /** The hops row lives mid-scroll; clicking it blind lands nowhere (Wave-1 idiom). */
    private fun openHopsDialog() {
        composeRule.onNodeWithTag("announce_filter_hops_row").performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    /** Recorded callback invocations, standing in for the hoisted ViewModel seam. */
    private class FilterCallbacks {
        val enabled = mutableListOf<Boolean>()
        val allowNodes = mutableListOf<Boolean>()
        val allowCalls = mutableListOf<Boolean>()
        val allowDiscovery = mutableListOf<Boolean>()
        val whileHosting = mutableListOf<Boolean>()
        val maxHops = mutableListOf<Int>()
        val addedAspects = mutableListOf<String>()
        val removedAspects = mutableListOf<String>()
        var restarts = 0
    }

    private fun render(
        state: AnnounceFilterUiState,
        addAspectResult: Boolean? = null,
    ): FilterCallbacks {
        val recorded = FilterCallbacks()
        composeRule.setContent {
            MaterialTheme {
                AnnounceFilterScreen(
                    state = state,
                    onNavigateBack = {},
                    onSetAnnounceFilterEnabled = { recorded.enabled += it },
                    onSetAnnounceFilterAllowNodes = { recorded.allowNodes += it },
                    onSetAnnounceFilterAllowCalls = { recorded.allowCalls += it },
                    onSetAnnounceFilterAllowDiscovery = { recorded.allowDiscovery += it },
                    onSetAnnounceFilterWhileHosting = { recorded.whileHosting += it },
                    onSetAnnounceFilterMaxHops = { recorded.maxHops += it },
                    onAddAnnounceFilterAspect = { aspect, onResult ->
                        recorded.addedAspects += aspect
                        addAspectResult?.let(onResult)
                    },
                    onRemoveAnnounceFilterAspect = { recorded.removedAspects += it },
                    onRestartService = { recorded.restarts++ },
                )
            }
        }
        composeRule.waitForIdle()
        return recorded
    }
}
