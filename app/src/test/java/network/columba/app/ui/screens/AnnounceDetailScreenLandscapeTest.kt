package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import network.columba.app.test.AnnounceDetailTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C of the UI extraction harness for [AnnounceDetailScreen] in short landscape
 * (`w800dp-h400dp`), the other condition the release checklist names
 * (`.scratch/ui-extraction-harness/plan-harness.md` §6.6).
 *
 * A user reaches this screen from a peer's name while the phone is sideways, and the body is long:
 * two headline actions, then seven cards. The pinned controls - `Start Chat` and the title bar's
 * save/remove star - must survive the reduced height where they are, and the last card must be
 * bringable into view by scrolling, because "scrollable" is exactly what distinguishes this screen
 * from the wizard steps that strand their primary action.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: text measurement, and therefore what overflows a short
 * landscape window, is unobservable under Robolectric's legacy text stubs.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp", sdk = [34], application = Application::class)
class AnnounceDetailScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun primaryActionsAndLastCardReachable_inShortLandscape() {
        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = AnnounceDetailTestFixtures.HASH,
                    onBackClick = {},
                    onStartChat = { _, _ -> },
                    onViewAnnounce = {},
                    viewModel = AnnounceDetailTestFixtures.announceStreamViewModel(),
                    autoIdentifyViewModel = AnnounceDetailTestFixtures.autoIdentifyViewModel(),
                )
            }
        }
        composeTestRule.waitForIdle()

        // Fully, not merely overlapping: a control clipped by half is one the user cannot find or
        // tap reliably, and a check on overlap alone would let that pass.
        val star = composeTestRule.onNodeWithContentDescription("Save peer")
        assertFullyWithinWindow(star)
        star.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)

        val startChat = composeTestRule.onNodeWithText("Start Chat")
        assertFullyWithinWindow(startChat)
        startChat.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)

        // The last card's content row, not its title: this screen's contract in a 400dp-tall
        // window is that scrolling can bring the value itself to the user.
        val lastContentRow = composeTestRule.onNodeWithText("just now")
        lastContentRow.performScrollTo()
        assertFullyWithinWindow(lastContentRow)
    }

    /**
     * The node's whole box inside the window. The harness's [assertWithinWindow] accepts any
     * overlap, which lets a control clipped to a sliver at the window edge pass - the user
     * cannot see or reach such a control, and this screen's contract is that they can.
     */
    private fun assertFullyWithinWindow(node: SemanticsNodeInteraction) {
        val bounds = node.fetchSemanticsNode("assertFullyWithinWindow target").boundsInRoot
        val window = composeTestRule.onRoot().fetchSemanticsNode("harness window").boundsInRoot
        assertTrue(
            "Node at $bounds is not fully inside the window $window; " +
                "part of it is outside what the user can see.",
            bounds.left >= window.left && bounds.top >= window.top &&
                bounds.right <= window.right && bounds.bottom <= window.bottom,
        )
    }

    private companion object {
        val MIN_ACTION_HEIGHT = 24.dp
    }
}
