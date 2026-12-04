package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [SelectableMessageText] — `plan-harness.md` §1, issue 168.
 *
 * The composable owns no callbacks, so its whole contract is how the body is
 * presented: the caller's text verbatim (newlines included), and a scroll axis
 * that belongs to the TEXT inside the [androidx.compose.foundation.text.SelectionContainer]
 * rather than to the container the caller styles. That placement is #920's
 * design point — a container-level scroll handler steals the drags that extend
 * a selection, which is the only reason this composable exists at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SelectableMessageTextTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun bodyRendersVerbatim_includingLineBreaks() {
        val body = "Standing by at the relay node.\nSignal is weak but readable."

        composeRule.setContent {
            SelectableMessageText(text = body)
        }

        composeRule.onNodeWithText(body, substring = false).assertIsDisplayed()
    }

    @Test
    fun bodyTallerThanTheCallerBounds_publishesScrollExtent() {
        // The extent, not merely the presence, of the axis: a body that fits
        // publishes a zero-extent range, so asserting presence alone would pass
        // on a component that cannot actually scroll.
        val body = "Relay standing by.\n".repeat(40)

        composeRule.setContent {
            Box(modifier = Modifier.width(BODY_WIDTH_DP).height(BODY_HEIGHT_DP)) {
                SelectableMessageText(text = body)
            }
        }

        val range =
            composeRule
                .onNodeWithText(body, substring = false)
                .fetchSemanticsNode("selectable message body")
                .config[SemanticsProperties.ScrollAxisRange]

        assertTrue(
            "a taller-than-bounds body must publish scroll extent, got maxValue=${range.maxValue}",
            range.maxValue > 0f,
        )
    }

    @Test
    fun theCallerModifierCarriesNoScrollAxis_theTextDoes() {
        // `modifier` lands on the SelectionContainer; the scroll must stay on the
        // inner Text. Moving the scroll outward is the regression this pins: the
        // component still renders and still scrolls, but selection drags get
        // eaten by the scroll handler.
        composeRule.setContent {
            Box(modifier = Modifier.width(BODY_WIDTH_DP).height(BODY_HEIGHT_DP)) {
                SelectableMessageText(
                    text = "Relay standing by.\n".repeat(40),
                    modifier = Modifier.testTag(SELECTION_CONTAINER_TAG),
                )
            }
        }

        val container = composeRule.onNodeWithTag(SELECTION_CONTAINER_TAG)
        container.assertIsDisplayed()

        assertTrue(
            "the SelectionContainer's own modifier chain must not carry the scroll axis",
            !container
                .fetchSemanticsNode("selection container")
                .config
                .contains(SemanticsProperties.ScrollAxisRange),
        )
    }

    companion object {
        private const val SELECTION_CONTAINER_TAG = "selection-container"
        private val BODY_WIDTH_DP = 280.dp
        private val BODY_HEIGHT_DP = 200.dp
    }
}
