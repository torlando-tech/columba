package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.ReactionUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ReactionDisplayRow], mounted alone rather than under a
 * bubble in `MessagingScreen` (issue 161, `plan-harness.md` §1).
 *
 * `ReactionComponentsTest` pins which reaction texts and counts appear. Placement — the thing this
 * composable exists for, since a chip that drifts to the wrong side of the thread reads as someone
 * else's emoji on someone else's bubble — was never measured, nor that the row keeps the caller's
 * chip order, nor that each chip carries its own count rather than the row's total.
 *
 * The own-reaction highlight (`myIdentityHash` → `surfaceVariant`) is color-only: no semantics node
 * exposes it, so pinning it would need a screenshot dependency (plan §1 Phase 3, gated). That gap
 * is stated here rather than papered over with a mock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReactionDisplayRowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun reactionsUnderASentMessageSitAgainstTheTrailingEdge() {
        mount(reactions = listOf(reaction(THUMB, "me")), isFromMe = true)

        val gaps = edgeGaps(THUMB)

        assertTrue(
            "a sent message's reactions must hug the trailing edge: gap-to-trailing=${gaps.trailing} of a " +
                "${gaps.width} px row (gap-to-leading=${gaps.leading})",
            gaps.trailing < gaps.width * EDGE_FRACTION,
        )
        assertTrue(
            "and must be nowhere near the leading edge: gap-to-leading=${gaps.leading} of ${gaps.width}",
            gaps.leading > gaps.width / 2f,
        )
    }

    @Test
    fun reactionsUnderAReceivedMessageSitAgainstTheLeadingEdge() {
        mount(reactions = listOf(reaction(THUMB, "peer")), isFromMe = false)

        val gaps = edgeGaps(THUMB)

        assertTrue(
            "a received message's reactions must hug the leading edge: gap-to-leading=${gaps.leading} of a " +
                "${gaps.width} px row (gap-to-trailing=${gaps.trailing})",
            gaps.leading < gaps.width * EDGE_FRACTION,
        )
        assertTrue(
            "and must be nowhere near the trailing edge: gap-to-trailing=${gaps.trailing} of ${gaps.width}",
            gaps.trailing > gaps.width / 2f,
        )
    }

    @Test
    fun chipsKeepTheOrderOfTheReactionList() {
        mount(reactions = listOf(reaction(THUMB, "a"), reaction(FIRE, "a"), reaction(HEART, "a")), isFromMe = false)

        val emojis = listOf(THUMB, FIRE, HEART)
        val lefts = emojis.map { emoji -> composeRule.onNodeWithText(emoji).fetchSemanticsNode().boundsInRoot.left }
        for (i in 1 until lefts.size) {
            assertTrue(
                "${emojis[i]} starts at x=${lefts[i]}, left of ${emojis[i - 1]} at x=${lefts[i - 1]}: the chips " +
                    "are not drawn in the caller's order",
                lefts[i] > lefts[i - 1],
            )
        }
    }

    @Test
    fun eachChipShowsItsOwnSenderCount() {
        mount(
            reactions =
                listOf(
                    reaction(THUMB, "a", "b", "c"),
                    reaction(FIRE, "a", "b"),
                ),
            isFromMe = false,
        )

        // Bounds, not mere presence: the `3` must be drawn inside the chip that opens with 👍 and ends
        // before 🔥, so handing one reaction another's count fails instead of merely being visible.
        val thumb = composeRule.onNodeWithText(THUMB).fetchSemanticsNode().boundsInRoot
        val fire = composeRule.onNodeWithText(FIRE).fetchSemanticsNode().boundsInRoot
        val thumbCount = composeRule.onNodeWithText("3").fetchSemanticsNode().boundsInRoot
        val fireCount = composeRule.onNodeWithText("2").fetchSemanticsNode().boundsInRoot

        assertTrue(
            "the count 3 must be drawn inside 👍's chip: 3 spans x=${thumbCount.left}..${thumbCount.right} while " +
                "👍 starts at x=${thumb.left} and 🔥 starts at x=${fire.left}",
            thumbCount.left > thumb.left && thumbCount.right <= fire.left,
        )
        assertTrue(
            "the count 2 must be drawn inside 🔥's chip, not beside 👍: 2 at x=${fireCount.left}, 🔥 starts at " +
                "x=${fire.left}, 👍's count ends at x=${thumbCount.right}",
            fireCount.left > fire.left && fireCount.right > thumbCount.right,
        )
    }

    @Test
    fun singleSenderChip_showsNoNumberNextToItsCountedNeighbour() {
        mount(reactions = listOf(reaction(THUMB, "a"), reaction(FIRE, "a", "b")), isFromMe = false)

        composeRule.onNodeWithText("2").assertIsDisplayed()
        assertEquals(
            "a reaction with one sender is the emoji alone, even when a neighbour is counted",
            0,
            composeRule.onAllNodesWithText("1").fetchSemanticsNodes().size,
        )
    }

    /**
     * Distances in px from a chip's edges to the row's edges. Read off the chip's text node, which
     * sits inside the chip's horizontal padding, so "hugs the edge" is asserted as a fraction of the
     * row's width instead of an exact match on a padding value.
     */
    private fun edgeGaps(emoji: String): EdgeGaps {
        val root = composeRule.onNode(isRoot()).fetchSemanticsNode().boundsInRoot
        val chip = composeRule.onNodeWithText(emoji).fetchSemanticsNode().boundsInRoot
        return EdgeGaps(leading = chip.left - root.left, trailing = root.right - chip.right, width = root.width)
    }

    private data class EdgeGaps(
        val leading: Float,
        val trailing: Float,
        val width: Float,
    )

    private fun reaction(
        emoji: String,
        vararg senderHashes: String,
    ) = ReactionUi(emoji = emoji, senderHashes = senderHashes.toList())

    private fun mount(
        reactions: List<ReactionUi>,
        isFromMe: Boolean,
    ) {
        composeRule.setContent {
            MaterialTheme {
                ReactionDisplayRow(
                    reactions = reactions,
                    isFromMe = isFromMe,
                    myIdentityHash = null,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val THUMB = "\uD83D\uDC4D"
        const val FIRE = "\uD83D\uDD25"
        const val HEART = "\u2764\uFE0F"

        /** How close to one edge counts as hugging it; the chip's own padding is far below this. */
        const val EDGE_FRACTION = 0.15f
    }
}
