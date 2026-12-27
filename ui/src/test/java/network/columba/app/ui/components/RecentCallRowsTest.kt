package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.NewCallRecentDestination
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [RecentCallRows]: clicking a recent row
 * fires [onSelect] with that exact destination and no other row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RecentCallRowsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private val firstDestination =
        NewCallRecentDestination(
            hash = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
            label = "Relay Alpha",
        )

    private val secondDestination =
        NewCallRecentDestination(
            hash = "b1c2d3e4f5061728394a5b6c7d8e9f01",
            label = "Relay Beta",
        )

    @Test
    fun clickingSecondRecentRow_firesOnSelectWithExactlyThatDestination() {
        val selected = mutableListOf<NewCallRecentDestination>()
        composeTestRule.setContent {
            MaterialTheme {
                RecentCallRows(
                    destinations = listOf(firstDestination, secondDestination),
                    onSelect = { selected.add(it) },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(secondDestination.label).performClick()

        assertEquals(listOf(secondDestination), selected)
    }

    @Test
    fun clickingEachRecentRow_firesOnSelectWithTheMatchingDestinationInOrder() {
        val selected = mutableListOf<NewCallRecentDestination>()
        composeTestRule.setContent {
            MaterialTheme {
                RecentCallRows(
                    destinations = listOf(firstDestination, secondDestination),
                    onSelect = { selected.add(it) },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(firstDestination.label).performClick()
        composeTestRule.onNodeWithText(secondDestination.label).performClick()

        assertEquals(listOf(firstDestination, secondDestination), selected)
    }
}
