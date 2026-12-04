package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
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
 * [LoadingNetworkState] — `plan-harness.md` §1, issue 168.
 *
 * The announce tab's wait state. Same shape as the conversations one but a
 * different claim set: the copy here is the network's, and the two loading
 * states live in different screens, so pinning which string this one renders is
 * what keeps a swap of the two from going unnoticed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LoadingNetworkStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun showsTheNetworkLoadingCopyOnce() {
        composeRule.setContent {
            LoadingNetworkState()
        }

        composeRule.onNodeWithText(LOADING_COPY, substring = false).assertIsDisplayed()
    }

    @Test
    fun exposesAnIndeterminateIndicator_aboveTheCopy() {
        composeRule.setContent {
            LoadingNetworkState()
        }

        val indicator = composeRule.onNode(indeterminateProgress())
        indicator.assertIsDisplayed()

        val indicatorBounds = indicator.getUnclippedBoundsInRoot()
        val copyBounds = composeRule.onNodeWithText(LOADING_COPY, substring = false).getUnclippedBoundsInRoot()

        assertTrue(
            "the indicator ($indicatorBounds) must sit above the loading copy ($copyBounds)",
            indicatorBounds.bottom <= copyBounds.top,
        )
    }

    @Test
    fun laysItsContentInsideTheBoundsTheCallerGivesIt() {
        composeRule.setContent {
            LoadingNetworkState(modifier = Modifier.testTag(STATE_TAG))
        }

        val state = composeRule.onNodeWithTag(STATE_TAG)
        state.assertIsDisplayed()
        val stateBounds = state.getUnclippedBoundsInRoot()

        assertContains(stateBounds, composeRule.onNodeWithText(LOADING_COPY, substring = false).getUnclippedBoundsInRoot(), "loading copy")
        assertContains(stateBounds, composeRule.onNode(indeterminateProgress()).getUnclippedBoundsInRoot(), "indicator")
    }

    @Test
    fun offersNoTappableActionWhileLoading() {
        composeRule.setContent {
            LoadingNetworkState()
        }

        composeRule.onNodeWithText(LOADING_COPY, substring = false).assertIsDisplayed()
        composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .assertCountEquals(0)
    }

    private fun indeterminateProgress(): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)

    private fun assertContains(
        outer: DpRect,
        inner: DpRect,
        label: String,
    ) {
        assertTrue(
            "$label ($inner) must lie inside the state's own bounds ($outer)",
            inner.left >= outer.left &&
                inner.top >= outer.top &&
                inner.right <= outer.right &&
                inner.bottom <= outer.bottom,
        )
    }

    companion object {
        private const val LOADING_COPY = "Loading network..."
        private const val STATE_TAG = "loading-network-state"
    }
}
