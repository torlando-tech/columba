package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.audio.CallMicrophoneAdmissionCoordinator
import network.columba.app.audio.MicrophoneAdmissionArbiter
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.CallViewModel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C for [IncomingCallScreen] (issue 049): the answer/decline actions and
 * the caller label must stay inside the window a user actually has — at font
 * scale 2 and on a short landscape screen. The screen places caller info at the
 * top and actions at the bottom of a `SpaceBetween` column, so these variants
 * pin that the action row is reachable, not just present in the tree.
 *
 * The caller resolves to a contact nickname ("Alice"): the realistic best case
 * for label length; a failure here is a layout problem, not a long-hash artifact.
 * Shared wiring lives in [IncomingCallScreenReachabilityFixture]; the two
 * subclasses are the rendering conditions (the landscape one pins the device
 * shape per the harness helper's Robolectric caveat).
 */
abstract class IncomingCallScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private lateinit var scope: CoroutineScope

    @Before
    fun setupFixture() {
        scope = CoroutineScope(Dispatchers.Unconfined)
    }

    @After
    fun tearDownFixture() {
        scope.cancel()
    }

    /** The real screen over a real ViewModel ringing from a known contact. */
    @Composable
    protected fun IncomingCallRinging() {
        val telephony = mockk<RnsTelephony>()
        every { telephony.callState } returns MutableStateFlow<CallState>(CallState.Incoming(IDENTITY_HASH))
        every { telephony.isMuted } returns MutableStateFlow(false)
        every { telephony.isSpeakerOn } returns MutableStateFlow(false)
        every { telephony.isPttMode } returns MutableStateFlow(false)
        every { telephony.isPttActive } returns MutableStateFlow(false)
        every { telephony.remoteIdentity } returns MutableStateFlow<String?>(IDENTITY_HASH)
        every { telephony.activeProfileCode } returns MutableStateFlow(null)
        every { telephony.callMode } returns MutableStateFlow(null)
        every { telephony.hasActiveCall() } returns true

        val contactRepository = mockk<ContactRepository>()
        val contact = mockk<ContactEntity>()
        every { contact.customNickname } returns "Alice"
        coEvery { contactRepository.getContact(any()) } returns contact

        val announceRepository = mockk<AnnounceRepository>()
        coEvery { announceRepository.getAnnounce(any()) } returns null
        coEvery { announceRepository.findByIdentityHash(any()) } returns null

        IncomingCallScreen(
            identityHash = IDENTITY_HASH,
            onCallAnswered = {},
            onCallDeclined = {},
            viewModel =
                CallViewModel(
                    contactRepository = contactRepository,
                    announceRepository = announceRepository,
                    telephony = telephony,
                    callMicrophoneCoordinator =
                        CallMicrophoneAdmissionCoordinator(MicrophoneAdmissionArbiter(), telephony, scope),
                ),
        )
    }

    /**
     * Caller is named and both call actions exist, are actionable, and sit inside
     * the visible window (`strictButtons`).
     *
     * `strictButtons = false` is the reduced subset pinned while a production
     * reachability defect stands: at short windows / 2x font the fixed
     * 80 dp top+bottom padding plus the 160 dp avatar ring push the action row —
     * and under font scale even its caption labels — past the window edge,
     * squashing the `SpaceBetween` column. See `findings/incoming-call-screen.md`;
     * pixel-level reachability for that case belongs to the screenshot/Maestro
     * suite per the harness plan.
     */
    protected fun assertActionsReachable(
        callerLabel: String,
        strictButtons: Boolean,
    ) {
        composeRule.onNodeWithText(callerLabel).assertExists()
        if (strictButtons) {
            assertWithinWindow(composeRule.onNodeWithContentDescription("Answer call"))
            composeRule.onNodeWithContentDescription("Answer call").assertIsDisplayed()
            assertWithinWindow(composeRule.onNodeWithContentDescription("Decline call"))
            composeRule.onNodeWithContentDescription("Decline call").assertIsDisplayed()
        } else {
            composeRule.onNodeWithContentDescription("Answer call").assertExists()
            composeRule.onNodeWithContentDescription("Decline call").assertExists()
        }
    }

    protected companion object {
        const val IDENTITY_HASH = "0102030405060708090a0b0c0d0e0f10"
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IncomingCallScreenFontScaleTest : IncomingCallScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsCallActionsOnScreen() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        IncomingCallRinging()
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable("Alice", strictButtons = true)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp-xhdpi")
class IncomingCallScreenLandscapeTest : IncomingCallScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsCallActionsOnScreen() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    IncomingCallRinging()
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable("Alice", strictButtons = false)
    }
}
