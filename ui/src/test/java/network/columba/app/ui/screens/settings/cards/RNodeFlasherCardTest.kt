package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [RNodeFlasherCard]: Robolectric over the real production composable,
 * faked only at its seams — recorders for `onExpandedChange`, `onOpenFlasher` and `onOpenPyxisUpdater`,
 * which are the card's only observable effect (`RNodeFlasherCard.kt:36-41`: no ViewModel, no capability
 * lookup, no navigation host behind them). So each test pins the exact argument the Settings screen will
 * persist and, the point of this card, *which* of its two routes a tap opens.
 *
 * This is the only settings card with two destinations (`SettingsScreen.kt:623-628` wires
 * `onOpenFlasher` → the RNode flasher wizard and `onOpenPyxisUpdater` → the Pyxis updater), so the
 * distinguishing risk in a `:ui` extraction is a crossed wire: both buttons routed to one wizard. Every
 * action test therefore asserts the other counter stayed at zero, not just that some callback fired.
 *
 * Covered: both header affordances of `CollapsibleSettingsCard` — the chevron
 * (`CollapsibleSettingsCard.kt:115-131`) and the title row (`:85-91`) — each requesting the *toggled*
 * expansion, from both directions; each action firing its own route exactly once and touching no other
 * seam; that a tap on either hint line fires nothing, so the body is not accidentally inside the header's
 * hit box; and the card's guarded path — collapsed, its body is not composed at all, so both routes are
 * unreachable rather than merely hidden.
 *
 * Every tap is a real `performClick()` on a node first asserted displayed. The card is short, so in this
 * rig every affordance sits inside the window without scrolling, and `assertIsDisplayed()` is what makes
 * that a precondition instead of an assumption: an affordance pushed out of frame would fail here rather
 * than no-op the way an injected tap on an off-window node does (finding
 * `robolectric-verticalscroll-scroll-execution.md`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RNodeFlasherCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every expansion request in order, and how often each of the card's two routes was opened. */
    private class Recorder {
        val expansionRequests = mutableListOf<Boolean>()
        var flasherCalls = 0
        var pyxisCalls = 0
    }

    // ========== Expansion ==========

    @Test
    fun expandedCard_collapseChevronRequestsCollapse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, recorder = recorder)

        composeRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .assertIsDisplayed()
            .performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
    }

    @Test
    fun collapsedCard_expandChevronRequestsExpansion() {
        val recorder = Recorder()
        renderCard(isExpanded = false, recorder = recorder)

        composeRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_expand))
            .assertIsDisplayed()
            .performClick()

        assertEquals(listOf(true), recorder.expansionRequests)
    }

    /** The whole header row is clickable in `CollapsibleSettingsCard.kt:85-91`, not only the chevron. */
    @Test
    fun expandedCard_headerRowClickRequestsCollapse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, recorder = recorder)

        headerRow().assertIsDisplayed().performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
    }

    @Test
    fun collapsedCard_headerRowClickRequestsExpansion() {
        val recorder = Recorder()
        renderCard(isExpanded = false, recorder = recorder)

        headerRow().assertIsDisplayed().performClick()

        assertEquals(listOf(true), recorder.expansionRequests)
    }

    // ========== The card's two routes ==========

    /**
     * The primary action opens the RNode flasher once — and not the Pyxis updater, and not the collapse.
     * The zeroed sibling counters are the claim: the two buttons share a body, a `:ui` extraction that
     * wires both to one callback keeps a working-looking card.
     */
    @Test
    fun expandedCard_flasherActionOpensTheRNodeFlasherOnceAndNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, recorder = recorder)

        flasherAction().assertIsDisplayed().performClick()

        assertEquals(1, recorder.flasherCalls)
        assertEquals(0, recorder.pyxisCalls)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    /** The same claim for the outlined button, so a crossed pair cannot pass either way. */
    @Test
    fun expandedCard_pyxisActionOpensThePyxisUpdaterOnceAndNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, recorder = recorder)

        pyxisAction().assertIsDisplayed().performClick()

        assertEquals(1, recorder.pyxisCalls)
        assertEquals(0, recorder.flasherCalls)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    /**
     * Each route opens once per tap: a second tap on the same button is a second navigation request, not
     * a debounced no-op, which is what the Settings screen's navigation callback assumes.
     */
    @Test
    fun expandedCard_repeatedTapsOnOneActionRequestItsRouteTwice() {
        val recorder = Recorder()
        renderCard(isExpanded = true, recorder = recorder)

        flasherAction().performClick()
        flasherAction().performClick()

        assertEquals(2, recorder.flasherCalls)
        assertEquals(0, recorder.pyxisCalls)
    }

    /**
     * The two hint lines are hints, not affordances: tapping either must open no route and toggle
     * nothing. This is the seam a `:ui` extraction breaks by wrapping the card body in the header's
     * `clickable`, and here also by giving a hint its own `onClick` that re-opens a wizard.
     */
    @Test
    fun expandedCard_tappingEitherHintLineFiresNoCallback() {
        val recorder = Recorder()
        renderCard(isExpanded = true, recorder = recorder)

        for (label in listOf(resText(R.string.firmware_flashers_description), resText(R.string.firmware_flashers_pyxis_preserves_data))) {
            composeRule
                .onNodeWithText(label, substring = false)
                .assertIsDisplayed()
                .performClick()
        }

        assertEquals(0, recorder.flasherCalls)
        assertEquals(0, recorder.pyxisCalls)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    // ========== Guarded path: collapsed ==========

    /**
     * Collapsed, the body lives in an `AnimatedVisibility` that is not composed
     * (`CollapsibleSettingsCard.kt:136-145`), so *both* routes are absent from the tree rather than
     * hidden behind it. Absence — not `assertIsNotDisplayed` — is what pins that the guard is the card's
     * own expansion state and not a paint-time clip an extraction could drop.
     */
    @Test
    fun collapsedCard_doesNotComposeEitherRouteActionAtAll() {
        val recorder = Recorder()
        renderCard(isExpanded = false, recorder = recorder)

        composeRule.onNodeWithText(resText(R.string.firmware_flashers_title), substring = false).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.firmware_flashers_description), substring = false)
            .assertDoesNotExist()
        composeRule
            .onNodeWithText(resText(R.string.firmware_flashers_pyxis_preserves_data), substring = false)
            .assertDoesNotExist()
        composeRule.onNode(hasClickAction() and hasText(resText(R.string.firmware_flashers_open_rnode), substring = false)).assertDoesNotExist()
        composeRule.onNode(hasClickAction() and hasText(resText(R.string.pyxis_update_attachment_action), substring = false)).assertDoesNotExist()

        assertEquals(0, recorder.flasherCalls)
        assertEquals(0, recorder.pyxisCalls)
    }

    // ========== Rig ==========

    /**
     * The card inside the scrolling column `SettingsScreen` hosts its cards in
     * (`SettingsScreen.kt:329-334`: the scroll modifier outermost, the 16 dp padding inside it), so the
     * card gets the width the user gets and no affordance is measured in a frame the app never gives it.
     */
    private fun renderCard(
        isExpanded: Boolean,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    RNodeFlasherCard(
                        isExpanded = isExpanded,
                        onExpandedChange = { recorder.expansionRequests += it },
                        onOpenFlasher = { recorder.flasherCalls++ },
                        onOpenPyxisUpdater = { recorder.pyxisCalls++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun headerRow() = clickableRowWith(resText(R.string.firmware_flashers_title))

    /** The card's primary route: the clickable node labelled "Open RNode Flasher". */
    private fun flasherAction() = clickableRowWith(resText(R.string.firmware_flashers_open_rnode))

    /** The card's secondary route: the clickable node labelled "Update Pyxis". */
    private fun pyxisAction() = clickableRowWith(resText(R.string.pyxis_update_attachment_action))

    /**
     * The clickable node whose merged label is [label]. Not `onNodeWithText(label)` alone — the label
     * inside the row is a different, non-clickable node, and tapping it would prove nothing about the
     * row's own hit box.
     */
    private fun clickableRowWith(label: String) = composeRule.onNode(hasClickAction() and hasText(label, substring = false))

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)
}
