package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.call.PttMediaSessionManager
import network.columba.app.rns.api.model.CallState
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.viewmodel.CallViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer-B for the [VoiceCallScreenBinding] seam: the binding collects the
 * [CallViewModel] state flows and forwards every screen callback to the view
 * model while owning the PTT `MediaSession` wiring that cannot move to `:ui`.
 *
 * The view model is a strict mock — every flow the binding collects is
 * stubbed with an explicit answer (no relaxed mock). The PTT manager is a
 * constructor mock (see `VoiceCallPermissionsCardBindingTest` for the
 * seam-helper precedent) because the binding instantiates it around the
 * screen it renders.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceCallScreenBindingTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val endCallContentDescription =
        ApplicationProvider.getApplicationContext<Application>()
            .getString(R.string.call_end_call_content_description)

    private lateinit var viewModel: CallViewModel

    private var endCalls = 0

    private var viewModelEndCalls = 0

    @Before
    fun setUp() {
        viewModel = mockk()
        every { viewModel.callState } returns MutableStateFlow(CallState.Active("ab12".repeat(16)))
        every { viewModel.isMuted } returns MutableStateFlow(false)
        every { viewModel.audioRoutes } returns MutableStateFlow(emptyList())
        every { viewModel.isPttActive } returns MutableStateFlow(false)
        every { viewModel.callDuration } returns MutableStateFlow(0L)
        every { viewModel.peerName } returns MutableStateFlow("Test Peer")
        every { viewModel.activeProfileCode } returns MutableStateFlow(null)
        every { viewModel.callMode } returns MutableStateFlow("FDX")
        every { viewModel.formatDuration(any()) } returns "0:00"
        every { viewModel.endCall() } answers { viewModelEndCalls++; Unit }
        mockkConstructor(PttMediaSessionManager::class)
        every { anyConstructed<PttMediaSessionManager>().activate() } returns Unit
        every { anyConstructed<PttMediaSessionManager>().deactivate() } returns Unit
        every { anyConstructed<PttMediaSessionManager>().release() } returns Unit
    }

    @After
    fun tearDown() {
        unmockkConstructor(PttMediaSessionManager::class)
    }

    /** Renders the in-call surface through the binding: state flows reach the screen. */
    @Test
    fun activeCall_rendersPeerNameAndEndCallControl() {
        render()

        composeRule.onNode(hasText("Test Peer")).assertExists()
        composeRule.onNode(hasContentDescription(endCallContentDescription)).assertExists()
        assertEquals("navigation callback must not fire while the call is active", 0, endCalls)
    }

    /** The end-call control reaches the view model through the binding's forwarding. */
    @Test
    fun endCallControl_forwardsToViewModelEndCall() {
        render()

        composeRule
            .onNode(hasContentDescription(endCallContentDescription))
            .performClick()
        composeRule.waitForIdle()

        assertEquals(
            "end-call control must forward to the view model",
            1,
            viewModelEndCalls,
        )
    }

    private fun render() {
        endCalls = 0
        viewModelEndCalls = 0
        composeRule.setContent {
            ColumbaTheme {
                VoiceCallScreenBinding(
                    destinationHash = "ab12".repeat(16),
                    onEndCall = { endCalls++ },
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }
}

private typealias ComponentActivity = androidx.activity.ComponentActivity
