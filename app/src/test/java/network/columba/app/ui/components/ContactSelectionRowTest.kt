package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B of the UI extraction harness for [ContactSelectionRow]: the one callback's
 * contract plus the states that decide what a contact picker looks like.
 *
 * The composable wires `onSelectionChanged` twice - once on the row's `clickable`
 * (with the state it must request already negated) and once straight through the
 * `Checkbox`. That duplication is the risk: a refactor that flips the negation, or a
 * modifier change that lets one tap reach both handlers, turns multi-select into a row
 * that never selects or selects twice. So every test here pins the exact boolean *and*
 * the exact number of invocations, and the checkbox tap is asserted as a single request
 * rather than "the box works".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactSelectionRowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private val selections = mutableListOf<Boolean>()

    @Test
    fun rowTapOnUnselectedContact_requestsSelection() {
        show(isSelected = false)

        composeTestRule.onNodeWithText("Alice").performClick()

        assertEquals("tapping the row must request the negated state", listOf(true), selections)
    }

    @Test
    fun rowTapOnSelectedContact_requestsDeselection() {
        show(isSelected = true)

        composeTestRule.onNodeWithText("Alice").performClick()

        assertEquals("tapping a selected row must request the cleared state", listOf(false), selections)
    }

    @Test
    fun checkboxTapOnUnselectedContact_requestsSelectionOnce() {
        show(isSelected = false)

        composeTestRule.onNode(isToggleable()).performClick()

        assertEquals(
            "the checkbox sits inside the row's clickable, so one tap must request the " +
                "new state exactly once, not toggle twice",
            listOf(true),
            selections,
        )
    }

    @Test
    fun checkboxTapOnSelectedContact_requestsDeselectionOnce() {
        show(isSelected = true)

        composeTestRule.onNode(isToggleable()).performClick()

        assertEquals(listOf(false), selections)
    }

    @Test
    fun unselectedRow_showsOffCheckboxAndItsName() {
        show(isSelected = false)

        composeTestRule.onNode(isToggleable()).assertIsOff()
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
    }

    @Test
    fun selectedRow_showsOnCheckbox() {
        show(isSelected = true)

        composeTestRule.onNode(isToggleable()).assertIsOn()
    }

    @Test
    fun avatarAndColorsDoNotLeakIntoTheSelectionContract() {
        // The row renders the profile icon between the checkbox and the name; a custom
        // icon must not shift which target a tap lands on, and must not add a second
        // toggle for the picker to trip over.
        composeTestRule.setContent {
            ContactSelectionRow(
                displayName = "Alice",
                destinationHash = DESTINATION_HASH,
                isSelected = false,
                onSelectionChanged = { selections.add(it) },
                iconName = "account",
                iconForegroundColor = "FFFFFF",
                iconBackgroundColor = "1E88E5",
            )
        }

        composeTestRule.onNode(isToggleable()).performClick()
        composeTestRule.onNodeWithText("Alice").performClick()

        assertEquals("both taps must still request the same state", listOf(true, true), selections)
    }

    private fun show(isSelected: Boolean) {
        composeTestRule.setContent {
            ContactSelectionRow(
                displayName = "Alice",
                destinationHash = DESTINATION_HASH,
                isSelected = isSelected,
                onSelectionChanged = { selections.add(it) },
            )
        }
    }

    private companion object {
        const val DESTINATION_HASH = "0f1e2d3c4b5a69788796a5b4c3d2e1f0"
    }
}
