package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.navigation.NavTab
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [BottomNavigationCard]: Robolectric over the real production
 * composable, faked only at its seams — recording lambdas for `onExpandedChange` and `onTabsChange`,
 * which are the card's only observable effect. There is no ViewModel, no capability lookup and no
 * navigation host behind them (`BottomNavigationCard.kt:41-46`), so every edit the user can make has to
 * arrive as the exact list the bar will render, and these tests pin that list, not just "a callback
 * fired".
 *
 * Covered: both header affordances of `CollapsibleSettingsCard` (chevron and title row) requesting the
 * toggled expansion; move-up / move-down each emitting the reordered list with Settings re-pinned last,
 * and the same two buttons disabled — and inert to a real tap — at the ends of the list; remove emitting
 * the list minus that shortcut; the guarded paths, i.e. no remove affordance at all once one shortcut is
 * left, and at the five-tab ceiling the chips being disabled, the caption swapped to "Remove a tab to
 * add another", and a tap on a disabled chip emitting nothing; that rows follow the persisted order; and
 * that a Settings entry appearing anywhere in the input still ends up pinned last.
 *
 * Every tap goes through `performClick()` after `performScrollTo()`, never
 * `performSemanticsAction(OnClick)`: the card is taller than the Robolectric window, and an injected tap
 * on a node outside it no-ops silently (finding `robolectric-verticalscroll-scroll-execution.md`), which
 * would turn the guarded-path tests into tautologies — a disabled control that was never reached looks
 * exactly like a disabled control that was. The same finding is why the inert-tap tests cannot use the
 * semantics action either: `OnClick` fires even on a disabled Material button (finding
 * `semantics-onclick-fires-on-disabled-m3-button.md`), so only real input proves the guard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BottomNavigationCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every emitted tab list and expansion request, in order. */
    private class Recorder {
        val tabEdits = mutableListOf<List<NavTab>>()
        val expansionRequests = mutableListOf<Boolean>()
    }

    // ========== Expansion (delegated to CollapsibleSettingsCard) ==========

    @Test
    fun expandedCard_collapseChevronRequestsCollapse() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, recorder = recorder)

        composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
    }

    @Test
    fun collapsedCard_expandChevronRequestsExpansion() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, isExpanded = false, recorder = recorder)

        composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_expand))
            .performClick()

        assertEquals(listOf(true), recorder.expansionRequests)
    }

    /** The whole header row is clickable in `CollapsibleSettingsCard:85-91`, not only the chevron. */
    @Test
    fun collapsedCard_headerRowClickRequestsExpansion() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, isExpanded = false, recorder = recorder)

        composeRule
            .onNode(hasClickAction() and hasText(resText(R.string.settings_bnav_title), substring = false))
            .performClick()

        assertEquals(listOf(true), recorder.expansionRequests)
    }

    // ========== Reordering ==========

    @Test
    fun secondRowMoveUp_emitsShortcutsWithThatRowAheadOfItsPredecessor() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, recorder = recorder)

        moveUp(NavTab.CONTACTS).performScrollTo().performClick()

        assertEquals(
            listOf(listOf(NavTab.CONTACTS, NavTab.CHATS, NavTab.MAP, NavTab.SETTINGS)),
            recorder.tabEdits,
        )
    }

    @Test
    fun firstRowMoveDown_emitsShortcutsWithThatRowBehindItsSuccessor() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, recorder = recorder)

        moveDown(NavTab.CHATS).performScrollTo().performClick()

        assertEquals(
            listOf(listOf(NavTab.CONTACTS, NavTab.CHATS, NavTab.MAP, NavTab.SETTINGS)),
            recorder.tabEdits,
        )
    }

    @Test
    fun middleRowMoveUp_emitsShortcutsShiftedWithinTheRowOrder() {
        val recorder = Recorder()
        renderCard(tabs = listOf(NavTab.CHATS, NavTab.CONTACTS, NavTab.MAP, NavTab.NOMADNET, NavTab.SETTINGS), recorder = recorder)

        moveUp(NavTab.MAP).performScrollTo().performClick()

        assertEquals(
            listOf(listOf(NavTab.CHATS, NavTab.MAP, NavTab.CONTACTS, NavTab.NOMADNET, NavTab.SETTINGS)),
            recorder.tabEdits,
        )
    }

    /** The first row has nothing above it: its button renders disabled and a real tap emits nothing. */
    @Test
    fun firstRowMoveUp_isDisabledAndTapEmitsNothing() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, recorder = recorder)

        val button = moveUp(NavTab.CHATS)
        button.assertIsDisplayed().assertIsNotEnabled()
        button.performScrollTo().performClick()

        assertEquals(emptyList<List<NavTab>>(), recorder.tabEdits)
    }

    /** The last shortcut has nothing below it, for the same reason. */
    @Test
    fun lastRowMoveDown_isDisabledAndTapEmitsNothing() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, recorder = recorder)

        val button = moveDown(NavTab.MAP)
        button.assertIsDisplayed().assertIsNotEnabled()
        button.performScrollTo().performClick()

        assertEquals(emptyList<List<NavTab>>(), recorder.tabEdits)
    }

    // ========== Removing ==========

    @Test
    fun removeButton_emitsShortcutsWithoutThatRowAndWithSettingsPinnedLast() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, recorder = recorder)

        remove(NavTab.CONTACTS).performScrollTo().performClick()

        assertEquals(listOf(listOf(NavTab.CHATS, NavTab.MAP, NavTab.SETTINGS)), recorder.tabEdits)
    }

    /**
     * The card keeps one shortcut besides the pinned Settings row, so at one shortcut the remove button
     * is not merely disabled — it is not composed. Asserting absence (rather than `assertIsNotEnabled`)
     * is what pins that this guard is the card's, not a Material state.
     */
    @Test
    fun singleShortcut_removesTheRemoveAffordanceEntirely() {
        val recorder = Recorder()
        renderCard(tabs = listOf(NavTab.CHATS, NavTab.SETTINGS), recorder = recorder)

        composeRule.onNodeWithText(tabLabel(NavTab.CHATS), substring = false).assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(removeLabel(NavTab.CHATS))
            .assertDoesNotExist()

        assertEquals(emptyList<List<NavTab>>(), recorder.tabEdits)
    }

    /** The pinned row never gets a remove button, and its reorder buttons render inert. */
    @Test
    fun pinnedSettingsRow_offersLockInsteadOfRemovalAndInertReorderButtons() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, recorder = recorder)

        composeRule.onNodeWithContentDescription(resText(R.string.settings_bnav_pinned))
            .performScrollTo()
            .assertIsDisplayed()
        moveUp(NavTab.SETTINGS).assertIsNotEnabled()
        moveDown(NavTab.SETTINGS).assertIsNotEnabled()
        composeRule
            .onNodeWithContentDescription(removeLabel(NavTab.SETTINGS))
            .assertDoesNotExist()

        assertEquals(emptyList<List<NavTab>>(), recorder.tabEdits)
    }

    // ========== Adding ==========

    @Test
    fun availableChip_emitsShortcutsWithTheNewRowBeforePinnedSettings() {
        val recorder = Recorder()
        renderCard(tabs = NavTab.DEFAULT, recorder = recorder)

        chip(NavTab.VOICE).performScrollTo().performClick()

        assertEquals(
            listOf(listOf(NavTab.CHATS, NavTab.CONTACTS, NavTab.MAP, NavTab.VOICE, NavTab.SETTINGS)),
            recorder.tabEdits,
        )
    }

    /**
     * At `NavTab.MAX_TABS` the chip section stays visible — the user needs to see what else exists — but
     * disabled and under the advice caption. The tap on a disabled chip must emit nothing: emitting
     * `MAX_TABS + 1` entries here would hand the bar an over-long list that `NavTab.sanitize` then
     * truncates, silently dropping the user's own last shortcut.
     */
    @Test
    fun atTabCapacity_swapsCaptionAndDisablesChipsWithoutFiringOnTap() {
        val recorder = Recorder()
        renderCard(
            tabs = listOf(NavTab.CHATS, NavTab.VOICE, NavTab.ANNOUNCES, NavTab.CONTACTS, NavTab.SETTINGS),
            recorder = recorder,
        )

        composeRule.onNodeWithText(resText(R.string.settings_bnav_remove_to_add), substring = false)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.settings_bnav_add_shortcut), substring = false)
            .assertDoesNotExist()

        val chip = chip(NavTab.MAP)
        chip.assertIsNotEnabled()
        chip.performScrollTo().performClick()

        assertEquals(emptyList<List<NavTab>>(), recorder.tabEdits)
    }

    // ========== Which rows, in which order ==========

    @Test
    fun tabRows_renderInThePersistedOrderNotTheEnumOrder() {
        renderCard(tabs = listOf(NavTab.MAP, NavTab.NOMADNET, NavTab.CHATS, NavTab.SETTINGS))

        assertOrderedTopToBottom(NavTab.MAP, NavTab.NOMADNET, NavTab.CHATS, NavTab.SETTINGS)
    }

    /**
     * The card filters Settings out of the editable rows and re-appends it, so a list that arrived with
     * the pinned tab first still renders it last — and every move/remove/add emission re-pins it, which
     * is what keeps the bar from ending up without a configuration tab.
     */
    @Test
    fun settingsShortcutListedFirst_stillRendersPinnedLast() {
        renderCard(tabs = listOf(NavTab.SETTINGS, NavTab.CHATS, NavTab.MAP))

        assertOrderedTopToBottom(NavTab.CHATS, NavTab.MAP, NavTab.SETTINGS)
    }

    // ========== Rig ==========

    /**
     * The card inside the scrolling column `SettingsScreen` hosts its cards in
     * (`SettingsScreen.kt:329-331`: the scroll modifier outermost, the 16 dp padding inside it), so the
     * card gets the width the user gets and lower rows can be scrolled to before being tapped.
     */
    private fun renderCard(
        tabs: List<NavTab>,
        isExpanded: Boolean = true,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    BottomNavigationCard(
                        isExpanded = isExpanded,
                        onExpandedChange = { recorder.expansionRequests += it },
                        tabs = tabs,
                        onTabsChange = { recorder.tabEdits += it },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun moveUp(tab: NavTab): SemanticsNodeInteraction =
        composeRule.onNodeWithContentDescription(resText(R.string.settings_bnav_move_up, tabLabel(tab)))

    private fun moveDown(tab: NavTab): SemanticsNodeInteraction =
        composeRule.onNodeWithContentDescription(resText(R.string.settings_bnav_move_down, tabLabel(tab)))

    private fun remove(tab: NavTab): SemanticsNodeInteraction =
        composeRule.onNodeWithContentDescription(removeLabel(tab))

    private fun removeLabel(tab: NavTab): String = resText(R.string.settings_bnav_remove, tabLabel(tab))

    /**
     * An add-chip: the clickable node carrying the shortcut's label. Not
     * `onNodeWithText(label)` alone — that also matches the plain label of a row when the shortcut is
     * already in the bar, and that node has no click action to drive.
     */
    private fun chip(tab: NavTab): SemanticsNodeInteraction =
        composeRule.onNode(hasClickAction() and hasText(tabLabel(tab), substring = false))

    /**
     * The row labels [tabs] in vertical order. Read from the merged tree by exact text, so a row that
     * moved is reported at its new position rather than in emission order, and asserted to be the only
     * node with that label — a chip or a second row with the same label would make this locator (and any
     * of the taps above) ambiguous.
     */
    private fun assertOrderedTopToBottom(vararg tabs: NavTab) {
        val tops =
            tabs.map { tab ->
                val label = tabLabel(tab)
                val matches = composeRule.onAllNodes(hasText(label, substring = false))
                val count = matches.fetchSemanticsNodes().size
                assertTrue(
                    "expected exactly one node labelled '$label' to order, found $count: the ordering " +
                        "claim below would then compare the wrong two nodes",
                    count == 1,
                )
                label to matches[0].fetchSemanticsNode("row '$label'").boundsInRoot.top
            }
        val outOfOrder = tops.windowed(2).filter { (upper, lower) -> upper.second >= lower.second }
        assertTrue(
            "rows are not top-to-bottom ${tops.map { it.first }}; measured tops were " +
                "${tops.joinToString { (label, top) -> "$label=$top" }}",
            outOfOrder.isEmpty(),
        )
    }

    private fun tabLabel(tab: NavTab): String = resText(tab.labelRes)

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)
}
