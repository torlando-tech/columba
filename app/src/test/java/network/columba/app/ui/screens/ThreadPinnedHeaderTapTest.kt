package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.ThreadHeaderUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThreadPinnedHeaderTapTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `tapping a resolved root header opens the original message`() {
        var taps = 0
        composeRule.setContent {
            MaterialTheme {
                ThreadPinnedHeader(
                    header = ThreadHeaderUi.Root(content = "Root text", isFromMe = false, timestamp = 1L),
                    replyCount = 2,
                    onClick = { taps++ },
                )
            }
        }

        composeRule.onNodeWithText("Root text").performClick()

        assertEquals(1, taps)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    @Test
    fun `the off-screen placeholder is not clickable`() {
        composeRule.setContent {
            MaterialTheme {
                ThreadPinnedHeader(header = ThreadHeaderUi.OffScreen, replyCount = 0)
            }
        }

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }
}
