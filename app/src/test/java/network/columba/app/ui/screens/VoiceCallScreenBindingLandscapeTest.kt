package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import network.columba.app.R
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.components.LocalWindowSize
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
 * Layer C, landscape variant for [VoiceCallScreenBinding]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §5): on a short, wide window —
 * the landscape phone shape — the binding must still keep its primary action (End call)
 * on screen and inside the window. Layers A and B run at the default viewport, so a
 * layout change that leaves the controls unreachable in landscape would ship unnoticed.
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
class VoiceCallScreenBindingLandscapeTest {

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun resText(id: Int): String =
        androidx.test.core.app.ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    @Test
    fun shortLandscape_endCallControlStaysReachable() {
        val viewModel = strictMockViewModel()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowSize provides WindowSizeClass.calculateFromSize(DpSize(640.dp, 320.dp)),
            ) {
                withWindowHeightDp(320) {
                    VoiceCallScreenBinding(
                        destinationHash = DESTINATION_HASH,
                        onEndCall = {},
                        viewModel = viewModel,
                    )
                }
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
