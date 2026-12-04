package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [SwipeableMessageBubble] (issue 174, `plan-harness.md` §1).
 *
 * The bubble's whole job is a gesture-to-callback mapping, and until now nothing in the suite drove
 * that gesture: `MessagingScreen` mounts the wrapper but no test ever dragged inside it. The mapping
 * has four parts, and all four are pinned here — the threshold (72 dp in production, straddled by
 * the two distances below), the direction (a received bubble opens rightward, a sent one leftward,
 * and the away-from-centre half of the gesture must never fire), the release gating (`onReply`
 * belongs to `onDragEnd`, not to the drag itself), and re-arming (the flags are cleared in
 * `onDragEnd`, so a second swipe on the same bubble is a new reply rather than dead bookkeeping —
 * contrast `findings/swipe-dismissal-rejection-keeps-the-row-at-its-target.md`, where a Material3
 * dismiss state could not be re-armed at all).
 *
 * Everything the wrapper draws behind the bubble — the reply affordance fading in with
 * `swipeProgress`, the bubble's live offset, the haptic tick — is paint or platform feedback with no
 * semantics node, so those are out of reach for this layer (plan §1 Phase 3, gated) and the verdict
 * is read off the callback list. The negative cases would pass vacuously if the drag never reached
 * `detectHorizontalDragGestures` at all, so each of them is paired with a positive control on the
 * same composition.
 *
 * The window is pinned to 720x640 dp at mdpi so that a ±120 dp drag stays inside it at any tested
 * density (`@Config(qualifiers = …)` also fixes density at 1.0, which is what makes the dp→px
 * conversion below exact rather than assumed).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w720dp-h640dp-mdpi", application = Application::class)
class SwipeableMessageBubbleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val replies = mutableListOf<String>()

    /** Straddles production's 72 dp swipe threshold, and stays below the 100 dp clamp ceiling. */
    private val pastThresholdDp = 120f

    private val belowThresholdDp = 30f

    private fun bubble(): SemanticsNodeInteraction = composeRule.onNodeWithText(BUBBLE_BODY)

    private fun mount(isFromMe: Boolean) {
        composeRule.setContent {
            MaterialTheme {
                SwipeableMessageBubble(
                    isFromMe = isFromMe,
                    onReply = { replies += REPLIED },
                ) {
                    Text(
                        text = BUBBLE_BODY,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun replyFiresOnceOnReleaseAfterCrossingTheThresholdAndNeverMidGesture() {
        mount(isFromMe = false)

        bubble().performTouchInput {
            val origin = center
            down(origin)
            injectDrag(origin, pastThresholdDp * density())
            assertEquals(
                "the wrapper fired onReply while the finger was still down — the reply must be " +
                    "gated on the release so a user can abort by pushing back",
                emptyList<String>(),
                replies,
            )
            up()
            //  Not a vacuous negative: this check, six lines later in the same block, proves that a
            //  statement here observes what an injected event's handler has already written. Without it
            //  the empty list above could just mean the block had dispatched nothing yet.
            assertEquals("onReply did not fire on the release injected in this block", listOf(REPLIED), replies)
        }
        composeRule.waitForIdle()

        assertEquals(listOf(REPLIED), replies)
    }

    @Test
    fun swipingASentBubbleLeftwardPastTheThreshold_firesReplyOnceOnRelease() {
        mount(isFromMe = true)

        swipe(bubble(), -pastThresholdDp)

        assertEquals(
            "a sent bubble opens toward the centre, i.e. leftward; the direction test for a " +
                "received bubble cannot catch the two halves being swapped",
            listOf(REPLIED),
            replies,
        )
    }

    @Test
    fun releasingShortOfTheThreshold_firesNoReplyAndTheSameBubbleStillRepliesToAFullSwipe() {
        mount(isFromMe = false)

        swipe(bubble(), belowThresholdDp)
        assertEquals(
            "a $belowThresholdDp dp drag sits below production's 72 dp threshold, so it must be a " +
                "plain scroll and not a reply",
            emptyList<String>(),
            replies,
        )

        swipe(bubble(), pastThresholdDp)
        assertEquals(
            "positive control — the short drag above proves the gesture is wired, and the same " +
                "bubble must still reply to a drag that crosses the threshold",
            listOf(REPLIED),
            replies,
        )
    }

    @Test
    fun draggingAReceivedBubbleAwayFromTheCenter_firesNoReplyAndTheBubbleStillRepliesTheRightWay() {
        mount(isFromMe = false)

        swipe(bubble(), -pastThresholdDp)
        assertEquals(
            "a received bubble is anchored at the start edge; dragging it further out is a scroll, " +
                "not a reply, so the offset clamp on the wrong sign has to keep firing nothing",
            emptyList<String>(),
            replies,
        )

        swipe(bubble(), pastThresholdDp)
        assertEquals(listOf(REPLIED), replies)
    }

    @Test
    fun draggingASentBubbleAwayFromTheCenter_firesNoReplyAndTheBubbleStillRepliesTheRightWay() {
        mount(isFromMe = true)

        swipe(bubble(), pastThresholdDp)
        assertEquals(
            "a sent bubble is anchored at the end edge and only opens leftward",
            emptyList<String>(),
            replies,
        )

        swipe(bubble(), -pastThresholdDp)
        assertEquals(listOf(REPLIED), replies)
    }

    @Test
    fun aSecondFullSwipeOnTheSameBubble_firesReplyAgain() {
        mount(isFromMe = false)

        swipe(bubble(), pastThresholdDp)
        swipe(bubble(), pastThresholdDp)

        assertEquals(
            "the wrapper clears its trigger flags in onDragEnd, which is what lets the next message " +
                "swipe on a list row that survives the reply open the composer again",
            listOf(REPLIED, REPLIED),
            replies,
        )
    }

    @Test
    fun theWrapperRendersItsContentSlotExactlyOnce() {
        mount(isFromMe = false)

        assertEquals(
            "the wrapper exists to add a gesture around someone else's bubble, so composing the " +
                "content twice (or dropping it) is a contract break, not a cosmetic one",
            1,
            composeRule.onAllNodesWithText(BUBBLE_BODY).fetchSemanticsNodes().size,
        )
    }

    /** Injects a horizontal drag of [distanceDp] dp (signed) in six steps, then lets it settle. */
    private fun swipe(
        node: SemanticsNodeInteraction,
        distanceDp: Float,
    ) {
        node.performTouchInput {
            val origin = center
            down(origin)
            injectDrag(origin, distanceDp * density())
            up()
        }
        composeRule.waitForIdle()
    }

    /**
     * Moves in [DRAG_STEPS] steps so the detector sees a stream of movements rather than one jump:
     * `detectHorizontalDragGestures` needs a slop-crossing sequence to enter the drag at all.
     * Callers must already be holding the pointer down.
     */
    private fun androidx.compose.ui.test.TouchInjectionScope.injectDrag(
        origin: Offset,
        distancePx: Float,
    ) {
        repeat(DRAG_STEPS) { index ->
            moveTo(
                origin + Offset(distancePx * (index + 1) / DRAG_STEPS, 0f),
            )
            advanceEventTime(FRAME_MICROS)
        }
    }

    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources
            .displayMetrics
            .density

    private companion object {
        const val BUBBLE_BODY = "Message body under the swipe layer"
        const val REPLIED = "reply"
        const val DRAG_STEPS = 6
        const val FRAME_MICROS = 16_000L
    }
}
