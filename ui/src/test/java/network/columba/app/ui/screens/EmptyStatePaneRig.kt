// MIGRATED-COPY of app/src/test/java/network/columba/app/ui/screens/EmptyStatePaneRig.kt; dedupe in cleanup wave
package network.columba.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.math.abs

/**
 * Tag of the Box the panes under test are mounted into; its bounds are the rectangle the centring
 * assertions measure against, in the same coordinate space as the text bounds.
 */
private const val PANE_TAG = "empty-state-harness-pane"

/**
 * Shared measurement rig for the Layer-B tests of the app's empty-state and loading-state panes
 * (issue 167, `plan-harness.md` §1).
 *
 * Those panes share a shape — a decorative icon plus one or two text lines in a centred `Column`,
 * addressed only through a `Modifier` — so seven tests would otherwise paste the same five
 * measurements seven times. They live here; each `<Name>Test.kt` keeps only what is specific to
 * its own pane: which copy it must show, how its lines are sized relative to each other, and
 * which sibling state it must never be mistaken for.
 *
 * The file deliberately does not end in `Test.kt` (`plan-harness.md` §0.11): CI derives shard
 * membership from those filenames, and a rig has no test methods to run.
 */
internal class EmptyStatePaneRig(
    private val composeRule: ComposeContentTestRule,
) {
    /** The rectangle the pane was mounted into. */
    fun paneBounds(): Rect = composeRule.onNodeWithTag(PANE_TAG).fetchSemanticsNode("the mounted pane").boundsInRoot

    /** The bounds of the single node rendering [text]. */
    fun boundsOf(text: String): Rect = composeRule.onNodeWithText(text, substring = false).fetchSemanticsNode("bounds of `$text`").boundsInRoot

    /** Rendered height of [text] — the observable consequence of its typography style. */
    fun heightOf(text: String): Float = boundsOf(text).height

    /** Every node in the composition that carries text. */
    fun textNodes(): List<SemanticsNode> = composeRule.onAllNodes(carriesText).fetchSemanticsNodes()

    /**
     * [texts] are the whole pane: each renders exactly once and is displayed, and the composition
     * carries no other text node. Catches dropped copy, duplicated copy, and copy borrowed from a
     * sibling state — none of which a "both lines are visible" check can tell apart.
     */
    fun assertShowsExactly(vararg texts: String) {
        texts.forEach { text ->
            composeRule.onNodeWithText(text, substring = false).assertIsDisplayed()
            composeRule.onAllNodesWithText(text, substring = false).assertCountEquals(1)
        }
        val census = textNodes()
        assertEquals(
            "the pane says nothing beyond its ${texts.size} text line(s), found: " +
                census.joinToString(" | ") { node -> node.textOf() },
            texts.size,
            census.size,
        )
    }

    /** [text] renders nowhere — this pane is not the sibling state that shows it. */
    fun assertDoesNotShow(text: String) {
        composeRule.onNodeWithText(text, substring = false).assertDoesNotExist()
    }

    /** Nothing to tap or type into: an empty-state message is a statement, not a control. */
    fun assertNothingToInteractWith() {
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
        composeRule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    fun assertNoSpinner() {
        composeRule.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertCountEquals(0)
    }

    /** Bounds of the one indeterminate spinner this pane renders. */
    fun spinnerBounds(): Rect {
        val spinner = composeRule.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))[0]
        return spinner.fetchSemanticsNode("the indeterminate spinner").boundsInRoot
    }

    /** Exactly one indeterminate spinner: the pane is waiting, and shows it honestly. */
    fun assertShowsOneIndeterminateSpinner() {
        composeRule.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertCountEquals(1)
    }

    /** The panes' icon is decorative: no node may announce anything beyond the visible copy. */
    fun assertNothingAnnouncedBeyondTheCopy() {
        composeRule.onAllNodes(carriesContentDescription).assertCountEquals(0)
    }

    /**
     * The rendered block — from [blockTop] to [blockBottom] — sits in the middle of [reference]
     * instead of hugging one edge, and each of [centeredTexts] shares [reference]'s horizontal centre.
     *
     * [blockTop] is the top of the topmost element a test can observe, i.e. the headline: these panes
     * put a decoration-only `Icon` (no semantics, so no bounds) above it, whose 64/96 dp plus its
     * spacer therefore counts toward the top gap. That is what makes the check sensitive in both
     * directions — switching the pane's `Arrangement.Center` to `Top`, or a caller that stops handing
     * it a filled rectangle, strands the copy against an edge and fails this.
     */
    fun assertCopyIsCentredIn(
        reference: Rect,
        blockTop: Float,
        blockBottom: Float,
        vararg centeredTexts: String,
    ) {
        val topGap = blockTop - reference.top
        val bottomGap = reference.bottom - blockBottom
        val minGap = MIN_EDGE_GAP * reference.height
        assertTrue(
            "the block starts $topGap px below the top of a ${reference.height} px rectangle; " +
                "centring requires more than $minGap px",
            topGap > minGap,
        )
        assertTrue(
            "the block ends $bottomGap px above the bottom of a ${reference.height} px rectangle; " +
                "centring requires more than $minGap px",
            bottomGap > minGap,
        )
        centeredTexts.forEach { text ->
            val drift = abs(boundsOf(text).center.x - reference.center.x) / reference.width
            assertTrue("`$text` drifts $drift of the rectangle width from its horizontal centre", drift <= MAX_HORIZONTAL_DRIFT)
        }
    }

    private fun SemanticsNode.textOf(): String = config[SemanticsProperties.Text].joinToString("|") { it.text }

    private val carriesText = SemanticsMatcher("node carries text") { node -> node.config.contains(SemanticsProperties.Text) }

    private val carriesContentDescription =
        SemanticsMatcher("node carries a contentDescription") { node -> node.config.contains(SemanticsProperties.ContentDescription) }

    private companion object {
        /**
         * A centred block leaves at least this fraction of the rectangle above and below itself.
         *
         * Measured on the Robolectric host (a 320x414 dp pane) across all seven panes: the tightest real
         * gap is 113 px of 414 (0.27 — the offline-maps pane, below its last line), the loosest 225 px
         * (0.54). Half the tightest case still strands copy that has been switched to a single-edge
         * arrangement against that edge.
         */
        private const val MIN_EDGE_GAP = 0.2f

        /** Fraction of the rectangle width a horizontally centred text may miss the centre by. */
        private const val MAX_HORIZONTAL_DRIFT = 0.03f
    }
}

/**
 * Mounts [content] filling a Box that fills the window and carries the rig's pane tag, so
 * [EmptyStatePaneRig.paneBounds] can name the rectangle the pane was asked to fill.
 */
internal fun ComposeContentTestRule.mountInPane(content: @Composable () -> Unit) {
    setContent {
        Box(modifier = Modifier.fillMaxSize().testTag(PANE_TAG)) { content() }
    }
    waitForIdle()
}
