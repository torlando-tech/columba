package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [SearchFilterSummary] and [SearchNoResultsState] (issue 038): the
 * chip quotes the live query with the plural match count and tapping it clears
 * the filter; a blank query renders nothing at all (the guard that keeps the
 * header empty); the count is omitted while unavailable; and the empty state
 * quotes the query and offers the one clearing action.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SearchFilterSummaryTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun chip_quotesQueryAndCount_andTappingClears() {
        var cleared = false
        composeRule.setContent {
            SearchFilterSummary(
                query = "nomad",
                matchCount = 3,
                onClearSearch = { cleared = true },
            )
        }

        composeRule.onNodeWithText("Filtering: \"nomad\"").assertIsDisplayed()
        composeRule.onNodeWithText("3 matches").assertIsDisplayed()

        composeRule.onNodeWithText("Filtering: \"nomad\"").performClick()

        assertTrue("tapping the filter chip must clear the filter", cleared)
    }

    @Test
    fun nullMatchCount_omitsTheCountLabel() {
        composeRule.setContent {
            SearchFilterSummary(
                query = "nomad",
                matchCount = null,
                onClearSearch = {},
            )
        }

        composeRule.onNodeWithText("Filtering: \"nomad\"").assertIsDisplayed()
        composeRule.onNodeWithText("3 matches").assertDoesNotExist()
    }

    @Test
    fun blankQuery_rendersNothing() {
        composeRule.setContent {
            SearchFilterSummary(
                query = "   ",
                matchCount = 3,
                onClearSearch = {},
            )
        }

        composeRule.onAllNodesWithText("Filtering", substring = true).assertCountEquals(0)
        composeRule.onNode(hasText("3 matches")).assertDoesNotExist()
    }

    @Test
    fun noResultsState_quotesQueryAndClearActionFires() {
        var cleared = false
        composeRule.setContent {
            SearchNoResultsState(
                titleRes = R.string.search_no_results_title_conversations,
                query = "nomad",
                onClearSearch = { cleared = true },
            )
        }

        composeRule.onNodeWithText("No conversations match \"nomad\"").assertIsDisplayed()
        composeRule
            .onNodeWithText("Try a different search, or clear it to see everything.")
            .assertIsDisplayed()

        composeRule.onNodeWithText("Clear search").performClick()

        assertTrue("the empty state's only action must clear the filter", cleared)
    }
}
