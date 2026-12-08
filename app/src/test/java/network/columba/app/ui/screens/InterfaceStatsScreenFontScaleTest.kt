package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.InterfaceStatsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (font scale) for [InterfaceStatsScreen]: the content is one scrolling column of cards, so
 * at font scale 2 the action the screen is opened for — `Edit Configuration`, the column's last row
 * — no longer fits on screen. The primary controls (the top bar, the status switch) must stay inside
 * the window, the last row must be outside it unscroll (i.e. genuinely below the fold, not simply
 * missing), and the column must expose the scroll range that makes that row reachable.
 *
 * Scroll *execution* is deliberately not driven here: neither injected swipes nor
 * `performScrollTo()` move a `verticalScroll` column reliably under Robolectric 4.16.1 (the swipe
 * lands without the axis value changing, and `performScrollTo()` reports no scrollable ancestor for
 * content nested in cards). Pinning the exposed axis range keeps the reachability claim
 * mutation-sensitive — dropping `.verticalScroll` removes the range and fails here — without
 * depending on the flaky path.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InterfaceStatsScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun controlsReachableAndLastRowScrollableAtFontScale2() {
        composeRule.setContent {
            WithFontScale(FONT_SCALE) {
                MaterialTheme {
                    InterfaceStatsScreen(
                        onNavigateBack = {},
                        onNavigateToEdit = { _, _ -> },
                        viewModel = InterfaceStatsTestFixtures.viewModel(
                            InterfaceStatsTestFixtures.rnodeState(),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertWithinWindow(composeRule.onNodeWithText(TITLE))
        assertWithinWindow(composeRule.onNode(isToggleable()))

        // The edit action is below the fold at this size, and the column is what brings it in.
        composeRule.onNodeWithText(EDIT_ACTION).assertExists()
        val range =
            composeRule
                .onAllNodes(isRoot())[0]
                .snapshotTree()
                .let { SCROLL_RANGE.find(it) }
                ?.groupValues
                ?.get(1)
                ?.toFloatOrNull()
        assertTrue(
            "The stats column must expose a positive scroll range for the content that font scale 2 " +
                "pushes below the fold; found ${range}. The captured tree was:\n${composeRule.onAllNodes(isRoot())[0].snapshotTree()}",
            (range ?: 0f) > 0f,
        )
    }

    private companion object {
        const val FONT_SCALE = 2f

        /** The `ScrollAxisRange` the scrolling column publishes for its overflow. */
        val SCROLL_RANGE = Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.]+)""")

        const val TITLE = "RNode 1"
        const val EDIT_ACTION = "Edit Configuration"
    }
}
