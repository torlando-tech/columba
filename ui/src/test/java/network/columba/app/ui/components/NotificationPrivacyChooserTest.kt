package network.columba.app.ui.components

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.model.NotificationPrivacyLevel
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
 * UI tests for [NotificationPrivacyChooser], shared by Notification Settings and onboarding.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationPrivacyChooserTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun chooser_displaysEveryLevel() {
        composeTestRule.setContent {
            NotificationPrivacyChooser(
                selected = NotificationPrivacyLevel.FULL,
                onSelect = {},
            )
        }

        NotificationPrivacyLevel.entries.forEach { level ->
            composeTestRule.onNodeWithText(context.getString(level.displayNameRes)).assertIsDisplayed()
        }
    }

    @Test
    fun chooser_clickingLevelReportsThatLevel() {
        val selected = mutableStateOf(NotificationPrivacyLevel.FULL)
        composeTestRule.setContent {
            NotificationPrivacyChooser(
                selected = selected.value,
                onSelect = { selected.value = it },
            )
        }

        composeTestRule.onNodeWithText("No name or message").performClick()

        assertEquals(NotificationPrivacyLevel.NONE, selected.value)
    }

    @Test
    fun chooser_whenDisabledClicksAreIgnored() {
        val changes = mutableListOf<NotificationPrivacyLevel>()
        composeTestRule.setContent {
            NotificationPrivacyChooser(
                selected = NotificationPrivacyLevel.FULL,
                onSelect = { changes.add(it) },
                enabled = false,
            )
        }

        composeTestRule.onNodeWithText("Name only").performClick()

        assertTrue("Disabled chooser must not emit a selection", changes.isEmpty())
    }

    @Test
    fun chooser_marksOnlyTheSelectedLevelAsSelected() {
        val selected = mutableStateOf(NotificationPrivacyLevel.FULL)
        composeTestRule.setContent {
            NotificationPrivacyChooser(
                selected = selected.value,
                onSelect = { selected.value = it },
            )
        }

        // One merged node per selectable row (the child radio merges into it).
        val radios =
            composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        radios[0].assertIsSelected()
        radios[1].assertIsNotSelected()
        radios[2].assertIsNotSelected()

        composeTestRule.onNodeWithText("No name or message").performClick()

        radios[0].assertIsNotSelected()
        radios[1].assertIsNotSelected()
        radios[2].assertIsSelected()
    }
}
