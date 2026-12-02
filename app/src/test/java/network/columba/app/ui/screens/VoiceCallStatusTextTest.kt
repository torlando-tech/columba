package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.CallInitiationFailure
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [voiceCallStatusText] and [messageResource]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The helper takes the call state, the last initiation failure, the PTT flags and
 * the already-formatted duration, and returns the single line the call UI shows.
 * Its contract is a total function over those inputs, so each test renders one
 * input combination and asserts which label appears and which adjacent labels it
 * could have been confused with: the failure override, the PTT gating that applies
 * only to an active call, the duration passthrough, and the fallback for states
 * the helper does not name.
 *
 * [CallState.Incoming] deliberately falls into the "Calling…" fallback, which is
 * what the screen would show for an incoming call. That is recorded here as
 * behavior, not endorsement — see the issue file for the finding.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallStatusTextTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun connectingCall_reportsConnecting() {
        renderStatus(callState = CallState.Connecting(IDENTITY))
        assertStatusText(
            expectedRes = R.string.call_status_connecting,
            forbiddenRes = intArrayOf(R.string.call_status_ringing, R.string.call_status_calling),
        )
    }

    @Test
    fun ringingCall_reportsRinging() {
        renderStatus(callState = CallState.Ringing(IDENTITY))
        assertStatusText(
            expectedRes = R.string.call_status_ringing,
            forbiddenRes = intArrayOf(R.string.call_status_calling, R.string.call_status_connecting),
        )
    }

    @Test
    fun activeCallWithoutPtt_reportsTheFormattedDuration() {
        renderStatus(callState = CallState.Active(IDENTITY))
        composeRule.onNodeWithText(ACTIVE_DURATION).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.call_status_transmitting)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.call_status_listening)).assertDoesNotExist()
    }

    @Test
    fun activePttCallWithPushToTalkHeld_reportsTransmitting() {
        renderStatus(
            callState = CallState.Active(IDENTITY),
            isPttMode = true,
            isPttActive = true,
        )
        assertStatusText(
            expectedRes = R.string.call_status_transmitting,
            forbiddenRes = intArrayOf(R.string.call_status_listening),
        )
        composeRule.onNodeWithText(ACTIVE_DURATION).assertDoesNotExist()
    }

    @Test
    fun activePttCallWithPushToTalkReleased_reportsListening() {
        renderStatus(
            callState = CallState.Active(IDENTITY),
            isPttMode = true,
            isPttActive = false,
        )
        assertStatusText(
            expectedRes = R.string.call_status_listening,
            forbiddenRes = intArrayOf(R.string.call_status_transmitting),
        )
        composeRule.onNodeWithText(ACTIVE_DURATION).assertDoesNotExist()
    }

    @Test
    fun activeCallWithoutPtt_ignoresTheHeldPushToTalkFlag() {
        renderStatus(
            callState = CallState.Active(IDENTITY),
            isPttMode = false,
            isPttActive = true,
        )
        composeRule.onNodeWithText(ACTIVE_DURATION).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.call_status_transmitting)).assertDoesNotExist()
    }

    @Test
    fun pushToTalkFlagsDoNotRelabelAConnectingCall() {
        renderStatus(
            callState = CallState.Connecting(IDENTITY),
            isPttMode = true,
            isPttActive = true,
        )
        assertStatusText(
            expectedRes = R.string.call_status_connecting,
            forbiddenRes = intArrayOf(R.string.call_status_transmitting, R.string.call_status_listening),
        )
    }

    @Test
    fun busyLine_reportsLineBusy() {
        renderStatus(callState = CallState.Busy)
        assertStatusText(
            expectedRes = R.string.call_status_busy,
            forbiddenRes = intArrayOf(R.string.call_status_rejected),
        )
    }

    @Test
    fun rejectedCall_reportsCallRejected() {
        renderStatus(callState = CallState.Rejected)
        assertStatusText(
            expectedRes = R.string.call_status_rejected,
            forbiddenRes = intArrayOf(R.string.call_status_busy),
        )
    }

    @Test
    fun endedCall_reportsCallEnded() {
        renderStatus(callState = CallState.Ended)
        assertStatusText(
            expectedRes = R.string.call_status_ended,
            forbiddenRes = intArrayOf(R.string.call_status_calling),
        )
    }

    @Test
    fun idleCall_reportsCalling() {
        renderStatus(callState = CallState.Idle)
        assertStatusText(
            expectedRes = R.string.call_status_calling,
            forbiddenRes = intArrayOf(R.string.call_status_ended, R.string.call_status_ringing),
        )
    }

    @Test
    fun incomingCall_fallsBackToTheCallingLabel() {
        renderStatus(callState = CallState.Incoming(IDENTITY))
        assertStatusText(
            expectedRes = R.string.call_status_calling,
            forbiddenRes = intArrayOf(R.string.call_status_ringing),
        )
    }

    @Test
    fun initiationFailureReplacesTheStateLabel() {
        renderStatus(
            callState = CallState.Connecting(IDENTITY),
            initiationFailure = CallInitiationFailure.SERVICE_FAILURE,
        )
        assertStatusText(
            expectedRes = R.string.call_error_service_failure,
            forbiddenRes = intArrayOf(R.string.call_status_connecting),
        )
    }

    @Test
    fun initiationFailureReplacesThePushToTalkLabel() {
        renderStatus(
            callState = CallState.Active(IDENTITY),
            initiationFailure = CallInitiationFailure.MICROPHONE_PERMISSION_DENIED,
            isPttMode = true,
            isPttActive = true,
        )
        assertStatusText(
            expectedRes = R.string.call_error_microphone_permission,
            forbiddenRes = intArrayOf(R.string.call_status_transmitting, R.string.call_status_listening),
        )
        composeRule.onNodeWithText(ACTIVE_DURATION).assertDoesNotExist()
    }

    @Test
    fun initiationFailureReplacesTheFormattedDuration() {
        renderStatus(
            callState = CallState.Active(IDENTITY),
            initiationFailure = CallInitiationFailure.BLOCKED_IDENTITY,
        )
        assertStatusText(
            expectedRes = R.string.call_error_blocked_identity,
            forbiddenRes = intArrayOf(R.string.call_status_calling),
        )
        composeRule.onNodeWithText(ACTIVE_DURATION).assertDoesNotExist()
    }

    @Test
    fun everyInitiationFailureMapsToItsOwnMessage() {
        val expected =
            mapOf(
                CallInitiationFailure.INVALID_IDENTITY to R.string.call_error_invalid_identity,
                CallInitiationFailure.LOCAL_IDENTITY_CHANGED to R.string.call_error_local_identity_changed,
                CallInitiationFailure.REMOTE_IDENTITY_UNAVAILABLE to R.string.call_error_remote_identity_unavailable,
                CallInitiationFailure.BLOCKED_IDENTITY to R.string.call_error_blocked_identity,
                CallInitiationFailure.TELEPHONY_DESTINATION_UNAVAILABLE to R.string.call_error_destination_unavailable,
                CallInitiationFailure.MICROPHONE_PERMISSION_DENIED to R.string.call_error_microphone_permission,
                CallInitiationFailure.SERVICE_FAILURE to R.string.call_error_service_failure,
            )

        assertEquals(expected, CallInitiationFailure.entries.associateWith { it.messageResource() })
        assertEquals(
            "two initiation failures resolve to the same user-facing message",
            expected.size,
            expected.values
                .map { resText(it) }
                .distinct()
                .size,
        )
    }

    private fun renderStatus(
        callState: CallState,
        initiationFailure: CallInitiationFailure? = null,
        isPttMode: Boolean = false,
        isPttActive: Boolean = false,
        formattedDuration: String = ACTIVE_DURATION,
    ) {
        composeRule.setContent {
            MaterialTheme {
                Text(
                    voiceCallStatusText(
                        callState = callState,
                        initiationFailure = initiationFailure,
                        isPttMode = isPttMode,
                        isPttActive = isPttActive,
                        formattedDuration = formattedDuration,
                    ),
                )
            }
        }
    }

    private fun assertStatusText(
        expectedRes: Int,
        forbiddenRes: IntArray,
    ) {
        composeRule.onNodeWithText(resText(expectedRes)).assertIsDisplayed()
        forbiddenRes.forEach { forbidden ->
            composeRule.onNodeWithText(resText(forbidden)).assertDoesNotExist()
        }
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val IDENTITY = "a1b2c3d4"
        const val ACTIVE_DURATION = "01:23"
    }
}
