package network.columba.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of the thread-sheet rows (issue 098).
 *
 * The rows are rendered the way the sheet renders them — a `weight(1f)` [LazyColumn] with the
 * pinned section footer below it — because reachability is a property of that stack: the list
 * gets the height the footer does not, and a row that grows past the frame at large font loses
 * its `⋮` to the fold. Measuring rows inside an unconstrained column would prove nothing.
 *
 * Reachability contract, in the order the assertions run:
 * 1. the first row's `⋮` (the row's primary action) sits inside the window without scrolling;
 * 2. the last row can be scrolled to, is displayed, and ends inside the list's own bottom edge
 *    instead of being clipped by it — and the list is first proven to be *at its end*, otherwise
 *    "inside the list" would just mean "not scrolled yet";
 * 3. both pinned section footers — Dormant then Archived, in the order the sheet stacks them —
 *    are fully inside the window, measured from the rig's bottom edge. [assertWithinWindow]
 *    accepts any overlap, which a half-pushed-off footer passes, so the containment bound is
 *    asserted explicitly here.
 *
 * The runners live in `ThreadSheetRowsFontScaleTest` / `ThreadSheetRowsLandscapeTest` — one
 * class per file, so CI's filename-based shard discovery selects them.
 */
abstract class ThreadSheetRowsReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * The sheet's list-plus-footer stack, filled with [ROW_COUNT] thread rows, optionally
     * rendered at [fontScale] (layer C's large-font variant) inside the same short window.
     */
    protected fun setRowStack(fontScale: Float? = null) {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(WINDOW_HEIGHT_DP) {
                    if (fontScale == null) {
                        RowStack()
                    } else {
                        WithFontScale(fontScale) { RowStack() }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun RowStack() {
        Column(modifier = Modifier.fillMaxSize().testTag(RIG_ROOT_TAG)) {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(rowFixtures, key = { it.threadIdHex }) { row ->
                    ThreadSheetRow(
                        row = row,
                        isCurrent = row.threadIdHex == "01",
                        selectionMode = false,
                        checked = false,
                        archived = false,
                        archiveLabel = rigText(R.string.thread_action_archive),
                        archiveIcon = ThreadArchiveIcon,
                        menuActions = fixtureThreadMenu(row.unreadCount > 0),
                        onOpen = {},
                        onToggleSelection = {},
                        onArchiveSwipe = {},
                    )
                }
            }
            ThreadSectionFooterRow(
                title = dormantFooterTitle,
                count = DORMANT_COUNT,
                expanded = false,
                onClick = {},
            )
            ThreadSectionFooterRow(
                title = footerTitle,
                count = ARCHIVED_COUNT,
                expanded = false,
                onClick = {},
            )
        }
    }

    /** Every visible row's `⋮` is its primary action; the first one must need no scrolling. */
    protected fun assertFirstRowActionIsReachable() {
        assertWithinWindow(composeRule.onAllNodesWithContentDescription(menuLabel)[0])
        assertWithinWindow(composeRule.onNodeWithText(firstTitle))
    }

    /** The last row, and the pinned footer under the list, must survive a scroll to the end. */
    protected fun assertLastRowAndFooterAreReachable() {
        composeRule.onNode(hasScrollAction()).performScrollToIndex(ROW_COUNT - 1)
        composeRule.waitForIdle()

        assertListScrolledToEnd()

        val lastRow = composeRule.onNodeWithText(lastTitle)
        lastRow.assertIsDisplayed()
        assertWithinWindow(lastRow)
        assertWithinWindow(composeRule.onAllNodesWithContentDescription(menuLabel).onLast())

        val list = composeRule.onNode(hasScrollAction()).fetchSemanticsNode()
        val lastRowNode = composeRule.onNodeWithText(lastTitle).fetchSemanticsNode()
        val lastRowBottom = lastRowNode.boundsInRoot.bottom
        assertTrue(
            "the last thread row ends at y=$lastRowBottom, below the list's own bottom edge at " +
                "y=${list.boundsInRoot.bottom}: a row taller than the frame has its unread badge " +
                "and menu button clipped away by the list",
            lastRowBottom <= list.boundsInRoot.bottom + TOLERANCE_PX,
        )

        val rigNode = composeRule.onNodeWithTag(RIG_ROOT_TAG).fetchSemanticsNode()
        val rigBottom = rigNode.boundsInRoot.bottom
        for (title in listOf(dormantFooterTitle, footerTitle)) {
            assertFooterAboveWindowBottom(title, rigBottom)
        }
    }

    /** A pinned footer is reachable only if its whole box is inside the window. */
    private fun assertFooterAboveWindowBottom(
        title: String,
        rigBottom: Float,
    ) {
        val footer = composeRule.onNodeWithText(title).fetchSemanticsNode()
        assertTrue(
            "the pinned $title footer spans y=${footer.boundsInRoot.top}..${footer.boundsInRoot.bottom}, " +
                "past the window's bottom edge at y=$rigBottom: its toggle is off-screen",
            footer.boundsInRoot.bottom <= rigBottom + TOLERANCE_PX,
        )
    }

    /** Guards the measurement above: the scroll really did reach the list's end. */
    private fun assertListScrolledToEnd() {
        val range =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.]+), maxValue=([0-9.]+)""")
                .find(composeRule.onNode(hasScrollAction()).snapshotTree())
                ?: throw AssertionError("the thread row list publishes no scroll range")
        val value = range.groupValues[1].toFloat()
        val maxValue = range.groupValues[2].toFloat()
        assertTrue(
            "the thread row list is not scrolled to its end (ScrollAxisRange value=$value " +
                "maxValue=$maxValue), so the containment check below measures nothing",
            value >= maxValue - 1f,
        )
    }

    protected companion object {
        /** Tag of the rig's own column: the node whose bottom edge stands in for the window's. */
        const val RIG_ROOT_TAG = "thread-sheet-rows-rig"

        const val WINDOW_HEIGHT_DP = 320

        /** Rows enough that the stack overflows a 320dp frame at large font. */
        const val ROW_COUNT = 6

        const val ARCHIVED_COUNT = 12

        /** The Dormant section's pinned footer: the sheet pins it above the Archived one. */
        const val DORMANT_COUNT = 3

        val dormantFooterTitle: String get() = rigText(R.string.thread_sheet_section_dormant)

        /** Sub-pixel slack for bounds read out of separate semantics fetches. */
        const val TOLERANCE_PX = 1f

        val menuLabel: String get() = rigText(R.string.thread_more_actions)

        val footerTitle: String get() = rigText(R.string.thread_sheet_section_archived)

        val rowFixtures by lazy {
            (1..ROW_COUNT).map { index ->
                fixtureThreadRow(
                    threadIdHex = "0$index",
                    title = "Thread $index",
                    preview = "preview of thread $index",
                    unreadCount = if (index % 2 == 0) index else 0,
                )
            }
        }

        val firstTitle: String get() = rowFixtures.first().displayTitle.orEmpty()

        val lastTitle: String get() = rowFixtures.last().displayTitle.orEmpty()
    }
}
