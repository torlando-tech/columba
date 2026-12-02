package network.columba.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowUi
import network.columba.app.ui.model.ThreadSheetUiState
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [ThreadSheet] (issue 097).
 *
 * The sheet is a full-height management surface with four things that must stay inside the
 * window whatever the font scale or the screen shape: the header's close and `+ New` actions,
 * the search field, and the two pinned section footers — the list between them carries
 * `weight(1f)`, so it gives up height instead of pushing the pinned chrome off screen. The
 * last thread must also be reachable by scrolling the list, which is the sheet's only real
 * escape hatch for content that does not fit.
 *
 * `ModalBottomSheet` hosts its content in a window of its own, so [assertWithinWindow]
 * resolves the frame as that window's root (no [withWindowHeightDp] frame is an ancestor of
 * sheet content); the short-device shape of the landscape variant comes from its `@Config`
 * qualifier, per the helper's Robolectric caveat.
 *
 * The runners live in `ThreadSheetFontScaleTest` / `ThreadSheetLandscapeTest` — one class per
 * file so CI's filename-based test-shard discovery selects them.
 */
abstract class ThreadSheetReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The sheet with enough active rows that the list genuinely overflows the window. */
    @Composable
    protected fun ReachableThreadSheet() {
        ThreadSheet(
            state = reachableState(),
            onDismiss = {},
            onThreadClick = {},
            onMainClick = {},
            onCreateThread = {},
            onRename = { _, _ -> },
            onMarkRead = {},
            onArchive = {},
            onUnarchive = {},
            onReopenThread = {},
            onDelete = {},
        )
    }

    protected fun assertSheetReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription("Close threads"))
        assertWithinWindow(composeRule.onNodeWithContentDescription("+ New"))
        assertWithinWindow(composeRule.onNode(hasSetTextAction()))

        // The pinned footers are the sheet's only way to dormant/archived threads.
        assertWithinWindow(composeRule.onNodeWithText("Dormant"))
        assertWithinWindow(composeRule.onNodeWithText("Archived"))

        // LazyColumn composes only what its viewport shows, so the scroll request goes to
        // the list by index; asking the row itself would pass vacuously when it is absent.
        composeRule.onNode(hasScrollAction()).performScrollToIndex(LAST_ROW_INDEX)

        composeRule.onNodeWithText(LAST_THREAD_TITLE).assertExists()
        assertWithinWindow(composeRule.onNodeWithText(LAST_THREAD_TITLE))
    }

    private fun reachableState(): ThreadSheetUiState =
        ThreadSheetUiState(
            active = (1..ROW_COUNT).map { index -> row("0$index", "Thread $index", preview = "preview $index") },
            dormant = listOf(row("21", "Aleph mesh", preview = "partial demo page loads now")),
            archived = listOf(row("22", "Archived work", preview = "old notes")),
            main = ThreadMainRowUi(preview = "hello", timestamp = NOW),
            currentThreadIdHex = "01",
        )

    private fun row(
        hex: String,
        title: String,
        preview: String,
    ) = ThreadRowUi(
        threadIdHex = hex,
        title = title,
        autoTitle = null,
        preview = preview,
        timestamp = NOW,
        unreadCount = 0,
    )

    companion object {
        /** Fixed instant: keeps `relativeThreadTime` out of the reachability assertions. */
        private const val NOW = 1_764_601_200_000L

        const val ROW_COUNT = 8

        const val LAST_THREAD_TITLE = "Thread $ROW_COUNT"

        /** Items before the active rows: the pinned Main row and the `Active` section header. */
        const val LAST_ROW_INDEX = ROW_COUNT + 1
    }
}
