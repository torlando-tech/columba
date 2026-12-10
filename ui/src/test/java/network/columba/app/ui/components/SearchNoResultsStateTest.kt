package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.withWindowHeightDp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [SearchNoResultsState] — `plan-harness.md` §1, issue 168.
 *
 * The state is shared by four surfaces, which each hand it their own title
 * resource, so the claims that matter are that the passed-in resource (not a
 * hard-coded one) is rendered with the live query substituted, and that its
 * single recovery action reaches the caller. The last claim pins the
 * `verticalScroll` the column carries so that action survives a short landscape
 * window — the reason the composable scrolls and reserves bottom-bar clearance.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SearchNoResultsStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var clearSearchCount = 0

    @Test
    fun conversationsSurface_quotesTheQueryInItsOwnTitle() {
        render(titleRes = R.string.search_no_results_title_conversations, query = "nomad")

        composeRule.onNodeWithText("No conversations match \"nomad\"", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText(HINT_COPY, substring = false).assertIsDisplayed()
    }

    @Test
    fun contactsSurface_usesTheTitleItWasGiven_notTheConversationsOne() {
        render(titleRes = R.string.search_no_results_title_contacts, query = "relay")

        composeRule.onNodeWithText("No contacts match \"relay\"", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("No conversations match \"relay\"", substring = false).assertDoesNotExist()
    }

    @Test
    fun clearAction_firesTheCallbackExactlyOnce() {
        render(titleRes = R.string.search_no_results_title_nodes, query = "nomad")

        composeRule.onNodeWithText(CLEAR_COPY, substring = false).performClick()
        composeRule.waitForIdle()

        assertEquals("the state's only action must clear the search exactly once", 1, clearSearchCount)
    }

    @Test
    fun shortWindow_keepsTheRecoveryActionReachableByScrolling() {
        // A short landscape window: the action must stay reachable, which is the
        // documented reason the column scrolls (and reserves bottom-bar clearance
        // after its last element). A column that stopped scrolling would leave the
        // action below the fold with no way to it.
        composeRule.setContent {
            withWindowHeightDp(SHORT_WINDOW_DP) {
                SearchNoResultsState(
                    titleRes = R.string.search_no_results_title_calls,
                    query = "nomad",
                    onClearSearch = { clearSearchCount++ },
                    modifier = Modifier.testTag(STATE_TAG),
                )
            }
        }

        val state = composeRule.onNodeWithTag(STATE_TAG)
        state.assert(hasScrollAction())

        // Scrolling offered is not scrolling done: bring the action fully on screen
        // and take it, so a column that scrolls but strands the button below the
        // fold still fails here.
        val action = composeRule.onNodeWithText(CLEAR_COPY, substring = false)
        action.performScrollTo()
        composeRule.waitForIdle()
        action.assertIsDisplayed()

        action.performClick()
        composeRule.waitForIdle()

        assertEquals("the recovery action must clear the search from a short window too", 1, clearSearchCount)
    }

    private fun render(
        titleRes: Int,
        query: String,
    ) {
        composeRule.setContent {
            SearchNoResultsState(
                titleRes = titleRes,
                query = query,
                onClearSearch = { clearSearchCount++ },
            )
        }
    }

    companion object {
        private const val CLEAR_COPY = "Clear search"
        private const val HINT_COPY = "Try a different search, or clear it to see everything."
        private const val STATE_TAG = "search-no-results-state"
        private const val SHORT_WINDOW_DP = 180
    }
}
