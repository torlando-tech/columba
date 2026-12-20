package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.rns.api.model.NodeType
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B of the UI extraction harness for [ContactFilterChips]: state in → UI out, and
 * every user-triggered callback with the argument it must receive.
 *
 * The row has two callbacks and one piece of real logic - the exclusive-selection rule
 * documented on the composable. `onTypesChange` is where a refactor can quietly change
 * the contract (replace instead of toggle, or forget the snap-back that gives the user a
 * way out of a filter), so each branch of that rule is pinned with the exact set the
 * host must receive, not just "a callback fired".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactFilterChipsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private var emittedTypes: Set<NodeType>? = null
    private var expandRequests = 0

    @Test
    fun expanded_inactiveTypeChipClick_selectsOnlyThatType() {
        show(selectedTypes = emptySet())

        composeTestRule.onNodeWithText("Sites").performClick()

        assertEquals("tapping a type chip must replace the filter with that type alone", setOf(NodeType.NODE), emittedTypes)
    }

    @Test
    fun expanded_otherTypeChipClick_replacesTheActiveFilterInsteadOfAddingToIt() {
        // Switching from one filter to another: starting with Peers selected, tapping
        // Sites must hand the host exactly NODE. An implementation that unions the
        // selection would keep Peers lit while the list narrowed to sites, and the
        // empty-start case above would not notice.
        show(selectedTypes = setOf(NodeType.PEER))

        composeTestRule.onNodeWithText("Sites").performClick()

        assertEquals(
            "switching types must emit the new type alone, not the old filter plus it",
            setOf(NodeType.NODE),
            emittedTypes,
        )
    }

    @Test
    fun expanded_activeTypeChipClick_snapsBackToAll() {
        // The guarded path: the active chip is also the way out of the filter. Without
        // this branch a user who taps their current filter has no way back.
        show(selectedTypes = setOf(NodeType.NODE))

        composeTestRule.onNodeWithText("Sites").performClick()

        assertEquals("tapping the active chip must restore the unfiltered set", emptySet<NodeType>(), emittedTypes)
    }

    @Test
    fun expanded_allChipClick_clearsAnActiveTypeFilter() {
        show(selectedTypes = setOf(NodeType.NODE))

        composeTestRule.onNodeWithText("All").performClick()

        assertEquals("the All chip is the explicit way out of a type filter", emptySet<NodeType>(), emittedTypes)
    }

    @Test
    fun expanded_multiTypeState_readsAsAll() {
        // The host can hand the row a multi-type set (state restored from a previous
        // screen). The composable documents that anything but a single type reads as All,
        // which is also what keeps contacts that never announced visible.
        show(selectedTypes = setOf(NodeType.PEER, NodeType.NODE))

        composeTestRule.onNodeWithText("All").assertIsSelected()
        composeTestRule.onNodeWithText("Peers").assertIsNotSelected()
        composeTestRule.onNodeWithText("Sites").assertIsNotSelected()
    }

    @Test
    fun collapsed_withActiveFilter_rendersPillInsteadOfChips() {
        show(selectedTypes = setOf(NodeType.NODE), expanded = false)

        composeTestRule.onNodeWithText("Filtering: ").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sites").assertIsDisplayed()
        composeTestRule.onNodeWithText("Peers").assertDoesNotExist()
    }

    @Test
    fun collapsed_pillClick_firesOnExpandRequest() {
        show(selectedTypes = setOf(NodeType.NODE), expanded = false)

        composeTestRule
            .onNodeWithContentDescription("Active filters: Sites. Tap to edit.")
            .performClick()

        assertEquals("tapping the pill must ask the host to expand the row", 1, expandRequests)
    }

    @Test
    fun collapsed_withoutActiveFilter_rendersNeitherChipsNorPill() {
        // Compact windows trade the row for list height, but only when no filter is
        // hiding contacts - an unfiltered collapsed row is invisible by design.
        show(selectedTypes = emptySet(), expanded = false)

        composeTestRule.onNodeWithText("Filtering: ").assertDoesNotExist()
        composeTestRule.onNodeWithText("All").assertDoesNotExist()
    }

    private fun show(
        selectedTypes: Set<NodeType>,
        expanded: Boolean = true,
    ) {
        composeTestRule.setContent {
            ContactFilterChips(
                selectedTypes = selectedTypes,
                onTypesChange = { emittedTypes = it },
                expanded = expanded,
                onExpandRequest = { expandRequests++ },
            )
        }
    }
}
