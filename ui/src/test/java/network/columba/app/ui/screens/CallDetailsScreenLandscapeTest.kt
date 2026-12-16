package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.test.CallDetailsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (short landscape) of the UI extraction harness for [CallDetailsContent]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * A foldable held open or a phone rotated is where this screen has the least room: the top bar
 * keeps its title and both actions, and every detail row — the two call actions included —
 * must stay reachable inside a window barely taller than the bar. `withWindowHeightDp` pins the
 * frame `assertWithinWindow` measures against, and `@Config(qualifiers = …)` makes the device
 * report the same short screen, so a layout that only survives a tall viewport fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w800dp-h400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallDetailsScreenLandscapeTest {
    private val activityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(activityRule).around(composeRule)

    @Test
    fun `bar actions and every call action stay reachable in short landscape`() {
        composeRule.setContent {
            withWindowHeightDp(SHORT_WINDOW_DP) {
                CallDetailsContent(
                    state = CallDetailsTestFixtures.state(),
                    onBack = {},
                    onCallAgain = { _, _ -> },
                    onViewPeer = {},
                    onToggleBlocked = {},
                    onDelete = {},
                )
            }
        }

        // Both bar actions: back is mandatory, delete is offered for a finished attempt.
        assertWithinWindow(composeRule.onNodeWithContentDescription("Navigate up"))
        assertWithinWindow(composeRule.onNodeWithContentDescription("Delete call record"))

        // The primary action, then the last row of the list, each after scrolling to it.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Call again"))
        assertWithinWindow(composeRule.onNodeWithText("Call again"))
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(BLOCK_ACTION))
        assertWithinWindow(composeRule.onNodeWithText(BLOCK_ACTION))
    }

    private companion object {
        const val SHORT_WINDOW_DP = 400
        const val BLOCK_ACTION = "Block peer"
    }
}
