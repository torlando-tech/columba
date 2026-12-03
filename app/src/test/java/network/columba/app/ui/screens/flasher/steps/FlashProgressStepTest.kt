package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [FlashProgressStep] (`.scratch/ui-extraction-harness/plan-harness.md` §5): all four
 * callbacks with their exclusivity, plus the state mapping the flasher screen actually drives them
 * from — the progress value onto the percentage label and the determinate bar, and the three-way
 * branch (`needsManualReset` > `isProvisioning` > flashing) that decides which action exists at all.
 *
 * The guarded half of the contract is the interesting one: [network.columba.app.ui.screens.flasher.RNodeFlasherScreen]
 * keeps the cancel affordance reachable only while bytes are being written, so while the device is
 * waiting for a manual reset there is exactly one pressable node (the reset button) and while it is
 * being provisioned there is none — the cancel callback cannot fire from those branches because the
 * step renders no control wired to it. [onCancelFlash] is likewise unreachable except through the
 * confirmation dialog, which is what the first two tests pin from both sides.
 *
 * Callbacks are recorded by hand into counters rather than mocked: every assertion states which
 * callback fired how often and which stayed silent, so a step that fired two of them on one tap
 * cannot pass (plan §0.5 — nothing here mocks the thing under test).
 *
 * Progress determinism: each test renders one fresh composition at one `progress`, so the bar publishes
 * that value directly and no assertion can depend on when it was read. The clamp above 100 is pinned
 * deliberately: the label keeps the number the caller passed while the bar saturates, which is
 * observable behaviour a rewrite could easily change.
 *
 * The class pins a phone-portrait screen qualifier so the frame matches a real device rather than the
 * harness default viewport; at 1x type every branch, including its action, fits that frame, so no test
 * needs to scroll.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class FlashProgressStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var showConfirmationCalls = 0
    private var hideConfirmationCalls = 0
    private var cancelFlashCalls = 0
    private var deviceResetCalls = 0

    @Test
    fun cancelRequestButton_reportsTheRequestAndNothingElse() {
        renderStep()
        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(1, showConfirmationCalls)
        assertEquals(0, hideConfirmationCalls)
        assertEquals(0, cancelFlashCalls)
        assertEquals(0, deviceResetCalls)
    }

    @Test
    fun dialogCancelButton_cancelsTheFlashAndKeepsTheDialogCallbacksSilent() {
        renderStep(showCancelConfirmation = true)
        composeRule.onNodeWithText("Cancel Flash").performClick()
        assertEquals(1, cancelFlashCalls)
        assertEquals(0, hideConfirmationCalls)
        assertEquals(0, showConfirmationCalls)
        assertEquals(0, deviceResetCalls)
    }

    @Test
    fun dialogContinueButton_hidesTheDialogAndNeverCancelsTheFlash() {
        renderStep(showCancelConfirmation = true)
        composeRule.onNodeWithText("Continue Flashing").performClick()
        assertEquals(1, hideConfirmationCalls)
        assertEquals(0, cancelFlashCalls)
        assertEquals(0, showConfirmationCalls)
        assertEquals(0, deviceResetCalls)
    }

    @Test
    fun resetButton_reportsTheResetAndNothingElse() {
        renderStep(needsManualReset = true)
        composeRule.onNodeWithText("I've Reset the Device").performClick()
        assertEquals(1, deviceResetCalls)
        assertEquals(0, showConfirmationCalls)
        assertEquals(0, hideConfirmationCalls)
        assertEquals(0, cancelFlashCalls)
    }

    @Test
    fun midProgress_rendersThePercentageLabelAndADeterminateBar() {
        renderStep(progress = 45)
        composeRule.onNodeWithText("45%").assertIsDisplayed()
        assertOneBarCurrent(0.45f)
    }

    @Test
    fun zeroProgress_rendersAnEmptyBarAndKeepsTheCancelAction() {
        renderStep(progress = 0)
        composeRule.onNodeWithText("0%").assertIsDisplayed()
        assertOneBarCurrent(0f)
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun progressAboveOneHundred_saturatesTheBarButKeepsTheCallersNumber() {
        renderStep(progress = 140)
        composeRule.onNodeWithText("140%").assertIsDisplayed()
        assertOneBarCurrent(1f)
    }

    @Test
    fun manualResetBranch_replacesTheProgressBarWithTheResetAction() {
        renderStep(needsManualReset = true)
        composeRule.onNodeWithText("I've Reset the Device").assertIsDisplayed()
        composeRule.onNodeWithText("Flashing Firmware").assertDoesNotExist()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        composeRule.onAllNodes(hasAnyProgressBar).assertCountEquals(0)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    @Test
    fun provisioningBranch_rendersAnIndeterminateBarAndNoPressableAction() {
        renderStep(isProvisioning = true)
        composeRule.onNodeWithText("Provisioning Device").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        composeRule.onNodeWithText("I've Reset the Device").assertDoesNotExist()
        composeRule.onAllNodes(hasAnyProgressBar).assertCountEquals(1)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun confirmationDialog_keepsTheFlashingBranchBehindItAndAddsExactlyTwoActions() {
        renderStep(showCancelConfirmation = true)
        composeRule.onNodeWithText("Flashing Firmware").assertExists()
        composeRule.onNodeWithText("Cancel Flashing?").assertExists()
        // The step's own cancel request plus the dialog's two buttons: nothing else is pressable.
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(3)
    }

    private fun renderStep(
        progress: Int = 45,
        message: String = "Erasing application region",
        showCancelConfirmation: Boolean = false,
        needsManualReset: Boolean = false,
        isProvisioning: Boolean = false,
    ) {
        composeRule.setContent {
            MaterialTheme {
                FlashProgressStep(
                    progress = progress,
                    message = message,
                    showCancelConfirmation = showCancelConfirmation,
                    onShowCancelConfirmation = { showConfirmationCalls++ },
                    onHideCancelConfirmation = { hideConfirmationCalls++ },
                    onCancelFlash = { cancelFlashCalls++ },
                    needsManualReset = needsManualReset,
                    isProvisioning = isProvisioning,
                    onDeviceReset = { deviceResetCalls++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Exactly one progress indicator, publishing [expected] as its current value — the mapping from the
     * step's `progress` parameter onto the accessibility tree, which is what a screen reader (and the
     * equivalence diff) reads.
     */
    private fun assertOneBarCurrent(expected: Float) {
        val bars = composeRule.onAllNodes(hasAnyProgressBar)
        assertEquals(
            "the flashing branch must render exactly one progress indicator",
            1,
            bars.fetchSemanticsNodes().size,
        )
        val config = bars[0].fetchSemanticsNode("the flash progress bar").config
        assertTrue(
            "the progress bar publishes no ProgressBarRangeInfo at all: $config",
            config.contains(SemanticsProperties.ProgressBarRangeInfo),
        )
        val range = config[SemanticsProperties.ProgressBarRangeInfo]
        assertTrue(
            "progress $expected renders as $range; the bar must publish the value the step was given",
            range.rangeInfo.currentValue == expected,
        )
    }
}

/**
 * Any node publishing a progress-bar range, determinate or not. `hasProgressBarRangeInfo()` needs the
 * exact range as an argument, which would make the counting assertions restate the expected value.
 */
private val hasAnyProgressBar =
    SemanticsMatcher("has a progress bar range") { node: SemanticsNode ->
        node.config.contains(SemanticsProperties.ProgressBarRangeInfo)
    }
