package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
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
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [NoContactsMatchFilterState] — `plan-harness.md` §1, issue 168.
 *
 * The contacts tab has two "nothing here" states and the user has to be able to
 * tell them apart: this one is a filter problem, so it says so and hands back the
 * one action that fixes it. Pinning the filter-specific copy against the generic
 * `EmptyContactsState` copy is what keeps a mis-wired branch from silently
 * telling a filtered user they have no contacts at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NoContactsMatchFilterStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var clearFiltersCount = 0

    @Test
    fun showsFilterSpecificCopy_notTheGenericEmptyContactsCopy() {
        render()

        composeRule.onNodeWithText(NO_MATCHES_COPY, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText(GENERIC_EMPTY_COPY, substring = false).assertDoesNotExist()
    }

    @Test
    fun clearFiltersAction_firesTheCallbackExactlyOnce() {
        render()

        composeRule.onNodeWithText(CLEAR_COPY, substring = false).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the recovery action must clear the filters exactly once",
            1,
            clearFiltersCount,
        )
    }

    @Test
    fun clearFiltersIsTheOnlyAction_belowTheExplanation() {
        render()

        val action = composeRule.onNodeWithText(CLEAR_COPY, substring = false)
        val title = composeRule.onNodeWithText(NO_MATCHES_COPY, substring = false)
        val actionBounds = action.getUnclippedBoundsInRoot()
        val titleBounds = title.getUnclippedBoundsInRoot()

        assertTrue(
            "the recovery action ($actionBounds) must sit below the explanation ($titleBounds)",
            actionBounds.top >= titleBounds.bottom,
        )
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    private fun render() {
        composeRule.setContent {
            NoContactsMatchFilterState(
                onClearFilters = { clearFiltersCount++ },
            )
        }
    }

    companion object {
        private const val NO_MATCHES_COPY = "No contacts match your filters"
        private const val GENERIC_EMPTY_COPY = "No contacts yet"
        private const val CLEAR_COPY = "Clear filters"
    }
}
