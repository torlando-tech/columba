package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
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
 * [LoadingConversationsState] — `plan-harness.md` §1, issue 168.
 *
 * No callbacks, one state, so the contract is what the wait renders and how it
 * is arranged: the indeterminate indicator (the live part — a static icon would
 * read as a finished or failed load) stacked above the loading copy, inside the
 * bounds the caller hands the state, and no action anywhere: a conversation list
 * that is still loading must not offer anything to tap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LoadingConversationsStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun showsTheLoadingCopyOnce() {
        composeRule.setContent {
            LoadingConversationsState()
        }

        composeRule.onNodeWithText(LOADING_COPY, substring = false).assertIsDisplayed()
    }

    @Test
    fun exposesAnIndeterminateIndicator_aboveTheCopy() {
        composeRule.setContent {
            LoadingConversationsState()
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
    fun keepsTheBoxTheCallerGivesIt_andCentresItsContentInside() {
        // ChatsScreen hands this state `Modifier.fillMaxSize().padding(...)` so the
        // wait is centred in the tab, and AnnounceStreamScreen does the same with
        // `fillParentMaxSize()`. Both halves are the contract: the state keeps the
        // box it is given instead of collapsing to its content, and centres the
        // spinner+copy block inside it — a state that top-aligned the block or
        // left-aligned the copy still passes a plain containment check.
        composeRule.setContent {
            LoadingConversationsState(
                modifier =
                    Modifier
                        .testTag(STATE_TAG)
                        .fillMaxWidth()
                        .height(BOX_HEIGHT_DP),
            )
        }

        val state = composeRule.onNodeWithTag(STATE_TAG)
        state.assertIsDisplayed()
        val box = state.getUnclippedBoundsInRoot()

        assertTrue(
            "the state must keep the box its caller sized: asked for ${BOX_HEIGHT_DP.value}, got ${(box.bottom - box.top).value}",
            kotlin.math.abs((box.bottom - box.top - BOX_HEIGHT_DP).value) < 1f,
        )

        val indicator = composeRule.onNode(indeterminateProgress()).getUnclippedBoundsInRoot()
        val copy = composeRule.onNodeWithText(LOADING_COPY, substring = false).getUnclippedBoundsInRoot()
        assertContains(box, indicator, "indicator")
        assertContains(box, copy, "loading copy")
        assertCentredInside(box, indicator, copy)
    }

    @Test
    fun offersNoTappableActionWhileLoading() {
        composeRule.setContent {
            LoadingConversationsState()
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

    /** The spinner+copy block must sit in the middle of the box, not against an edge. */
    private fun assertCentredInside(
        box: DpRect,
        indicator: DpRect,
        copy: DpRect,
    ) {
        val gapAbove = minOf(indicator.top, copy.top) - box.top
        val gapBelow = box.bottom - maxOf(indicator.bottom, copy.bottom)
        assertTrue(
            "the spinner/copy block must be vertically centred in its box (above=$gapAbove, below=$gapBelow)",
            gapAbove > 8.dp && kotlin.math.abs((gapAbove - gapBelow).value) < 4f,
        )

        val copyCentre = (copy.left + copy.right) / 2f
        val boxCentre = (box.left + box.right) / 2f
        assertTrue(
            "the loading copy must be horizontally centred in its box (copy=$copyCentre, box=$boxCentre)",
            kotlin.math.abs((copyCentre - boxCentre).value) < 4f,
        )
    }

    companion object {
        private const val LOADING_COPY = "Loading conversations..."
        private const val STATE_TAG = "loading-conversations-state"
        private val BOX_HEIGHT_DP = 240.dp
    }
}
