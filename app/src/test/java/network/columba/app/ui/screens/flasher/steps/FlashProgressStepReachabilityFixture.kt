package network.columba.app.ui.screens.flasher.steps

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [FlashProgressStep] (issue 112).
 *
 * The step has no scroll container anywhere: its root is `Box(modifier.fillMaxSize(),
 * contentAlignment = Center)` (`FlashProgressStep.kt:91-95`) and each of the three branches below it
 * is a plain non-scrolling `Column` (`FlashProgressStep.kt:134-141`, `:237-244`, `:324-331`). A window
 * shorter than the branch therefore does not hide its tail behind a fold — the Box *centres* the
 * over-tall Column, so the overflow is split across both edges at once: the head of the step leaves
 * the frame through the top while the action leaves it through the bottom.
 *
 * Measured in this harness, unmodified production, unclipped bounds in dp against the frame node:
 *
 * ```
 * 411x891 phone frame, scale 2 (effective ~1.7x)
 *   frame                 …
 *
 * 640x320 short window, scale 1
 *   frame                 …
 * ```
 *
 * (The probe run that produced the floors below measured every row of these two frames; the numbers
 * are written into the runners' KDoc.)
 *
 * The frame is built here rather than with `withWindowHeightDp` because that helper pins the width to
 * 640dp, which is the *landscape* half of the plan's "short and wide" condition; the font-scale
 * variant needs the width a phone actually has, and both runners must assert containment against a
 * frame whose width they know. Same mechanism as the helper — a `requiredSize` layout frame plus a
 * matching [LocalConfiguration], not a resized display, so the device shape still comes from the
 * class' `@Config(qualifiers = …)`. The frame keeps the harness window tag (`withWindowHeightDp`'s
 * private `HARNESS_WINDOW_TAG`, mirrored below because it is not exported) so that the shared
 * [assertWithinWindow] recognises it as the window instead of falling back to the composition root.
 *
 * The assertions are unclipped four-edge containment plus a height floor, not the shared
 * [assertWithinWindow] overlap test: a row squeezed to zero height by a Box that centred an over-tall
 * Column, or a row whose top edge sits above the frame while its bottom is inside it, both "overlap"
 * the window. Containment catches the displaced row, the floor catches the collapsed one, and the
 * floors sit between the healthy and the collapsed measurements quoted in the runners, so a
 * `WithFontScale` that ignored its argument trips every one of them.
 *
 * The runners are `FlashProgressStepFontScaleTest` / `FlashProgressStepLandscapeTest` — one class per
 * file, so CI's filename-based test-shard discovery selects them.
 */
