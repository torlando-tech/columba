package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [MessagePrivacyCard] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 171).
 *
 * [NotificationPrivacyChooserTest] covers the chooser's own rows; [NotificationSettingsScreenTest] drives
 * this card through the production ViewModel. What is left, and what the screen depends on, is the card's
 * own forwarding and gating: the level a row reports is the level that row renders, in declaration order,
 * exactly once; and `enabled` reaches the chooser, because the screen hands it `state.notificationsEnabled`
 * — a card that ignored it would let a user pick a privacy level while every notification is switched off,
 * and would show an actionable control that the rest of the screen has disabled.
 *
 * `@Config(qualifiers = "w411dp-h891dp")` renders the card in the 411x835dp viewport (`ComposeUiHarness`)
 * instead of the ~470x320dp default, so the body paragraph plus the three radio rows are laid out and
 * clickable rather than clipped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class MessagePrivacyCardTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every level the card reported to its caller, in order. */
    private val reported = mutableListOf<NotificationPrivacyLevel>()

    private fun show(
        enabled: Boolean,
        privacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.NAME_ONLY,
    ) {
        reported.clear()
        composeRule.setContent {
            MessagePrivacyCard(
                enabled = enabled,
                privacyLevel = privacyLevel,
                onPrivacyLevelChange = { reported += it },
            )
        }
        composeRule.waitForIdle()
    }

    private val radios get() = composeRule.onAllNodes(hasRole(Role.RadioButton) and hasClickAction())

    private fun radioAt(index: Int) = radios[index]

    @Test
    fun messagePrivacyCard_rendersTitleBodyAndIconLabel() {
        show(enabled = true)

        composeRule.onNodeWithText(res(R.string.message_privacy_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.message_privacy_body)).assertExists()
        composeRule.onNodeWithText(res(NotificationPrivacyLevel.FULL.displayNameRes)).assertIsDisplayed()
    }

    @Test
    fun messagePrivacyCard_marksOnlyTheRenderedLevelSelected() {
        show(enabled = true, privacyLevel = NotificationPrivacyLevel.NAME_ONLY)

        radios.assertCountEquals(LEVEL_COUNT)
        radioAt(LEVEL_NAME_ONLY).assertIsSelected()
        radioAt(LEVEL_FULL).assertIsNotSelected()
        radioAt(LEVEL_NONE).assertIsNotSelected()
    }

    @Test
    fun messagePrivacyCard_eachRowReportsItsOwnLevelInDeclarationOrder() {
        show(enabled = true, privacyLevel = NotificationPrivacyLevel.FULL)

        (0 until LEVEL_COUNT).forEach { radioAt(it).performClick() }

        assertEquals(
            "a row must report the level it renders — a cross-wired row would persist a different privacy " +
                "level from the one the user tapped",
            listOf(
                NotificationPrivacyLevel.FULL,
                NotificationPrivacyLevel.NAME_ONLY,
                NotificationPrivacyLevel.NONE,
            ),
            reported,
        )
    }

    @Test
    fun messagePrivacyCard_enabledLevelsAreActionable() {
        show(enabled = true)

        composeRule.onAllNodes(hasRole(Role.RadioButton) and isEnabled()).assertCountEquals(LEVEL_COUNT)
    }

    @Test
    fun messagePrivacyCard_disabledForwardsNothing() {
        show(enabled = false, privacyLevel = NotificationPrivacyLevel.FULL)

        // Each merged radio-row node carries the [Disabled] marker, so no radio-role node stays enabled.
        composeRule.onAllNodes(hasRole(Role.RadioButton) and isEnabled()).assertCountEquals(0)
        (0 until LEVEL_COUNT).forEach { composeRule.onAllNodes(hasRole(Role.RadioButton))[it].performClick() }

        assertEquals("a disabled card must not report a privacy change", emptyList<NotificationPrivacyLevel>(), reported)
    }

    @Test
    fun messagePrivacyCard_reselectingTheCurrentLevelStillReportsIt() {
        show(enabled = true, privacyLevel = NotificationPrivacyLevel.NONE)

        radioAt(LEVEL_NONE).performClick()

        assertEquals(listOf(NotificationPrivacyLevel.NONE), reported)
    }

    /**
     * Role-based matcher. This Compose version dropped the `hasRole` / `hasAnyRole` matcher, so the
     * harness spells the check out ([NotificationSettingsScreenTest] carries the same helper).
     */
    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun res(id: Int): String = context.getString(id)

    private companion object {
        const val LEVEL_COUNT = 3
        const val LEVEL_FULL = 0
        const val LEVEL_NAME_ONLY = 1
        const val LEVEL_NONE = 2
    }
}
