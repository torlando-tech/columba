package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [ServiceRestartBanner] (issue 027): the banner has no callbacks and
 * exactly one state, so the contract is what it renders while the service
 * restart is in flight — its copy (once, not duplicated by the row layout) and a
 * live indeterminate progress indicator, the node the golden pins structurally.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ServiceRestartBannerTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun banner_showsRestartingCopyOnce() {
        composeRule.setContent {
            ServiceRestartBanner()
        }

        composeRule.onNodeWithText("Restarting Reticulum service…").assertIsDisplayed()
        composeRule.onAllNodesWithText("Restarting Reticulum service…").assertCountEquals(1)
    }

    @Test
    fun banner_exposesIndeterminateProgress() {
        composeRule.setContent {
            ServiceRestartBanner()
        }

        val progressNodes =
            composeRule
                .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
                .fetchSemanticsNodes()
        assertTrue(
            "banner must expose an indeterminate progress indicator while the restart is in flight",
            progressNodes.isNotEmpty(),
        )
    }
}
