package network.columba.app.ui.components

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [CustomSettingsCard] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 171).
 *
 * `WizardComponentsTest` pins that the title, the description and the selected check render, and that a
 * tap on the title reaches `onClick`. This class pins what the wizard flows actually depend on and those
 * tests leave open: the card is ONE click target no matter which line you tap (the callback must not
 * depend on the title being the touch target), it stays clickable while unselected — that is the only way
 * a card gets selected — and its announced accessibility label is exactly the `Selected` check when
 * selected and nothing at all otherwise, so TalkBack reads title + description and no decorative icon.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CustomSettingsCardTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var clicks = 0

    private fun show(
        isSelected: Boolean,
        title: String = DEFAULT_TITLE,
        description: String = DEFAULT_DESCRIPTION,
    ) {
        clicks = 0
        composeRule.setContent {
            CustomSettingsCard(
                title = title,
                description = description,
                isSelected = isSelected,
                onClick = { clicks++ },
            )
        }
        composeRule.waitForIdle()
    }

    @Test
    fun customSettingsCard_tapOnDescriptionLine_firesOnClickOnce() {
        show(isSelected = false)

        composeRule.onNodeWithText(DEFAULT_DESCRIPTION).performClick()

        assertEquals("the card body is the click target, not just the title row", 1, clicks)
    }

    @Test
    fun customSettingsCard_tapOnSelectedCard_firesOnClickOnce() {
        show(isSelected = true)

        composeRule.onNodeWithText(DEFAULT_TITLE).performClick()

        assertEquals("a selected card stays clickable so re-tapping it is a no-op callback, not a dead zone", 1, clicks)
    }

    @Test
    fun customSettingsCard_unselected_exposesExactlyOneClickTarget() {
        show(isSelected = false)

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    @Test
    fun customSettingsCard_unselected_announcesNothingBeyondText() {
        show(isSelected = false)

        // The Tune icon is decorative (contentDescription = null): TalkBack must read title + description
        // and no icon label. The merged card node is what a screen reader actually speaks, so its
        // collected `ContentDescription` list has to be empty — counting matching nodes would still pass
        // for a label that only ever surfaces inside that merged node.
        assertEquals("an unselected card must announce no label at all", emptyList<String>(), spokenLabels())
    }

    @Test
    fun customSettingsCard_selected_announcesTheSelectedCheckAlone() {
        show(isSelected = true)

        val selectedLabel = context.getString(R.string.selected)
        assertEquals(
            "the Selected check is the only spoken label, so no other label may leak into the card",
            listOf(selectedLabel),
            spokenLabels(),
        )
        composeRule.onAllNodesWithContentDescription(selectedLabel).assertCountEquals(1)
    }

    @Test
    fun customSettingsCard_selectedState_doesNotDuplicateItsLabels() {
        show(isSelected = true)

        composeRule.onAllNodesWithText(DEFAULT_TITLE).assertCountEquals(1)
        composeRule.onAllNodesWithText(DEFAULT_DESCRIPTION).assertCountEquals(1)
    }

    /** Every label the merged (screen-reader-facing) card node collects from its whole subtree. */
    private fun spokenLabels(): List<String> =
        composeRule
            .onAllNodes(hasClickAction())[0]
            .fetchSemanticsNode()
            .config
            .getOrElse(SemanticsProperties.ContentDescription) { emptyList() }

    companion object {
        private const val DEFAULT_TITLE = "Custom Settings"
        private const val DEFAULT_DESCRIPTION = "Enter your own server details"
    }
}
