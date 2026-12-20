package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ScrollableOptionsContainer] (issue 164, `plan-harness.md` §1).
 *
 * This container has no callbacks: its whole job is the geometry it grants the options slotted
 * into it, plus the two scroll-position cues it derives from the caller's [ScrollState] — a top
 * rule once there is content above, a bottom fade while more remains. Both cues are drawn rather
 * than announced, so the observable trace of the top one is the layout it reserves: the moment it
 * appears, the content below it starts one rule lower. Pinning that, pinning that the container
 * hugs content that fits instead of claiming the full height it was capped at, and pinning that
 * the last option is reachable by scrolling is what keeps a `:ui` extraction of the quality dialog
 * honest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScrollableOptionsContainerTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun everyOptionSlottedIntoTheContainerIsRendered() {
        render(rows = ROWS)

        repeat(ROWS) { index -> composeRule.onNodeWithText(rowLabel(index)).assertExists() }
        composeRule.onNodeWithText(rowLabel(ROWS - 1)).assertIsDisplayed()
    }

    @Test
    fun contentThatFitsLeavesTheContainerAtTheContentHeight() {
        val scrollState = ScrollState(0)
        render(
            rows = FITTING_ROWS,
            scrollState = scrollState,
            containerModifier =
                Modifier
                    .testTag(CONTAINER_TAG)
                    .heightIn(max = CAP.dp),
        )

        val container = bounds(composeRule.onNodeWithTag(CONTAINER_TAG))
        val first = bounds(composeRule.onNodeWithText(rowLabel(0)))
        val last = bounds(composeRule.onNodeWithText(rowLabel(FITTING_ROWS - 1)))

        assertEquals("Content that fits must not create a scroll extent", 0, scrollState.maxValue)
        assertEquals("The content must start at the container's top edge", container.top, first.top, TOLERANCE_PX)
        assertEquals(
            "With nothing to scroll, the container must hug its content rather than claim its full cap",
            last.bottom - first.top,
            container.height,
            TOLERANCE_PX,
        )
    }

    @Test
    fun overflowingContentReachesItsLastOptionByScrolling() {
        val scrollState = ScrollState(0)
        render(
            rows = ROWS,
            scrollState = scrollState,
            containerModifier =
                Modifier
                    .testTag(CONTAINER_TAG)
                    .height(FRAME.dp),
        )

        assertTrue(
            "Eight rows in a $FRAME dp frame must be scrollable; maxValue was ${scrollState.maxValue}",
            scrollState.maxValue > 0,
        )

        composeRule.onNodeWithText(rowLabel(ROWS - 1)).performScrollTo()
        composeRule.waitForIdle()

        val container = bounds(composeRule.onNodeWithTag(CONTAINER_TAG))
        val last = bounds(composeRule.onNodeWithText(rowLabel(ROWS - 1)))
        val first = bounds(composeRule.onNodeWithText(rowLabel(0)))

        assertTrue(
            "The last option must land inside the frame after scrolling; it was $last against $container",
            last.top >= container.top - TOLERANCE_PX && last.bottom <= container.bottom + TOLERANCE_PX,
        )
        assertEquals(
            "`boundsInRoot` is clipped to the viewport, so a row cut off at the frame edge would " +
                "measure shorter than a whole one: the last option has to be reached entire; it was $last",
            ROW_HEIGHT.value * density,
            last.height,
            TOLERANCE_PX,
        )
        assertTrue(
            "Reaching the last option must carry the first one out of the frame; it was $first against $container",
            first.bottom <= container.top + TOLERANCE_PX,
        )
    }

    @Test
    fun scrollingDownReservesATopRuleThatWasNotThereBefore() {
        val scrollState = ScrollState(0)
        render(
            rows = ROWS,
            scrollState = scrollState,
            containerModifier =
                Modifier
                    .testTag(CONTAINER_TAG)
                    .height(FRAME.dp),
        )

        val extentBeforeScroll = scrollState.maxValue
        assertEquals(
            "Unscrolled, all of the content's overflow is scrollable: nothing is reserved above it",
            expectedOverflowPx(),
            extentBeforeScroll.toFloat(),
            TOLERANCE_PX,
        )

        composeRule.onNodeWithText(rowLabel(MIDDLE_ROW)).performScrollTo()
        composeRule.waitForIdle()

        assertTrue("The gesture has to move the content", scrollState.value > 0)
        val ruleThicknessPx = (scrollState.maxValue - extentBeforeScroll).toFloat()
        assertTrue(
            "Once there is content above, the top rule has to join the layout and cost its own thickness; " +
                "it took ${ruleThicknessPx}px, expected between $MIN_RULE_PX and $maxRulePx",
            ruleThicknessPx >= MIN_RULE_PX && ruleThicknessPx <= maxRulePx,
        )
    }

    /** Content height minus the frame, in px: the scroll extent while no chrome has joined the layout. */
    private fun expectedOverflowPx(): Float {
        val contentHeightDp = ROWS * ROW_HEIGHT.value + (ROWS - 1) * ROW_GAP.value
        return (contentHeightDp - FRAME) * density
    }

    private val density: Float
        get() =
            ApplicationProvider
                .getApplicationContext<Application>()
                .resources.displayMetrics.density

    private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot

    private fun rowLabel(index: Int) = "Option ${index + 1}"

    private val maxRulePx: Float
        get() = MAX_RULE_DP * density

    private fun render(
        rows: Int,
        scrollState: ScrollState = ScrollState(0),
        containerModifier: Modifier = Modifier,
    ) {
        composeRule.setContent {
            MaterialTheme {
                ScrollableOptionsContainer(
                    scrollState = scrollState,
                    modifier = containerModifier,
                ) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(ROW_GAP),
                    ) {
                        repeat(rows) { index ->
                            Text(
                                text = rowLabel(index),
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(ROW_HEIGHT),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val CONTAINER_TAG = "scrollable-options-container"
        const val ROWS = 8
        const val FITTING_ROWS = 2
        const val CAP = 200
        const val FRAME = 160
        const val TOLERANCE_PX = 2f
        const val MIDDLE_ROW = 3
        const val MIN_RULE_PX = 1f
        const val MAX_RULE_DP = 2f
        val ROW_HEIGHT: Dp = 40.dp
        val ROW_GAP: Dp = 4.dp
    }
}
