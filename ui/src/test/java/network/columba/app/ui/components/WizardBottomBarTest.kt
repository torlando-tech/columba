package network.columba.app.ui.components

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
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
 * Layer B (interaction contract) for [WizardBottomBar], mounted on its own instead of through a
 * wizard screen (issue 164, `plan-harness.md` §1).
 *
 * `WizardComponentsTest` walks the bar's static states — a label renders, each guard disables the
 * button, a spinner shows while saving — but it mounts a fresh composition per case, so the
 * transition a wizard actually performs is invisible there: saving finishes and *the same* bar has
 * to give the action back. That hand-back, the exact dispatch count per tap, and the bar's own
 * layout contract (the action belongs at the trailing edge, where a one-handed user reaches for
 * it, inside the bar's own padding) are what this file pins.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WizardBottomBarTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The bar reads its saving flag through this, so a test can finish a save without remounting. */
    private val saving = mutableStateOf(false)

    @Test
    fun finishingASaveHandsTheActionBackToTheUser() {
        var clicks = 0
        render(isSaving = true, onButtonClick = { clicks++ })

        composeRule.onNodeWithText(BUTTON_LABEL).assertIsNotEnabled()
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertCountEquals(1)

        composeRule.runOnIdle { saving.value = false }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(BUTTON_LABEL).assertIsEnabled()
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertCountEquals(0)

        composeRule.onNodeWithText(BUTTON_LABEL).performClick()
        assertEquals("A finished save must leave a live action behind", 1, clicks)
    }

    @Test
    fun everyTapOnAnEnabledActionDispatchesItExactlyOnce() {
        var clicks = 0
        render(onButtonClick = { clicks++ })

        repeat(TAPS) { composeRule.onNodeWithText(BUTTON_LABEL).performClick() }

        assertEquals(
            "Each tap must advance the wizard exactly once — no swallowed tap, no double advance",
            TAPS,
            clicks,
        )
    }

    @Test
    fun anIdleBarCarriesNoSpinnerAndStillNamesTheAction() {
        render(isSaving = false)

        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertCountEquals(0)
        composeRule.onNodeWithText(BUTTON_LABEL).assertIsDisplayed()
    }

    @Test
    fun theActionSitsAtTheTrailingEdgeOfTheBarInsideItsPadding() {
        render(tagged = true)

        val bar = composeRule.onNodeWithTag(BAR_TAG).fetchSemanticsNode().boundsInRoot
        val action = composeRule.onNodeWithText(BUTTON_LABEL).fetchSemanticsNode().boundsInRoot
        val edgePaddingPx = BAR_EDGE_PADDING_DP * density

        assertEquals(
            "The action must stop at the bar's padded trailing edge, not run under it",
            bar.right - edgePaddingPx,
            action.right,
            TOLERANCE_PX,
        )
        assertTrue(
            "The action must sit in the trailing half of the bar, the step dots lead at the start: $action in $bar",
            action.left > bar.left + bar.width / 2f,
        )
    }

    private fun render(
        isSaving: Boolean = false,
        tagged: Boolean = false,
        onButtonClick: () -> Unit = {},
    ) {
        saving.value = isSaving
        composeRule.setContent {
            WizardBottomBar(
                currentStepIndex = 1,
                totalSteps = 3,
                buttonText = BUTTON_LABEL,
                canProceed = true,
                isSaving = saving.value,
                onButtonClick = onButtonClick,
                modifier = if (tagged) Modifier.testTag(BAR_TAG) else Modifier,
            )
        }
        composeRule.waitForIdle()
    }

    private val density: Float
        get() =
            ApplicationProvider
                .getApplicationContext<Application>()
                .resources.displayMetrics.density

    private companion object {
        const val BUTTON_LABEL = "Save"
        const val BAR_TAG = "wizard-bottom-bar"
        const val BAR_EDGE_PADDING_DP = 16f
        const val TAPS = 3
        const val TOLERANCE_PX = 2f
    }
}