abstract class FlashProgressStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Renders [step] at [scale] inside a [widthDp]x[heightDp] frame, then verifies the frame itself. */
    protected fun renderInWindow(
        windowWidthDp: Int,
        windowHeightDp: Int,
        scale: Float,
        step: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            MaterialTheme {
                windowFrame(windowWidthDp, windowHeightDp) {
                    WithFontScale(scale) { step() }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIs(windowWidthDp, windowHeightDp)
    }

    /**
     * A frame of exactly [widthDp]x[heightDp] dp, forced through `requiredSize` and republished as
     * [LocalConfiguration] so anything reading the window size sees the same frame the assertions
     * measure against.
     */
    @Composable
    private fun windowFrame(
        widthDp: Int,
        heightDp: Int,
        content: @Composable () -> Unit,
    ) {
        val windowConfiguration =
            Configuration(LocalConfiguration.current).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
            }
        Box(
            modifier =
                Modifier
                    .requiredSize(widthDp.dp, heightDp.dp)
                    .testTag(WINDOW_TAG),
        ) {
            CompositionLocalProvider(LocalConfiguration provides windowConfiguration, content = content)
        }
    }

    /** The flashing branch: determinate bar, status message, warning card, and the cancel action. */
    @Composable
    protected fun FlashingState(
        progress: Int = FLASH_PROGRESS,
        message: String = FLASH_MESSAGE,
    ) {
        FlashProgressStep(
            progress = progress,
            message = message,
            showCancelConfirmation = false,
            onShowCancelConfirmation = {},
            onHideCancelConfirmation = {},
            onCancelFlash = {},
        )
    }

    /** The manual-reset branch: instructions, the reset note, and the step's only primary action. */
    @Composable
    protected fun ManualResetState(message: String = RESET_MESSAGE) {
        FlashProgressStep(
            progress = FLASH_PROGRESS,
            message = message,
            showCancelConfirmation = false,
            onShowCancelConfirmation = {},
            onHideCancelConfirmation = {},
            onCancelFlash = {},
            needsManualReset = true,
        )
    }

    /** The provisioning branch: indeterminate bar, status message, note. It has no action at all. */
    @Composable
    protected fun ProvisioningState(message: String = PROVISIONING_MESSAGE) {
        FlashProgressStep(
            progress = FLASH_PROGRESS,
            message = message,
            showCancelConfirmation = false,
            onShowCancelConfirmation = {},
            onHideCancelConfirmation = {},
            onCancelFlash = {},
            isProvisioning = true,
        )
    }

    /**
     * The frame the runner asked for really is this wide and this tall, so the containment assertions
     * below are measuring the window they claim to characterize and not the host viewport.
     */
    private fun assertFrameIs(
        windowWidthDp: Int,
        windowHeightDp: Int,
    ) {
        val frame = frameBounds()
        val width = (frame.right - frame.left).value
        val height = (frame.bottom - frame.top).value
        val widthOk =
            width in (windowWidthDp - FRAME_TOLERANCE_DP.value)..(windowWidthDp + FRAME_TOLERANCE_DP.value)
        val heightOk =
            height in (windowHeightDp - FRAME_TOLERANCE_DP.value)..(windowHeightDp + FRAME_TOLERANCE_DP.value)
        assertTrue(
            "the frame measures ${width}x${height}dp, not ${windowWidthDp}x${windowHeightDp}dp — the " +
                "containment assertions below would be measuring some other window",
            widthOk && heightOk,
        )
    }

    /** A text row, whole at its full measured size inside the frame, at least [minHeightDp] tall. */
    protected fun assertWholeInWindow(
        text: String,
        minHeightDp: Float,
    ) {
        assertWholeInWindow("'$text'", composeRule.onNodeWithText(text, substring = false), minHeightDp)
    }

    /**
     * The pressable node labelled [text] — located through its click action, so a stray caption with
     * the same words can never satisfy the assertion in place of the button a user has to hit.
     */
    protected fun assertActionWholeInWindow(
        text: String,
        minHeightDp: Float,
    ) {
        assertWholeInWindow(
            "the '$text' action",
            composeRule.onNode(hasText(text) and hasClickAction()),
            minHeightDp,
        )
    }

    private fun assertWholeInWindow(
        label: String,
        node: SemanticsNodeInteraction,
        minHeightDp: Float,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val frame = frameBounds()
        val height = (bounds.bottom - bounds.top).value
        assertTrue(
            "$label measures ${height}dp tall at $bounds; it needs at least ${minHeightDp}dp to be " +
                "read and pressed at all, so this row has been squeezed to nothing",
            height >= minHeightDp,
        )
        assertTrue(
            "$label at $bounds is not wholly inside the ${frameLabel()} $frame — it is either pushed " +
                "out of the window (nothing on this screen scrolls) or clipped by the window edge",
            bounds.left >= frame.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= frame.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= frame.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= frame.bottom + CONTAINMENT_TOLERANCE_DP,
        )
        // Last, and deliberately: a row the centring `Box` squeezed to zero height also stops
        // overlapping any window, so running the overlap check first would report the displacement
        // failure for a row that was actually squeezed away.
        assertWithinWindow(node)
    }

    private fun frameLabel(): String {
        val frame = frameBounds()
        return "${(frame.right - frame.left).value}x${(frame.bottom - frame.top).value}dp frame"
    }

    private fun frameBounds() = composeRule.onNodeWithTag(WINDOW_TAG).getUnclippedBoundsInRoot()

    companion object {
        protected const val FLASH_PROGRESS = 45
        protected const val FLASH_MESSAGE = "Erasing application region"
        protected const val RESET_MESSAGE = "Bootloader ready, waiting for the reset"
        protected const val PROVISIONING_MESSAGE = "Writing the identity keypair"

        /** Mirrors the private `HARNESS_WINDOW_TAG` in `ComposeUiHarness.kt`, which is not exported. */
        private const val WINDOW_TAG = "columba-ui-harness-window"

        /** Slack for the px→dp rounding of two independently computed edges. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Slack for the frame helper's own rounding when checking the window size. */
        private val FRAME_TOLERANCE_DP = 1.dp
    }
}
