package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.test.MessageDetailTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.MessageDetailViewModel
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C of the UI extraction harness for [MessageDetailScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §5): at the largest supported font
 * scale the screen's navigation and its deepest card must still be reachable.
 *
 * A received message can stack up to seven cards in one `verticalScroll` column - two
 * timestamps, signature, delivery method, hop count, receiving interface, and two signal
 * cards. At font scale 2 every line of every card grows, so the signal cards - the only
 * place the RSSI/SNR numbers appear - move far past the fold. Layers A and B run at the
 * default scale where the column fits, so a layout change that clipped the scroll range
 * would leave them green while the signal data became unreachable by any gesture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageDetailScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private fun renderRichReceived() {
        val viewModel = mockk<MessageDetailViewModel>()
        every { viewModel.loadMessage(any()) } just Runs
        every { viewModel.message } returns
            MutableStateFlow(
                MessageDetailTestFixtures.createMessageUi(
                    MessageDetailTestFixtures.MessageConfig(
                        isFromMe = false,
                        status = "received",
                        receivedAt = MessageDetailTestFixtures.TEST_TIMESTAMP + 60_000L,
                        signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                        deliveryMethod = "propagated",
                        receivedHopCount = 3,
                        receivedInterface = "AutoInterface",
                        receivedRssi = -65,
                        receivedSnr = 2.5f,
                    ),
                ),
            )
        composeTestRule.setContent {
            WithFontScale(2f) {
                MessageDetailScreen(
                    messageId = MessageDetailTestFixtures.TEST_MESSAGE_ID,
                    onBackClick = {},
                    viewModel = viewModel,
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun fontScale2_backActionStaysWithinWindow() {
        renderRichReceived()

        assertWithinWindow(composeTestRule.onNodeWithContentDescription("Back"))
    }

    @Test
    fun fontScale2_lastCardScrollsIntoWindow() {
        renderRichReceived()

        val page = composeTestRule.onNode(hasScrollAction())
        page.performScrollToNode(hasText("Fair (2.5 dB)"))
        assertWithinWindow(composeTestRule.onNodeWithText("Fair (2.5 dB)")).assertIsDisplayed()
    }
}
