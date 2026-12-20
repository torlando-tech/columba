package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.R
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.CodecProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wiring tests for the in-call audio profile picker on the real
 * [VoiceCallScreen]: the control opens the sheet on a deliberate tap, the
 * sheet lists the profiles, a row tap switches to that exact profile through
 * the ViewModel, and the control is inert before the call is established.
 *
 * The picker composable's own behaviour (labels, selection, callbacks) is
 * covered by `CallProfileSheetTest`; this file covers only the screen wiring.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallScreenProfilePickerTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    private lateinit var harness: VoiceCallScreenHarness

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    @Before
    fun setup() {
        harness =
            VoiceCallScreenHarness(
                initialCallState = CallState.Active(REMOTE_IDENTITY),
                initialAudioRoutes = emptyList(),
                peerNickname = null,
            )
        harness.grantMicrophonePermission()
    }

    @After
    fun tearDown() {
        harness.close()
    }

    private fun renderScreen() {
        composeTestRule.setContent {
            MaterialTheme {
                harness.Screen()
            }
        }
    }

    @Test
    fun `control shows the active profile abbreviation`() {
        renderScreen()

        // assertExists rather than assertIsDisplayed: Robolectric's default
        // window is short enough to clip the control labels below the fold.
        composeTestRule.onNodeWithText(CodecProfile.QUALITY_MEDIUM.abbreviation).assertExists()
    }

    @Test
    fun `tapping the control opens the picker`() {
        renderScreen()

        composeTestRule.onNodeWithText(resText(R.string.call_profile_title)).assertDoesNotExist()

        composeTestRule.onNodeWithTag("profileButton").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(resText(R.string.call_profile_title)).assertIsDisplayed()
    }

    @Test
    fun `tapping a row switches to that profile through the view model`() {
        renderScreen()

        composeTestRule.onNodeWithTag("profileButton").performClick()
        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithTag("profileOption_${CodecProfile.BANDWIDTH_ULTRA_LOW.abbreviation}")
            .performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf(CodecProfile.BANDWIDTH_ULTRA_LOW), harness.switchedProfiles)
        // The sheet closes as soon as a profile is picked.
        composeTestRule.onNodeWithText(resText(R.string.call_profile_title)).assertDoesNotExist()
    }

    @Test
    fun `control is disabled before the call is established`() {
        harness.callStateFlow.value = CallState.Connecting(REMOTE_IDENTITY)
        renderScreen()

        composeTestRule.onNodeWithTag("profileButton").assertIsNotEnabled()
    }

    private companion object {
        const val REMOTE_IDENTITY = "0123456789abcdef0123456789abcdef"
    }
}
