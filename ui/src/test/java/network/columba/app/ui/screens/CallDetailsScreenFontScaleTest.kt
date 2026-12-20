package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.test.CallDetailsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (font scale) of the UI extraction harness for [CallDetailsContent]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The detail rows are a `LazyColumn` of label/value pairs with a monospace hash under a
 * headline peer name, and the two actions that matter — the top bar's back arrow and the
 * conditionally offered delete — live outside that scroll, so nothing in the list's own
 * scrolling can bring them back if they leave the window. At font scale 2 the headline and
 * every detail row grow, which is exactly when a bar action gets squeezed out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallDetailsScreenFontScaleTest {
    private val activityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(activityRule).around(composeRule)

    @Test
    fun `bar actions stay in window and the last row scrolls into view at font scale 2`() {
        composeRule.setContent {
            WithFontScale(2f) {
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

        assertWithinWindow(composeRule.onNodeWithContentDescription("Navigate up"))
        assertWithinWindow(composeRule.onNodeWithContentDescription("Delete call record"))

        // "Call again" is the first action row of the details list and the block action its
        // last: each must land inside the window once scrolled to, or a user at this scale
        // cannot reach an action the screen exists for.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(CALL_AGAIN))
        composeRule.onNodeWithText(CALL_AGAIN).assertIsDisplayed()
        assertWithinWindow(composeRule.onNodeWithText(CALL_AGAIN))
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(BLOCK_ACTION))
        composeRule.onNodeWithText(BLOCK_ACTION).assertIsDisplayed()
        assertWithinWindow(composeRule.onNodeWithText(BLOCK_ACTION))
    }

    private companion object {
        const val BLOCK_ACTION = "Block peer"
        const val CALL_AGAIN = "Call again"
    }
}
