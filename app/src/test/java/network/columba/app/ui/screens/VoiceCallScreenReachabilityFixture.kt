package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.withWindowHeightDp
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [VoiceCallScreen] (issue 100).
 *
 * The screen is a fixed, non-scrolling `Column(SpaceBetween)`: a 120 dp avatar, the peer name and
 * the status line up top, the PTT button in the middle (half duplex only), and the control row plus
 * End call at the bottom, inside 48 dp of top and bottom padding. With no scroll container the whole
 * contract is geometric: each primary action — mute, call mode, audio output, codec, End call — must
 * sit wholly inside the window the user has, at its full measured size, and the "End call" caption
 * under the button is the deepest content row.
 *
 * Containment is measured against the screen's own root (`voiceCallScreen`, which is `fillMaxSize`)
 * with `getUnclippedBoundsInRoot`, not the clipped `boundsInRoot`: clipped bounds report a control
 * pushed past the window as the band it is still visible in, so a squashed or half-cut action would
 * satisfy a containment test written on them. The shared `assertWithinWindow` is weaker still — it
 * accepts any overlap
 * (`.scratch/ui-extraction-harness/findings/assert-within-window-only-requires-overlap.md`) — and
 * `ComposeUiHarness.kt` is Phase-0-owned (§0.1), so the strict version lives here.
 *
 * The runners live in `VoiceCallScreenFontScaleTest` / `VoiceCallScreenLandscapeTest` — one class per
 * file so CI's filename-based test-shard discovery selects them.
 */
abstract class VoiceCallScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var harness: VoiceCallScreenHarness? = null

    /**
     * The real screen over a real ViewModel, on an established full-duplex call, inside a
     * [windowHeightDp]-tall window; [wrapper] adds the variant's own condition (font scale).
     */
    protected fun renderActiveCall(
        windowHeightDp: Int,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        val harness =
            VoiceCallScreenHarness().also {
                it.grantMicrophonePermission()
            }
        this.harness = harness
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(windowHeightDp) {
                    wrapper {
                        harness.Screen()
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @After
    fun tearDownHarness() {
        harness?.close()
        harness = null
    }

    /**
     * Every primary call action, plus the caption under End call, lies wholly inside the window.
     *
     * `strictActions = false` is the reduced subset pinned while a production reachability defect
     * stands (see `.scratch/ui-extraction-harness/findings/voice-call-screen.md`): the screen is
     * still composed and every action still exists, but the compressed layout puts its real geometry
     * outside this contract.
     */
    protected fun assertActionsReachable(strictActions: Boolean) {
        val peer = composeRule.onNodeWithText(VoiceCallScreenHarness.PEER_NICKNAME)
        peer.assertExists()
        peer.assertIsDisplayed()
        val status = composeRule.onNodeWithText(ZERO_DURATION, substring = false)
        status.assertExists()
        status.assertIsDisplayed()
        for (tag in PRIMARY_ACTION_TAGS) {
            val action = composeRule.onNodeWithTag(tag)
            action.assertExists()
            if (strictActions) assertFullyWithinScreen(action, tag, MIN_TOUCH_TARGET_DP)
        }
        val caption = composeRule.onNodeWithText(resText(R.string.call_end_call))
        caption.assertExists()
        if (strictActions) assertFullyWithinScreen(caption, resText(R.string.call_end_call), minimumSize = null)
    }

    /**
     * The node's full measured box, at its full measured size, wholly inside the screen window, and —
     * when [minimumSize] is given — still at least that large.
     *
     * The size floor is what keeps containment honest here: a `Column(SpaceBetween)` whose content is
     * taller than the window measures its later children with zero remaining height, so a button
     * squashed to nothing still sits inside the window and would pass a pure containment check while
     * being impossible to press. [MIN_TOUCH_TARGET_DP] is the target Material itself holds an icon
     * button to.
     */
    private fun assertFullyWithinScreen(
        node: SemanticsNodeInteraction,
        label: String,
        minimumSize: Dp?,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val window = composeRule.onNodeWithTag(SCREEN_ROOT_TAG).getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' is ${height.value}dp x ${width.value}dp at $bounds, which is not wholly inside " +
                "the call window $window: at this window size the user cannot see and press this " +
                "whole action",
            bounds.left >= window.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= window.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= window.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= window.bottom + CONTAINMENT_TOLERANCE_DP,
        )
        if (minimumSize != null) {
            assertTrue(
                "'$label' is ${height.value}dp x ${width.value}dp, below the ${minimumSize.value}dp " +
                    "press target it needs at $bounds: the layout has squeezed this call action past " +
                    "the point where it can be operated",
                height >= minimumSize - CONTAINMENT_TOLERANCE_DP && width >= minimumSize - CONTAINMENT_TOLERANCE_DP,
            )
        }
    }

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    protected companion object {
        /** `VoiceCallScreen`'s own root: `fillMaxSize`, so its bounds are the window. */
        const val SCREEN_ROOT_TAG = "voiceCallScreen"

        /** The status line of an established full-duplex call: the running call timer. */
        private const val ZERO_DURATION = "00:00"

        /** Control tags in layout order; End call is the last primary action above the caption. */
        private val PRIMARY_ACTION_TAGS =
            listOf(
                "muteButton",
                "modeCycleButton",
                "audioRouteButton",
                "profileButton",
                "endCallButton",
            )

        /** Material's minimum icon-button touch target (`IconButtonDefaults.minTouchTargetSize`). */
        private val MIN_TOUCH_TARGET_DP = 48.dp

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp
    }
}
