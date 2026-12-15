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
 * Layer B (interaction contract) for [DataMigrationCard]: Robolectric over the real production
 * composable, faked only at its seams — recorders for `onExpandedChange` and `onNavigateToMigration`,
 * which are the card's only observable effect (`DataMigrationCard.kt:21-25`: no ViewModel, no capability
 * lookup, no navigation host behind them). So each test pins the exact argument the Settings screen will
 * persist and the exact route the tap must open, not merely that a callback fired.
 *
 * Covered: both header affordances of `CollapsibleSettingsCard` — the chevron (`CollapsibleSettingsCard
 * .kt:115-131`) and the title row (`:85-91`) — each requesting the *toggled* expansion, from both
 * directions; the full-width action firing `onNavigateToMigration` exactly once and touching no other
 * seam; that a tap on the description text fires neither, so the body is not accidentally inside the
 * header's hit box; and the card's guarded path — collapsed, its body is not composed at all, so the
 * migration route is unreachable rather than merely hidden.
 *
 * Every tap is a real `performClick()` on a node first asserted displayed. The card is short, so in this
 * rig both affordances sit inside the window without scrolling, and `assertIsDisplayed()` is what makes
 * that a precondition instead of an assumption: an affordance pushed out of frame would fail here rather
 * than no-op the way an injected tap on an off-window node does (finding
 * `robolectric-verticalscroll-scroll-execution.md`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DataMigrationCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every expansion request in order, and how often the migration route was opened. */
    private class Recorder {
        val expansionRequests = mutableListOf<Boolean>()
        var navigateCalls = 0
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

    // ========== Migration action ==========

    /**
     * The card's only route: one tap opens the migration screen once. The empty expansion list is part
     * of the claim — the action sits inside the card body, and a body wired into the header's hit box
     * would collapse the card while navigating.
     */
    @Test
    fun expandedCard_migrationActionOpensTheMigrationRouteOnceAndTouchesNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, recorder = recorder)

        migrationAction().assertIsDisplayed().performClick()

        assertEquals(1, recorder.navigateCalls)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    /**
     * The description is a hint, not an affordance: tapping it must open no route and toggle nothing.
     * This is the seam a `:ui` extraction breaks by wrapping the card body in the header's `clickable`.
     */
    @Test
    fun expandedCard_tappingTheDescriptionFiresNeitherCallback() {
        val recorder = Recorder()
        renderCard(isExpanded = true, recorder = recorder)

        composeRule
            .onNodeWithText(resText(R.string.settings_migration_description), substring = false)
            .assertIsDisplayed()
            .performClick()

        assertEquals(0, recorder.navigateCalls)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    // ========== Guarded path: collapsed ==========

    /**
     * Collapsed, the body lives in an `AnimatedVisibility` that is not composed
     * (`CollapsibleSettingsCard.kt:136-145`), so the migration route is absent from the tree rather than
     * hidden behind it. Absence — not `assertIsNotDisplayed` — is what pins that the guard is the card's
     * own expansion state and not a paint-time clip an extraction could drop.
     */
    @Test
    fun collapsedCard_doesNotComposeTheMigrationActionAtAll() {
        val recorder = Recorder()
        renderCard(isExpanded = false, recorder = recorder)

        composeRule.onNodeWithText(resText(R.string.settings_migration_title), substring = false).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.settings_migration_description), substring = false)
            .assertDoesNotExist()
        composeRule
            .onNode(hasClickAction() and hasText(resText(R.string.settings_migration_export_import), substring = false))
            .assertDoesNotExist()

        assertEquals(0, recorder.navigateCalls)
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
                    DataMigrationCard(
                        isExpanded = isExpanded,
                        onExpandedChange = { recorder.expansionRequests += it },
                        onNavigateToMigration = { recorder.navigateCalls++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun headerRow() = clickableRowWith(resText(R.string.settings_migration_title))

    /** The card's route affordance: the clickable node labelled "Export / Import Data". */
    private fun migrationAction() = clickableRowWith(resText(R.string.settings_migration_export_import))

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
