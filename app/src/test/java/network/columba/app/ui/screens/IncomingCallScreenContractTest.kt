package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.audio.CallMicrophoneAdmissionCoordinator
import network.columba.app.audio.MicrophoneAdmissionArbiter
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.CallViewModel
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
 * Layer B for the real [IncomingCallScreen] (issue 049): the screen's whole
 * callback surface runs through a real [CallViewModel] over a stubbed
 * `RnsTelephony` — Decline ends the call through the telephony seam; Answer is
 * gated on the microphone permission (granted → `answerCall`, denied → the
 * permission flow starts and nothing is answered); and the state machine drives
 * navigation (`Active` → answered, `Ended`/`Rejected` → declined) which is what
 * the hosting activity observes.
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

    private lateinit var telephony: RnsTelephony
    private lateinit var contactRepository: ContactRepository
    private lateinit var announceRepository: AnnounceRepository
    private lateinit var callStateFlow: MutableStateFlow<CallState>
    private lateinit var scope: CoroutineScope
    private lateinit var viewModel: CallViewModel

    @Before
    fun setup() {
        telephony = mockk()
        callStateFlow = MutableStateFlow<CallState>(CallState.Incoming(IDENTITY_HASH))
        scope = CoroutineScope(Dispatchers.Unconfined)

        every { telephony.callState } returns callStateFlow
        every { telephony.isMuted } returns MutableStateFlow(false)
        every { telephony.isSpeakerOn } returns MutableStateFlow(false)
        every { telephony.isPttMode } returns MutableStateFlow(false)
        every { telephony.isPttActive } returns MutableStateFlow(false)
        every { telephony.remoteIdentity } returns MutableStateFlow<String?>(IDENTITY_HASH)
        every { telephony.activeProfileCode } returns MutableStateFlow(null)
        every { telephony.callMode } returns MutableStateFlow(null)
        every { telephony.hasActiveCall() } returns true
        coEvery { telephony.answerCall() } returns Result.success(Unit)
        coEvery { telephony.hangupCall() } returns Unit
        coEvery { telephony.setEnded() } returns Unit
        coEvery { telephony.getCallAudioRoutes() } returns Result.success(emptyList())

        contactRepository = mockk()
        announceRepository = mockk()
        coEvery { contactRepository.getContact(any()) } returns null
        coEvery { announceRepository.getAnnounce(any()) } returns null
        coEvery { announceRepository.findByIdentityHash(any()) } returns null

        viewModel =
            CallViewModel(
                contactRepository = contactRepository,
                announceRepository = announceRepository,
                telephony = telephony,
                callMicrophoneCoordinator =
                    CallMicrophoneAdmissionCoordinator(MicrophoneAdmissionArbiter(), telephony, scope),
            )
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun decline_endsCallThroughTelephony() {
        render()

        composeRule.onNodeWithContentDescription("Decline call").performSemanticsAction(SemanticsActions.OnClick)

        coVerify { telephony.hangupCall() }
        coVerify { telephony.setEnded() }
        // the screen itself never navigates; the host does, on state change
        composeRule.onNodeWithContentDescription("Answer call").assertExists()
    }

    @Test
    fun answer_withMicPermissionAnswersCall() {
        grantMicPermission()
        render()

        composeRule.onNodeWithContentDescription("Answer call").performSemanticsAction(SemanticsActions.OnClick)

        coVerify(exactly = 1) { telephony.answerCall() }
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
        coVerify(exactly = 0) { telephony.answerCall() }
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
                IncomingCallScreen(
                    identityHash = IDENTITY_HASH,
                    onCallAnswered = onAnswered,
                    onCallDeclined = onDeclined,
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val IDENTITY_HASH = "0102030405060708090a0b0c0d0e0f10"
    }
}
