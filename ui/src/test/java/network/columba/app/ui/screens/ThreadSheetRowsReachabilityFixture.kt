package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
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

    /**
     * The last row, and the pinned footer under the list, must survive a scroll to the end — and the row
     * must be at the end of the content, not merely inside the list wherever the reveal happened to stop.
     * The distance from the row's own bottom edge to the end of the content (the part of the list still
     * under it, plus the part the published axis reports as under the viewport) may be nothing at all,
     * because this list has no bottom content padding: containment cannot see a row that grew below the
     * tail, since the list's end moves down with it (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`). A lazy list extrapolates `maxValue`
     * from the items it has measured, so the axis term is the coarse one — at the end of the scroll it
     * reads `0` by construction and the in-band term carries the claim. Both print anyway, because they
     * mean different failures: a big in-band term says content grew under the last row, a big axis term
     * says the reveal never finished.
     */
    protected fun assertLastRowAndFooterAreReachable() {
        composeRule.onNode(hasScrollAction()).performScrollToIndex(ROW_COUNT - 1)
        composeRule.waitForIdle()

        val axis = assertListScrolledToEnd()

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

        val listBottom = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot().bottom
        val rowBottom = composeRule.onNodeWithText(lastTitle).getUnclippedBoundsInRoot().bottom
        val inBandBelow = listBottom - rowBottom
        val hiddenBelow = ((axis.maxValue() - axis.value()) / density()).dp
        assertTrue(
            "at the end of the scroll the last thread row ends at $rowBottom inside a list that stops at " +
                "$listBottom: ${inBandBelow.value}dp of the list and ${hiddenBelow.value}dp of " +
                "still-unscrolled content lie below it (axis ${axis.value()} of ${axis.maxValue()}px), where " +
                "at most $MAX_TAIL_BELOW_LAST_ROW_DP may separate the sheet's last row from the end of its " +
                "content — so a row that grew below the thread list cannot hide inside it",
            inBandBelow + hiddenBelow <= MAX_TAIL_BELOW_LAST_ROW_DP,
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

    /**
     * Guards the measurements around it: the list must overflow its frame — a stack that fits publishes an
     * axis with zero extent, and an at-end claim measured against a foot that is all empty band reddens
     * correct code and passes a hidden row alike (finding
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`, 130 datum) — and the scroll must
     * have reached the end of the extent it does publish. Returns the axis so the tail bound below can
     * account for whatever the reveal left unscrolled.
     */
    private fun assertListScrolledToEnd(): ScrollAxisRange {
        val axis =
            requireNotNull(
                composeRule
                    .onNode(hasScrollAction())
                    .fetchSemanticsNode("thread row list")
                    .config
                    .getOrNull(SemanticsProperties.VerticalScrollAxisRange),
            ) { "the thread row list publishes no VerticalScrollAxisRange, so it has no end to scroll to" }
        assertTrue(
            "the thread row list reports maxValue=${axis.maxValue()} in the ${WINDOW_HEIGHT_DP}dp frame: " +
                "$ROW_COUNT thread rows must overflow it, or the scroll to its end and the tail bound under " +
                "it would be asserting that a list which never scrolled rests at its end",
            axis.maxValue() > TOLERANCE_PX,
        )
        assertTrue(
            "the thread row list is not scrolled to its end (ScrollAxisRange value=${axis.value()} " +
                "maxValue=${axis.maxValue()}), so the containment check below measures nothing",
            axis.value() >= axis.maxValue() - TOLERANCE_PX,
        )
        return axis
    }

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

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

        /**
         * Measured on this rig by a probe run that printed both terms of the tail claim with the bound at
         * `0.dp`: the last row's bottom already rests on the list's own foot — the rig gives the list no
         * bottom content padding and the lazy list clamps `value == maxValue` — so the sum comes out `0` in
         * both runners and the bound at `0.dp` held. It is 4dp rather than nothing: a pixel of rounding at
         * either runner's density, plus slack for a lazy list whose end is extrapolated rather than
         * measured. A row grown under the tail adds tens of dp, not four.
         */
        private val MAX_TAIL_BELOW_LAST_ROW_DP = 4.dp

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
