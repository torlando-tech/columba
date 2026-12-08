package network.columba.app.ui.screens.flasher.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.FlasherStep
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B of the UI extraction harness for [FlasherStepIndicator].
 *
 * The component takes one input (`currentStep`) and no callbacks, and its completed / current /
 * future grammar is expressed only in animated colours and a paint-only connector overlay — none of
 * which is observable from a test (the reasons and the accessibility consequence are written up in
 * `.scratch/ui-extraction-harness/findings/flasher-step-indicator-state-is-paint-only.md`). What the
 * harness *can* pin, and what an extraction of this file could silently break, is the geometry that
 * makes the widget readable as a stepper at all:
 *  - the five step circles are numbered `1..5` and appear left to right in that order, so a
 *    re-ordered `steps` list cannot silently renumber the wizard;
 *  - the labels are the flasher's own strings, left to right in wizard order under those circles;
 *  - each label sits **below** its circle rather than beside it, which is the design the file's
 *    header comment promises and what keeps five labels legible in a 320 dp-wide column.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class FlasherStepIndicatorTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun circlesAreNumberedOneToFiveLeftToRight() {
        render()

        CIRCLE_NUMBERS.forEach { number ->
            composeRule.onNodeWithText(number).assertIsDisplayed()
        }
        val lefts = CIRCLE_NUMBERS.map { leftEdgeOf(it) }
        assertTrue(
            "The step circles must read left to right as ${CIRCLE_NUMBERS.joinToString()}, got " +
                lefts.map { it.toInt() }.joinToString(),
            // Strictly: equal edges (items stacked in a column) must not read as an order.
            lefts.zipWithNext().all { (left, right) -> left < right },
        )
    }

    @Test
    fun labelsNameTheStepsInWizardOrder() {
        render()

        LABELS.forEach { label ->
            composeRule.onNodeWithText(label).assertIsDisplayed()
        }
        val lefts = LABELS.map { leftEdgeOf(it) }
        assertTrue(
            "The label row must read ${LABELS.joinToString()} left to right, got " +
                lefts.map { it.toInt() }.joinToString(),
            // Strictly: equal edges (items stacked in a column) must not read as an order.
            lefts.zipWithNext().all { (left, right) -> left < right },
        )
    }

    @Test
    fun labelsSitBelowTheirCircles() {
        render()

        val circle = composeRule.onNodeWithText("1").fetchSemanticsNode().boundsInRoot
        val label = composeRule.onNodeWithText(LABELS.first()).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "The label row must sit under the circle row (circle bottom ${circle.bottom}, " +
                "label top ${label.top}) - the stepper reads as a row of numbered circles with " +
                "captions, not as one crowded line",
            label.top > circle.bottom,
        )
    }

    private fun leftEdgeOf(text: String): Float =
        composeRule
            .onNodeWithText(text)
            .fetchSemanticsNode()
            .boundsInRoot
            .left

    private fun render() {
        composeRule.setContent {
            MaterialTheme {
                FlasherStepIndicator(currentStep = FlasherStep.FIRMWARE_SELECTION)
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        val CIRCLE_NUMBERS = listOf("1", "2", "3", "4", "5")
        val LABELS = listOf("Device", "Detect", "Firmware", "Flash", "Done")
    }
}
