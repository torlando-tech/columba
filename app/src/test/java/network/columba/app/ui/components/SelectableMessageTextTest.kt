package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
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
 * presented: the caller's text verbatim (newlines included), and the scroll that
 * belongs to the TEXT inside the selection container rather than to the container
 * the caller styles. That placement is #920's design point — a container-level
 * scroll handler steals the drags that extend a selection, which is the only
 * reason this composable exists at all.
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
    fun bodyTallerThanTheCallerBounds_isScrollable() {
        val body = "Relay standing by.\n".repeat(40)

        composeRule.setContent {
            Box(modifier = Modifier.width(BODY_WIDTH_DP).height(BODY_HEIGHT_DP)) {
                SelectableMessageText(text = body)
            }
        }

        composeRule
            .onNodeWithText(body, substring = false)
            .assertIsDisplayed()
            .assert(hasScrollAction())
    }

    @Test
    fun theCallerModifierCarriesNoScrollAction_theTextDoes() {
        // `modifier` lands on the SelectionContainer; the scroll must stay on the
        // inner Text. Moving the scroll outward is the regression this pins: the
        // component still renders and still scrolls, but selection drags get
        // eaten by the scroll handler.
        val body = "Relay standing by.\n".repeat(40)

        composeRule.setContent {
            Box(modifier = Modifier.width(BODY_WIDTH_DP).height(BODY_HEIGHT_DP)) {
                SelectableMessageText(
                    text = body,
                    modifier = Modifier.testTag(SELECTION_CONTAINER_TAG),
                )
            }
        }

        val container = composeRule.onNodeWithTag(SELECTION_CONTAINER_TAG)
        container.assertIsDisplayed()
        container.assert(hasScrollAction().not())

        composeRule
            .onNodeWithText(body, substring = false)
            .assert(hasScrollAction())
    }

    companion object {
        private const val SELECTION_CONTAINER_TAG = "selection-container"
        private val BODY_WIDTH_DP = 280.dp
        private val BODY_HEIGHT_DP = 200.dp
    }
}
