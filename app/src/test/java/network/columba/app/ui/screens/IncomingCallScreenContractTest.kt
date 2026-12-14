package network.columba.app.ui.screens
import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for the real [IncomingCallScreen] (issue 100): the screen is pure
 * state + callbacks, so this rig stands in for the :app binding — call state is
 * driven through a flow, and the answer/decline callbacks are recorded on the
 * rig. Answer runs the microphone permission flow, Decline reports through the
 * seam, and the host-navigation effects fire on call-state transitions.
 *
 * Deliberately *not* an extension of `IncomingCallScreenTest`: that suite
 * renders a test-local mirror composable rather than this screen, so it holds
 * no wiring this file can reuse (finding: `findings/incoming-call-screen.md`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IncomingCallScreenContractTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private lateinit var callStateFlow: MutableStateFlow<CallState>

    val answerCalls = mutableListOf<Unit>()
    val declineCalls = mutableListOf<Unit>()

    @Before
    fun setup() {
        callStateFlow = MutableStateFlow<CallState>(CallState.Incoming(IDENTITY_HASH))
    }

    @After
    fun tearDown() {
        answerCalls.clear()
        declineCalls.clear()
    }

    @Test
    fun decline_endsCallThroughTheSeam() {
        render()

        composeRule.onNodeWithContentDescription("Decline call").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, declineCalls.size)
        // the screen itself never navigates; the host does, on state change
        composeRule.onNodeWithContentDescription("Answer call").assertExists()
    }

    @Test
    fun answer_withMicPermissionAnswersCall() {
        grantMicPermission()
        render()

        composeRule.onNodeWithContentDescription("Answer call").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, answerCalls.size)
        composeRule.onNodeWithContentDescription("Answer call").assertExists()
    }

    @Test
    fun answer_withoutMicPermissionDoesNotAnswer() {
        render()

        composeRule.onNodeWithContentDescription("Answer call").performSemanticsAction(SemanticsActions.OnClick)

        // the deferral must be observable: Answer launches the system request for
        // RECORD_AUDIO rather than silently doing nothing
        val started = shadowOf(composeRule.activity).nextStartedActivityForResult
        assertNotNull("Answer with RECORD_AUDIO denied must launch the permission request", started)
        assertEquals(
            "android.content.pm.action.REQUEST_PERMISSIONS",
            started.intent.action,
        )
        val requested = started.intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")
        assertTrue(
            "the request must ask for RECORD_AUDIO, got ${requested?.contentToString()}",
            requested?.contentEquals(arrayOf(Manifest.permission.RECORD_AUDIO)) == true,
        )
        assertEquals(0, answerCalls.size)
        // the screen stays ringing: the permission flow defers, it does not answer silently
        composeRule.onNodeWithContentDescription("Answer call").assertExists()
    }

    @Test
    fun callBecomingActive_notifiesAnswered() {
        var answered = false
        render(onAnswered = { answered = true })

        callStateFlow.value = CallState.Active(IDENTITY_HASH)
        composeRule.waitForIdle()

        assertTrue("transition to an active call must notify the host via onCallAnswered", answered)
    }

    @Test
    fun callEnded_notifiesDeclined() {
        var declined = false
        render(onDeclined = { declined = true })

        callStateFlow.value = CallState.Ended
        composeRule.waitForIdle()
        // The decline notification lands 500 ms after the terminal state;
        // the effect's delay runs on the compose test scheduler.
        composeRule.mainClock.advanceTimeBy(600)
        composeRule.waitForIdle()

        assertTrue("a call ending before answer must notify the host via onCallDeclined", declined)
    }

    @Test
    fun callRejected_notifiesDeclined() {
        var declined = false
        render(onDeclined = { declined = true })

        callStateFlow.value = CallState.Rejected
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(600)
        composeRule.waitForIdle()

        assertTrue("a call rejected elsewhere must notify the host via onCallDeclined", declined)
    }

    private fun grantMicPermission() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    private fun render(
        onAnswered: () -> Unit = {},
        onDeclined: () -> Unit = {},
    ) {
        composeRule.setContent {
            MaterialTheme {
                val callState by callStateFlow.collectAsState()
                IncomingCallScreen(
                    identityHash = IDENTITY_HASH,
                    callState = callState,
                    peerName = null,
                    onAnswer = {
                        answerCalls += Unit
                    },
                    onDecline = {
                        declineCalls += Unit
                    },
                    onCallAnswered = onAnswered,
                    onCallDeclined = onDeclined,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val IDENTITY_HASH = "0102030405060708090a0b0c0d0e0f10"
    }
}
