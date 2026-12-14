package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import network.columba.app.test.AnnounceStreamTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.components.LocalWindowSize
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C of the UI extraction harness for [AnnounceStreamScreen] in a short landscape
 * window (`w640dp-h320dp`), the other condition the release checklist names
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * A phone turned sideways hands this tab ~320dp of height, and the tab spends that height
 * on chrome the user did not ask for: the app bar, an optional search-filter chip, and up
 * to two filter-chip rows before the announce list starts. The screen's own answer is to
 * collapse the chip rows when the height class is Compact (`remember(heightSizeClass)` in
 * the screen), which is precisely the branch no other test renders: `AnnounceStreamScreenTest`
 * runs portrait, where filters start expanded. If that collapse is lost, the chips claim a
 * sideways window and the list — the only scrollable thing in the stack — is left with no
 * viewport, i.e. every announce becomes unreachable with no way back.
 *
 * `@Config(qualifiers)` pins the *device* shape because a JUnit rule cannot resize the
 * activity's window (see `ComposeUiHarness`'s note on [withWindowHeightDp]); the frame
 * [assertWithinWindow] measures against is the same 320dp, established by the helper.
 * `@GraphicsMode(NATIVE)` per plan §2.1: what overflows a short window depends on real text
 * measurement, which Robolectric's legacy text stubs do not provide.
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class AnnounceStreamScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun announceStreamScreen_shortLandscape_topBarActionsStayWithinWindow() {
        renderInShortWindow()

        for (action in PRIMARY_TOP_BAR_ACTIONS) {
            assertWithinWindow(composeTestRule.onNodeWithContentDescription(action))
        }
    }

    @Test
    fun announceStreamScreen_shortLandscape_lastPeerScrollsIntoWindow() {
        renderInShortWindow()

        // Same contract as the font-scale class: ask the list for the last row by index,
        // then require it to be inside the 320dp a sideways phone actually has. Displayed
        // alone is not enough — the list can be composed with a zero-height viewport.
        announceList().performScrollToIndex(LAST_INDEX - 1)

        composeTestRule.onNodeWithText(LAST_PEER).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(LAST_PEER))
    }

    @Test
    fun announceStreamScreen_shortLandscape_chipRowsCollapseSoTheListKeepsViewport() {
        renderInShortWindow()

        // The screen's compact-height contract: the aspect chip labels are gone, the toggle
        // offers to bring them back, and the announce list still shows its first row.
        composeTestRule.onNodeWithContentDescription("Show filters").assertIsDisplayed()
        composeTestRule.onNodeWithText(ASPECT_CHIP_LABEL).assertDoesNotExist()
        composeTestRule.onNodeWithText(FIRST_PEER).assertIsDisplayed()

        // And the collapsed row is the documented way back to the chips.
        composeTestRule.onNodeWithContentDescription("Show filters").performClick()
        composeTestRule.onNodeWithText(ASPECT_CHIP_LABEL).assertIsDisplayed()
    }

    // ========== Helpers ==========

    private fun renderInShortWindow() {
        val stub =
            AnnounceStreamTestFixtures.announceStreamStub(
                reachableCount = LAST_INDEX,
                announces = AnnounceStreamTestFixtures.announceRange(LAST_INDEX),
            )
        composeTestRule.setContent {
            withWindowHeightDp(WINDOW_HEIGHT_DP) {
                // `MainActivity` publishes the real window size class; in this frame the
                // matching one is Compact height, so the screen's responsive branch runs
                // the same way it does on a sideways phone.
                CompositionLocalProvider(
                    LocalWindowSize provides WindowSizeClass.calculateFromSize(DpSize(WINDOW_WIDTH_DP.dp, WINDOW_HEIGHT_DP.dp)),
                ) {
                    AnnounceStreamTestFixtures.AnnounceStreamScreenWithStub(stub)
                }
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
        const val WINDOW_HEIGHT_DP = 320

        const val WINDOW_WIDTH_DP = 640

        /** Enough announces that the list genuinely overflows a short window. */
        const val LAST_INDEX = 6

        const val FIRST_PEER = "Peer 0"

        const val LAST_PEER = "Peer 5"

        const val ASPECT_CHIP_LABEL = "Peers"

        /** The actions the user needs while the window is this short. */
        val PRIMARY_TOP_BAR_ACTIONS = listOf("Search", "Show filters", "Announce now", "More options")
    }
}
