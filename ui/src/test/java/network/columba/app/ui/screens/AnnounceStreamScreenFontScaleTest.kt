package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import network.columba.app.test.AnnounceStreamTestFixtures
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
 * Layer C of the UI extraction harness for [AnnounceStreamScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): reachability at font scale 2.
 *
 * The tab's actions sit at the top of the window (search, filter toggle, Announce now,
 * overflow) and the thing the user came for sits below them in a scrolling list, so the
 * vertical budget of the list is exactly what the chrome above it does not use. Every piece
 * of that chrome is sized in `sp`-derived type: the app-bar title, its reachable-node
 * subtitle, and the two filter-chip rows. On a large-font display all three grow, and
 * nothing in `AnnounceStreamScreenTest` renders the screen that way — a change that adds a
 * filter row, or re-arranges the top bar so the announce button is pushed past the bottom
 * edge, stays green there while the real tab strands its primary action.
 *
 * `WithFontScale(2f)` reproduces the framework's non-linear font-scale curve, i.e. the
 * ~1.7x a real device applies at `fontScale = 2` (see `ComposeUiHarness`'s note on
 * [WithFontScale]). `@GraphicsMode(NATIVE)` per plan §2.1: Robolectric's legacy text stubs
 * measure every string at one fixed size, which would make the enlarged window unobservable.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceStreamScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun announceStreamScreen_fontScale2_topBarActionsStayWithinWindow() {
        renderAtFontScale(FONT_SCALE)

        // The filter toggle is the one action whose label flips with state: portrait starts
        // expanded, so at this size the hide variant is the one on screen.
        for (action in PRIMARY_TOP_BAR_ACTIONS) {
            assertWithinWindow(composeTestRule.onNodeWithContentDescription(action))
        }
    }

    @Test
    fun announceStreamScreen_fontScale2_lastPeerScrollsIntoWindow() {
        renderAtFontScale(FONT_SCALE)

        // The request goes to the list by index (the filter chip rows scroll too, and a lazy
        // list only composes what is visible): the last announce must be reachable at all,
        // and must land inside the window a thumb can hit at this font scale.
        announceList().performScrollToIndex(LAST_INDEX - 1)

        composeTestRule.onNodeWithText(LAST_PEER).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(LAST_PEER))
    }

    // ========== Helpers ==========

    private fun renderAtFontScale(scale: Float) {
        val stub =
            AnnounceStreamTestFixtures.announceStreamStub(
                reachableCount = LAST_INDEX,
                announces = AnnounceStreamTestFixtures.announceRange(LAST_INDEX),
            )
        composeTestRule.setContent {
            WithFontScale(scale) {
                AnnounceStreamTestFixtures.AnnounceStreamScreenWithStub(stub)
            }
        }
        composeTestRule.waitForIdle()
    }

    /** The announce list, not the horizontally scrolling chip rows above it. */
    private fun announceList() =
        composeTestRule.onNode(
            hasScrollAction() and hasAnyDescendant(hasText(FIRST_PEER)),
        )

    private companion object {
        const val FONT_SCALE = 2f

        /** Enough cards that the list genuinely overflows a large-font window. */
        const val LAST_INDEX = 6

        const val FIRST_PEER = "Peer 0"

        const val LAST_PEER = "Peer 5"

        /** Every action the top bar offers, in bar order. */
        val PRIMARY_TOP_BAR_ACTIONS = listOf("Search", "Hide filters", "Announce now", "More options")
    }
}
