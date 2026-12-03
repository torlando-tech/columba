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
 * Nothing in this step scrolls: its root is `Box(modifier.fillMaxSize(), contentAlignment = Center)`
 * (`FlashProgressStep.kt:91-133`) and each of the three branches below it is a plain non-scrolling
 * `Column` (`:134-141`, `:237-244`, `:324-331`). In a window shorter than the branch, therefore, the
 * tail does not hide behind a fold the user could scroll: the Column is measured against what the
 * window leaves, so each child after the budget is spent is measured at zero height. That is the
 * failure mode this fixture's height floors exist to catch, and it is what the measurements below show
 * on unmodified production — unclipped boxes, dp in root coordinates.
 *
 * The 411x891dp phone frame [windowFrame] builds (the width and height a modern phone portrait has):
 * everything of every branch is whole, including the action, at both type sizes.
 *
 * ```
 *                        scale 1                                    scale 2 (effective ~1.7x)
 * flashing   title 269.5…301.5 h32                    195…243 h48
 *            '45%' 349.5…393.5 h44                    291…344 h53
 *            status 433.5…453.5 h20                   384…459 h75 (wraps)
 *            warning 513.5…545.5 h32                  519…615 h96
 *            Cancel 625.5…665.5 h40                   691…744.5 h53.5
 * reset      heading h32 / 291.5                       heading h48 / 196.5
 *            'Flashing complete!' h24                  h42
 *            status h20                                h75
 *            instructions h32 (1 line)                 h128 (wraps)
 *            button 603.5…643.5 h40                   689.5…743 h53.5
 * provisioning heading h32 / h48 · status h20 / h75 · note h32 / h96 · actions=0 in both
 * ```
 *
 * The same step in a 640x320dp short window, where the branch is taller than the frame:
 *
 * ```
 *                        scale 1                                    scale 2
 * flashing   title 112…144 h32 (whole)                112…160 h48 (whole)
 *            '45%' 192…236 h44 (whole)                208…240 h32 (whole, squeezed by the title)
 *            status h0                                h0
 *            warning h0                               h0
 *            Cancel 264…264 h0                        264…264 h0
 * reset      heading 112…144 h32, 'Flashing complete!' h24 / h32, status h8 / h0, note h0, button h0
 * provisioning heading h32 / h48, status h20 / h8, note h0
 * ```
 *
 * The collapsed rows are *inside* the frame — their top and bottom edges coincide at, e.g., `t264` —
 * so no displacement test sees them: only a height floor does. That is why [assertWholeInWindow] runs
 * the floor before the containment check and the overlap helper last, and why the layer-C runners stop
 * at the rows the table marks whole. The collapse of the cancel and reset actions is written up in
 * `.scratch/ui-extraction-harness/findings/flash-progress-step-collapses-its-actions-in-short-windows.md`;
 * asserting them unreachable here would bless it.
 *
 * [windowFrame] builds the frame rather than using `withWindowHeightDp` because that helper pins the
 * width at 640dp — the *landscape* half of the plan's "short and wide" condition — so a font-scale
 * variant rendered through it would be laid out 56% wider than a phone, and the extra width is exactly
 * what hides font-scale stranding (the same correction the sibling 108/109 runs made). Same mechanism,
 * same caveat: a `requiredSize` layout frame plus a matching [LocalConfiguration], not a resized
 * display, so the device shape still comes from the runner's `@Config(qualifiers = …)`. The frame keeps
 * the harness window tag (`withWindowHeightDp`'s private `HARNESS_WINDOW_TAG`, mirrored below because
 * it is not exported), so [assertWithinWindow] recognises it as the window instead of falling back to
 * the composition root, and `assertFrameIs` refuses a frame that is not the one the runner asked for.
 *
 * The runners are `FlashProgressStepFontScaleTest` / `FlashProgressStepLandscapeTest` — one class per
 * file, so CI's filename-based test-shard discovery selects them.
 */
abstract class FlashProgressStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Renders [step] at [scale] inside a [windowWidthDp]x[windowHeightDp] frame, then verifies the frame itself. */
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
     * [LocalConfiguration] so anything reading the window size sees the frame the assertions measure
     * against.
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
     * below measure the window they claim to characterize and not the host viewport.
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

    /**
     * The node's full measured box, at its full measured size, wholly inside the harness frame, and at
     * least [minHeightDp] tall.
     *
     * `getUnclippedBoundsInRoot` rather than the clipped `SemanticsNode.boundsInRoot`: clipped bounds
     * report a row that overflows as exactly the band it is visible in, and this step's rows collapse
     * to a zero-height point which both the clipped bounds and any overlap test accept. The floor is
     * checked first for the same reason: it is what turns "measured against zero remaining height" into
     * a failure with the right message. Every floor below sits between the healthy measurement quoted
     * in the class KDoc and the 0dp a collapsed row measures, so a `WithFontScale` that ignored its
     * argument, or a layout change that spends the window earlier, trips them.
     */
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
                "read and pressed at all, so this row has been squeezed out of the step",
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
        // Last, and deliberately: this only adds that the node's own lineage really does sit inside the
        // harness frame, and a row the collapsing Column squeezed to nothing stops overlapping it too.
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
