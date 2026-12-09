package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.InterfaceStatsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (short landscape) for [InterfaceStatsScreen]: in a wide but short window the status and
 * connection cards consume the frame, so `Edit Configuration` — the action a user diagnosing a link
 * needs, and the column's last row — has to be scrolled to. The top bar and the status switch must
 * stay inside the frame, the last row must still exist in the tree, and the column must publish the
 * scroll range that makes that row reachable.
 *
 * Scroll *execution* is not driven here for the reason recorded in
 * `InterfaceStatsScreenFontScaleTest`: injected swipes do not move a `verticalScroll` column under
 * Robolectric 4.16.1, so reachability is pinned through the exposed axis range.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w800dp-h400dp",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InterfaceStatsScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun topBarReachableAndLastRowScrollableInShortLandscape() {
        composeRule.setContent {
            withWindowHeightDp(SHORT_WINDOW_DP) {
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
        composeRule.onNodeWithText(EDIT_ACTION).assertExists()

        val range =
            SCROLL_RANGE
                .find(composeRule.onAllNodes(isRoot())[0].snapshotTree())
                ?.groupValues
                ?.get(1)
                ?.toFloatOrNull()
        assertTrue(
            "The stats column must expose a positive scroll range so the edit action below the " +
                "400dp frame can be reached; found $range",
            (range ?: 0f) > 0f,
        )
    }

    private companion object {
        const val SHORT_WINDOW_DP = 400

        /** The `ScrollAxisRange` the scrolling column publishes for its overflow. */
        val SCROLL_RANGE = Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.]+)""")

        const val TITLE = "RNode 1"
        const val EDIT_ACTION = "Edit Configuration"
    }
}
