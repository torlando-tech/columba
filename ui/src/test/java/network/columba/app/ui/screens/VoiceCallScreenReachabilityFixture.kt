package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.components.LocalWindowSize
import network.columba.app.test.withWindowHeightDp
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [VoiceCallScreen] (issue 100).
 *
 * The screen is a `FullScreenScreen`: a weighted, scrollable top block (avatar, peer name, status
 * line), a center block (PTT, half duplex only, dropped in short windows), and the control row
 * plus End call at the bottom. The top block can clip its content (the controls stay whole), so the
 * contract asserted here is geometric: each primary action — mute, call mode, audio output, profile,
 * End call — must sit wholly inside the window the user has, at its full measured size, and the
 * "End call" caption under the button is the deepest content row.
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
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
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
                    // `MainActivity` publishes the real window size class, so the
                    // screen's short-window branch runs here too (see
                    // AnnounceStreamScreenLandscapeTest). Without this the screen
                    // reads the default phone-portrait class and renders the
                    // full-size layout into a short frame.
                    CompositionLocalProvider(
                        LocalWindowSize provides WindowSizeClass.calculateFromSize(
                            DpSize(WINDOW_WIDTH_DP.dp, windowHeightDp.dp),
                        ),
                    ) {
                        wrapper {
                            harness.Screen()
                        }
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
     * The screen keeps its controls whole in a short window (the weighted top block absorbs what
     * the controls leave), so the full contract holds in every frame: the call is named and the
     * timer is on screen, and each action sits wholly inside the window at its full measured size.
     */
    protected fun assertActionsReachable() {
        val peer = composeRule.onNodeWithText(VoiceCallScreenHarness.PEER_NICKNAME)
        peer.assertExists()
        peer.assertIsDisplayed()
        val status = composeRule.onNodeWithText(ZERO_DURATION, substring = false)
        status.assertExists()
        status.assertIsDisplayed()
        for (tag in PRIMARY_ACTION_TAGS) {
            val action = composeRule.onNodeWithTag(tag)
            action.assertExists()
            assertFullyWithinScreen(action, tag, MIN_TOUCH_TARGET_DP)
        }
        val caption = composeRule.onNodeWithText(resText(R.string.call_end_call))
        caption.assertExists()
        assertFullyWithinScreen(caption, resText(R.string.call_end_call), minimumSize = null)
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

        // Matches the harness window width (see ComposeUiHarness).
        private const val WINDOW_WIDTH_DP = 640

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
