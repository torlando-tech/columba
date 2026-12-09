package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
 * Layer B for [SearchableTopAppBar] (issue 038): the search action fires
 * `onSearchToggle` in both directions (its content description flips between
 * Search and Close), typing reports through `onSearchQueryChange`, and the
 * clear icon is the guarded path — absent while the query is empty, present and
 * blanking once there is a query.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SearchableTopAppBarTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun searchAction_opensSearchViaToggle() {
        var toggles = 0
        renderBar(isSearching = false, searchQuery = "", onToggle = { toggles++ }) { }

        composeRule.onNodeWithContentDescription("Search").performClick()

        assertTrue("the collapsed bar's search action must fire onSearchToggle", toggles == 1)
        composeRule.onNodeWithText("Search...").assertDoesNotExist()
    }

    @Test
    fun closeAction_firesToggle_andNoClearIconWhileEmpty() {
        var toggles = 0
        renderBar(isSearching = true, searchQuery = "", onToggle = { toggles++ }) { }

        composeRule.onNodeWithContentDescription("Search").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        composeRule.onNodeWithText("Search...").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Close search").performClick()

        assertTrue("the expanded bar's close action must fire onSearchToggle", toggles == 1)
    }

    @Test
    fun typing_reportsQueryThroughCallback() {
        var latest = ""
        renderBar(isSearching = true, searchQuery = "", onToggle = {}) { latest = it }

        composeRule.onNode(hasSetTextAction()).performTextInput("nomad")

        assertEquals("typing must flow through onSearchQueryChange", "nomad", latest)
    }

    @Test
    fun clearIcon_appearsWithQuery_andBlanksIt() {
        var latest = "nomad"
        renderBar(isSearching = true, searchQuery = "nomad", onToggle = {}) { latest = it }

        composeRule.onNodeWithContentDescription("Clear search").performClick()

        assertEquals("the clear icon must report an empty query", "", latest)
    }

    private fun renderBar(
        isSearching: Boolean,
        searchQuery: String,
        onToggle: () -> Unit,
        onQueryChange: (String) -> Unit,
    ) {
        composeRule.setContent {
            SearchableTopAppBar(
                title = "Chats",
                subtitle = "12 conversations",
                isSearching = isSearching,
                searchQuery = searchQuery,
                onSearchQueryChange = onQueryChange,
                onSearchToggle = onToggle,
            )
        }
        composeRule.waitForIdle()
    }
}
