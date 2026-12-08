package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [MasterNotificationToggleCard] (`.scratch/ui-extraction-harness/plan-harness.md` §1,
 * issue 171).
 *
 * The screen-level classes ([NotificationSettingsScreenTest], `NotificationSettingsScreenPermissionTest`)
 * drive this card through the production ViewModel and the `POST_NOTIFICATIONS` dance. What they cannot
 * pin is the card's own contract, which is what its caller branches on: the switch reports the NEW value
 * (not the old one, not a bare event), the hint line is swapped with `enabled` rather than appended to,
 * and the card contributes exactly one switch — the master is switch #0 of every positional selector in
 * [NotificationSettingsScreenTest], so an added control there would silently retarget those tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MasterNotificationToggleCardTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every value the card reported to its caller, in order. */
    private val reported = mutableListOf<Boolean>()

    private fun show(enabled: Boolean) {
        reported.clear()
        composeRule.setContent {
            MasterNotificationToggleCard(
                enabled = enabled,
                onToggle = { reported += it },
            )
        }
        composeRule.waitForIdle()
    }

    private val switch get() = composeRule.onAllNodes(hasRole(Role.Switch))[0]

    @Test
    fun masterToggleCard_rendersExactlyOneSwitch() {
        show(enabled = true)

        // The master is switch #0 of every positional selector in NotificationSettingsScreenTest.
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(1)
    }

    @Test
    fun masterToggleCard_enabled_switchOnAndEnabledHintOnly() {
        show(enabled = true)

        switch.assertIsOn()
        composeRule.onNodeWithText(res(R.string.settings_notifications_enable)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.settings_notifications_enabled_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.settings_notifications_disabled_hint)).assertDoesNotExist()
    }

    @Test
    fun masterToggleCard_disabled_switchOffAndDisabledHintOnly() {
        show(enabled = false)

        switch.assertIsOff()
        composeRule.onNodeWithText(res(R.string.settings_notifications_enable)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.settings_notifications_disabled_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.settings_notifications_enabled_hint)).assertDoesNotExist()
    }

    @Test
    fun masterToggleCard_tapWhileOn_reportsFalse() {
        show(enabled = true)

        switch.performClick()

        assertEquals("onToggle carries the new value, and only the new value", listOf(false), reported)
    }

    @Test
    fun masterToggleCard_tapWhileOff_reportsTrue() {
        show(enabled = false)

        switch.performClick()

        assertEquals(
            "the screen routes a newly-true toggle through the permission check, so `true` must arrive",
            listOf(true),
            reported,
        )
    }

    @Test
    fun masterToggleCard_iconCarriesTheNotificationLabelOnce() {
        show(enabled = false)

        val label = res(R.string.settings_notifications_cd)
        composeRule.onNodeWithContentDescription(label).assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription(label).assertCountEquals(1)
    }

    /**
     * Role-based matcher. This Compose version dropped the `hasRole` / `hasAnyRole` matcher, so the
     * harness spells the check out ([NotificationSettingsScreenTest] carries the same helper).
     */
    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun res(id: Int): String = context.getString(id)
}
