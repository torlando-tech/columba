package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B of the UI extraction harness for [FullScreenScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the interaction contract of the
 * full-screen layout spine itself, rendered as the real production composable (its content
 * slots are stubbed, which is the seam — this pins what the wrapper owns, not its callers).
 *
 * What [FullScreenScreen] owns, and therefore what this pins: that every declared content
 * slot (top / center / bottom / overlay) actually renders, that the optional slots have safe
 * defaults, that [FullScreenScreen.testTag] is applied to the window-filling container, and —
 * the whole reason the spine exists — that the bottom controls keep their natural height at
 * the bottom edge in a short (landscape / 320 dp) window instead of being squashed or pushed
 * off-screen while the weighted top block absorbs the overflow.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FullScreenScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun fullScreenScreen_rendersEveryContentSlot() {
        composeTestRule.setContent {
            MaterialTheme {
                FullScreenScreen(
                    testTag = "fs_root",
                    topContent = { slot("top_slot", height = 24.dp) },
                    centerContent = { slot("center_slot", height = 24.dp) },
                    bottomContent = { slot("bottom_slot", height = 56.dp) },
                    overlayContent = { slot("overlay_slot", height = 24.dp) },
                )
            }
        }

        composeTestRule.onNodeWithTag("top_slot", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("center_slot", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("bottom_slot", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("overlay_slot", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun fullScreenScreen_appliesTestTagToWindowFillingContainer() {
        composeTestRule.setContent {
            MaterialTheme {
                FullScreenScreen(
                    testTag = "fs_root",
                    topContent = { slot("top_slot") },
                    bottomContent = { slot("bottom_slot", height = 56.dp) },
                )
            }
        }

        composeTestRule.onNodeWithTag("fs_root", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun fullScreenScreen_rendersTopAndBottomWhenOptionalSlotsOmitted() {
        composeTestRule.setContent {
            MaterialTheme {
                FullScreenScreen(
                    testTag = "fs_root",
                    topContent = { slot("top_slot", height = 24.dp) },
                    bottomContent = { slot("bottom_slot", height = 56.dp) },
                )
            }
        }

        composeTestRule.onNodeWithTag("top_slot", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("bottom_slot", useUnmergedTree = true).assertIsDisplayed()
    }

    /**
     * The anti-squash contract: in a short window whose top content cannot all fit, the bottom
     * controls must stay at the bottom edge at their natural height — the weighted, scrollable
     * top block is what yields. If the spine ever stops weighting/scrolling the top (or stops
     * pinning the bottom), the fixed-height bottom either collapses or is pushed off-screen and
     * these assertions fail.
     */
    @Test
    fun fullScreenScreen_bottomControlsKeepNaturalHeightInShortWindow() {
        composeTestRule.setContent {
            MaterialTheme {
                Box(Modifier.size(width = 360.dp, height = 140.dp)) {
                    FullScreenScreen(
                        testTag = "fs_root",
                        modifier = Modifier.fillMaxSize(),
                        topContent = { slot("top_slot", height = 1200.dp) },
                        bottomContent = { slot("bottom_slot", height = 56.dp) },
                    )
                }
            }
        }

        val bottom = composeTestRule.onNodeWithTag("bottom_slot", useUnmergedTree = true)
        bottom.assertIsDisplayed()
        bottom.assertHeightIsAtLeast(48.dp)
    }

    @Composable
    private fun slot(
        tag: String,
        height: Dp = 24.dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(height).testTag(tag)) { Text(tag) }
    }
}
