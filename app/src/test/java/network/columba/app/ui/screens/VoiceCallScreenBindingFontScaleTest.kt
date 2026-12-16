package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import network.columba.app.R
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.CallViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, font-scale variant for [VoiceCallScreenBinding]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §5): at the largest supported font
 * scale the binding — the screen as the app actually hosts it, over the [CallViewModel]
 * seam — must still keep its primary action (End call) on screen and inside the window.
 * Layers A and B run at the default scale, so a layout change that strands the controls
 * under enlarged text would ship unnoticed here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallScreenBindingFontScaleTest {

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun resText(id: Int): String =
        androidx.test.core.app.ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    @Test
    fun largeFont_endCallControlStaysReachable() {
        val viewModel = strictMockViewModel()

        composeRule.setContent {
            WithFontScale(2f) {
                VoiceCallScreenBinding(
                    destinationHash = DESTINATION_HASH,
                    onEndCall = {},
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()

        assertWithinWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.call_end_call_content_description)),
        ).assertIsDisplayed()
    }

    private fun strictMockViewModel(): CallViewModel =
        mockk<CallViewModel>().apply {
            every { callState } returns MutableStateFlow(CallState.Active(DESTINATION_HASH))
            every { isMuted } returns MutableStateFlow(false)
            every { audioRoutes } returns MutableStateFlow(emptyList())
            every { isPttActive } returns MutableStateFlow(false)
            every { callDuration } returns MutableStateFlow(0L)
            every { peerName } returns MutableStateFlow(PEER_NAME)
            every { activeProfileCode } returns MutableStateFlow(null)
            every { callMode } returns MutableStateFlow("FDX")
            every { formatDuration(any()) } returns "0:00"
            every { endCall() } returns Unit
        }

    private companion object {
        const val DESTINATION_HASH = "ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12"
        const val PEER_NAME = "Test Peer"
    }
}
