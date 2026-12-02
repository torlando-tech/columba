package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import network.columba.app.test.AnnounceDetailTestFixtures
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
 * Layer C of the UI extraction harness for [AnnounceDetailScreen] at font scale 2
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §6.6): with type enlarged, the screen's two
 * pinned controls - the `Start Chat` action and the save/remove star in the title bar - have to stay
 * inside the window, and the last card of the scrolling body has to stay reachable by scrolling,
 * since the card's content is the reason the screen is opened.
 *
 * Unlike the RNode wizard steps, this screen does scroll (its body is a `verticalScroll` column, and
 * it pads its bottom by 88.dp for the app's bottom navigation bar), so the contract here is not "the
 * last row fits" but "the last row can be brought to the user". `performScrollTo` is what distinguishes
 * the two: an element that is merely below the fold passes, one that was measured to zero height, or
 * that no scroll can reach, fails - which is exactly the failure the wizard steps surfaced and
 * `assertExists`-style assertions cannot see.
 *
 * The window is a modern phone (`w411dp-h891dp`), matching the harness's other screen-level layer-C
 * classes; the 88.dp bottom clearance is inside the screen, not a rendered nav bar, so what is pinned
 * is reachability, not the bar's overlap (see the `bottom-bar-clearance` convention).
 *
 * `WithFontScale(2f)` reproduces the framework's non-linear font-scale curve, i.e. the ~1.7x a real
 * device applies at `fontScale = 2` (see the note on [WithFontScale]). `@GraphicsMode(NATIVE)` per
 * plan §2.1: under Robolectric's legacy text stubs enlarged type is measured as if it were normal
 * size, so a squeeze like this would be invisible.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class AnnounceDetailScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun primaryActionsAndLastCardReachable_atFontScale2() {
        renderLxmfPeer()

        assertWithinWindow(composeTestRule.onNodeWithText("Node Details"))

        val star = composeTestRule.onNodeWithContentDescription("Save peer")
        assertWithinWindow(star)
        star.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)

        val startChat = composeTestRule.onNodeWithText("Start Chat")
        assertWithinWindow(startChat)
        startChat.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)

        // The body scrolls; the last card's content row - the relative time, not just the card
        // title - must be bringable into view, which is what "scrollable" is supposed to guarantee.
        val lastContentRow = composeTestRule.onNodeWithText("just now")
        lastContentRow.performScrollTo()
        lastContentRow.assertIsDisplayed()
        assertWithinWindow(lastContentRow)
    }

    private fun renderLxmfPeer() {
        composeTestRule.setContent {
            WithFontScale(FONT_SCALE) {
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
        }
        composeTestRule.waitForIdle()
    }

    private companion object {
        const val FONT_SCALE = 2f

        val MIN_ACTION_HEIGHT = 24.dp
    }
}
