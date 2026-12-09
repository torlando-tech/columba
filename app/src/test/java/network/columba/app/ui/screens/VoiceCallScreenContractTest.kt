package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import network.columba.app.R
import network.columba.app.rns.api.model.CallAudioRoute
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.model.CodecProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for the real [VoiceCallScreen] (issue 100): every callback the screen owns runs through a
 * real `CallViewModel` over a strict `RnsTelephony` double (see [VoiceCallScreenHarness]) — End call
 * hangs up, Mute toggles and is withheld in half duplex, the mode control asks the peer to cycle and
 * is inert before the call exists, the audio control re-queries the platform before opening its
 * picker, a route row selects exactly that device, a PTT press opens and closes the transmit gate, a
 * mode negotiation that removes the button releases the latch, a terminal state hands navigation back
 * to the host after the hold-back delay, and the microphone permission decides whether the screen
 * places the call or asks for permission first.
 *
 * Deliberately *not* an extension of `VoiceCallScreenTest`: that suite renders a test-local mirror
 * composable rather than this screen, so it pins no production wiring (same finding shape as
 * `.scratch/ui-extraction-harness/findings/incoming-call-screen.md` §1). The profile picker's own
 * wiring is already covered by `VoiceCallScreenProfilePickerTest` and is not repeated.
 *
 * Taps use `performSemanticsAction(OnClick)` — position-independent, so a compressed layout cannot
 * make a click land nowhere (`findings/incoming-call-screen.md` §3). The PTT button is the one
 * control that needs real motion: it is a `pointerInput` press handler with no `OnClick` semantics.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallScreenContractTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var harness: VoiceCallScreenHarness? = null

    @After
    fun tearDown() {
        harness?.close()
        harness = null
    }

    @Test
    fun endCallButton_hangsUpThroughTelephony() {
        render()

        composeRule.onNodeWithTag("endCallButton").performSemanticsAction(SemanticsActions.OnClick)

        coVerify(exactly = 1) { harness!!.telephony.hangupCall() }
        coVerify(exactly = 1) { harness!!.telephony.setEnded() }

        // The screen never closes itself: only the terminal-state effect hands navigation back.
        composeRule.onNodeWithTag("endCallButton").assertExists()
    }

    @Test
    fun muteButton_togglesMuteThroughTelephony() {
        render()

        val mute = composeRule.onNodeWithTag("muteButton")
        mute.assertIsEnabled()
        mute.performSemanticsAction(SemanticsActions.OnClick)

        coVerify(exactly = 1) { harness!!.telephony.setMutedLocally(true) }
        coVerify(exactly = 1) { harness!!.telephony.setCallMuted(true) }
    }

    @Test
    fun muteButton_isWithheldInHalfDuplex() {
        render(callMode = "HDX")

        // PTT owns the transmit gate in half duplex, so mute must not be operable there.
        composeRule.onNodeWithTag("muteButton").assertIsNotEnabled()
        coVerify(exactly = 0) { harness!!.telephony.setCallMuted(any()) }
    }

    @Test
    fun modeCycleButton_asksPeerToCycleMode() {
        render()

        val mode = composeRule.onNodeWithTag("modeCycleButton")
        mode.assertIsEnabled()
        mode.performSemanticsAction(SemanticsActions.OnClick)

        coVerify(exactly = 1) { harness!!.telephony.cycleCallMode() }
    }

    @Test
    fun modeCycleButton_isInertBeforeTheCallExists() {
        render(callState = CallState.Connecting(VoiceCallScreenHarness.IDENTITY_HASH))

        composeRule.onNodeWithTag("modeCycleButton").assertIsNotEnabled()
        coVerify(exactly = 0) { harness!!.telephony.cycleCallMode() }
    }

    @Test
    fun audioRouteButton_requeriesThePlatformBeforeOpeningThePicker() {
        render()

        // A device that hot-plugs between opening the call screen and opening the picker must show
        // up: only a fresh platform query can put it there, and the screen asks for one per tap.
        val lateUsb =
            CallAudioRoute(
                deviceId = 7,
                type = android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
                name = "USB Headset",
                isActive = false,
            )
        harness!!.audioRoutes = listOf(VoiceCallScreenHarness.earpieceRoute, lateUsb)
        composeRule.onNodeWithTag("callAudioRoute-7").assertDoesNotExist()

        composeRule.onNodeWithTag("audioRouteButton").performSemanticsAction(SemanticsActions.OnClick)

        composeRule.onNodeWithTag("callAudioRoute-7").assertExists()
    }

    @Test
    fun audioRouteRow_selectsExactlyThatDeviceAndCloses() {
        render(routes = listOf(VoiceCallScreenHarness.earpieceRoute, bluetoothInactive))

        composeRule.onNodeWithTag("audioRouteButton").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("callAudioRoute-42").performSemanticsAction(SemanticsActions.OnClick)

        coVerify(exactly = 1) { harness!!.telephony.selectCallAudioRoute(42) }
        composeRule.onNodeWithTag("callAudioRoute-42").assertDoesNotExist()
    }

    @Test
    fun pttPress_opensThenClosesTheTransmitGate() {
        render(callMode = "HDX")

        // Press and HOLD. While the finger is down the transmit gate must be open and nothing may
        // have been released yet: a button that closed transmit the moment it opened, or that sent
        // the release before the press, would pass a counts-only-after-release check.
        composeRule.onNodeWithTag("pttButton").performTouchInput { down(center) }
        composeRule.waitForIdle()

        coVerify(exactly = 1) { harness!!.telephony.setPttActiveLocally(true) }
        coVerify(exactly = 1) { harness!!.telephony.setPttActive(true) }
        coVerify(exactly = 0) { harness!!.telephony.setPttActiveLocally(false) }
        coVerify(exactly = 0) { harness!!.telephony.setPttActive(false) }

        composeRule.onNodeWithTag("pttButton").performTouchInput { up() }

        coVerify(exactly = 1) { harness!!.telephony.setPttActiveLocally(false) }
        coVerify(exactly = 1) { harness!!.telephony.setPttActive(false) }
        // Open locally, ask the peer, then the release in the same direction — not the reverse.
        coVerifyOrder {
            harness!!.telephony.setPttActiveLocally(true)
            harness!!.telephony.setPttActive(true)
            harness!!.telephony.setPttActiveLocally(false)
            harness!!.telephony.setPttActive(false)
        }

        // A finished press leaves the transmit control in place, ready to be pressed again.
        composeRule.onNodeWithTag("pttButton").assertExists()
    }

    @Test
    fun heldPtt_showsTransmittingAndReleasesWhenThePeerFlipsUsOutOfHalfDuplex() {
        render(callMode = "HDX")

        // The backend reports transmit open — a headset button or a PTT press from the wire — and the
        // screen mirrors it in the status line.
        harness!!.isPttActiveFlow.value = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(resText(R.string.call_status_transmitting)).assertExists()

        // A remote FDX negotiation removes the button while transmit is latched open. Two independent
        // production paths then clear it (the PTT MediaSession deactivation and the button's own
        // disposal, VoiceCallScreen.kt:322), so the pin is that it IS cleared however the button
        // leaves composition — and that the screen stops claiming to be transmitting.
        harness!!.callModeFlow.value = "FDX"
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pttButton").assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.call_status_transmitting)).assertDoesNotExist()
        coVerify(atLeast = 1) { harness!!.telephony.setPttActive(false) }
    }

    @Test
    fun terminalState_handsNavigationBackAfterTheHoldBackDelay() {
        var ended = false
        render(onEndCall = { ended = true })

        composeRule.mainClock.autoAdvance = false
        harness!!.callStateFlow.value = CallState.Ended
        composeRule.waitForIdle()
        assertFalse("an ended call must not tear the screen down instantly", ended)

        composeRule.mainClock.advanceTimeBy(TERMINAL_NAVIGATION_DELAY_MS - 500)
        composeRule.waitForIdle()
        assertFalse("the end state is meant to stay visible for the whole delay", ended)

        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()
        assertTrue("a terminal call state must hand navigation back to the host", ended)
    }

    @Test
    fun activeCall_neverNavigatesTheHostBack() {
        var ended = false
        render(onEndCall = { ended = true })

        composeRule.mainClock.advanceTimeBy(TERMINAL_NAVIGATION_DELAY_MS + 5_000)
        composeRule.waitForIdle()

        assertFalse("only a terminal call state may close the screen", ended)
    }

    @Test
    fun autoAnswerWithGrantedMic_answersTheIncomingCall() {
        render(
            callState = CallState.Incoming(VoiceCallScreenHarness.IDENTITY_HASH),
            autoAnswer = true,
            grantMic = true,
        )

        coVerify(exactly = 1) { harness!!.telephony.answerCall() }

        // The answer went through the seam; the screen only claims an established call once the
        // backend mirrors one, so its controls are still withheld here.
        composeRule.onNodeWithTag("muteButton").assertIsNotEnabled()
    }

    @Test
    fun incomingCallWithoutAutoAnswer_isNotAnsweredByItself() {
        render(
            callState = CallState.Incoming(VoiceCallScreenHarness.IDENTITY_HASH),
            grantMic = true,
        )

        coVerify(exactly = 0) { harness!!.telephony.answerCall() }
        composeRule.onNodeWithTag("voiceCallScreen").assertExists()
    }

    @Test
    fun idleScreenWithGrantedMic_placesTheCallWithTheRequestedProfile() {
        render(
            callState = CallState.Idle,
            profileCode = CodecProfile.BANDWIDTH_LOW.code,
            grantMic = true,
        )

        coVerify(exactly = 1) {
            harness!!.telephony.initiateCall(
                VoiceCallScreenHarness.IDENTITY_HASH,
                CodecProfile.BANDWIDTH_LOW.code,
            )
        }

        // Likewise for the outgoing call: placing it is the seam's job, so the screen stays in its
        // not-yet-established state until the backend reports the new call state.
        composeRule.onNodeWithTag("modeCycleButton").assertIsNotEnabled()
    }

    @Test
    fun idleScreenWithoutMicPermission_requestsPermissionInsteadOfCalling() {
        render(callState = CallState.Idle)

        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull("an Idle screen without RECORD_AUDIO must launch the permission request", started)
        assertEquals(
            "android.content.pm.action.REQUEST_PERMISSIONS",
            started.intent.action,
        )
        val requested = started.intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")
        assertTrue(
            "the request must ask for RECORD_AUDIO, got ${requested?.contentToString()}",
            requested?.contentEquals(arrayOf(Manifest.permission.RECORD_AUDIO)) == true,
        )
        coVerify(exactly = 0) { harness!!.telephony.initiateCall(any(), any()) }
    }

    private fun render(
        callState: CallState = CallState.Active(VoiceCallScreenHarness.IDENTITY_HASH),
        callMode: String? = null,
        routes: List<CallAudioRoute> = listOf(VoiceCallScreenHarness.earpieceRoute),
        autoAnswer: Boolean = false,
        profileCode: Int? = null,
        grantMic: Boolean = false,
        onEndCall: () -> Unit = {},
    ) {
        val harness =
            VoiceCallScreenHarness(
                initialCallState = callState,
                initialAudioRoutes = routes,
                initialCallMode = callMode,
            )
        if (grantMic) harness.grantMicrophonePermission()
        this.harness = harness
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(CONTRACT_WINDOW_HEIGHT_DP) {
                    harness.Screen(
                        autoAnswer = autoAnswer,
                        profileCode = profileCode,
                        onEndCall = onEndCall,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        /** Room for the fixed call layout, so gesture input hits real button boxes. */
        const val CONTRACT_WINDOW_HEIGHT_DP = 1200

        /** `VoiceCallScreen`'s hold-back before it hands navigation to the host. */
        const val TERMINAL_NAVIGATION_DELAY_MS = 1_500L

        val bluetoothInactive: CallAudioRoute = VoiceCallScreenHarness.bluetoothRoute.copy(isActive = false)
    }
}
