package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mail
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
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
 * Layer B for [NotificationTypeItem] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 171).
 *
 * The row is shared by all seven notification types, so its own contract matters more than any single
 * row's: the switch mirrors `checked`, a tap reports the opposite of what was rendered, and `enabled`
 * reaches the switch — [NotificationTypesCard] drives it from `masterEnabled`, and a row that ignored it
 * would keep switching preferences off while the master says everything is silent. The disabled row must
 * still render its text (the user has to read what is off) and must report nothing when tapped.
 *
 * Two state→layout pins complete it: the title doubles as the icon's accessibility label (one labelled
 * node, not two, and not a bare icon), and `indented = true` shifts the row right — the only thing that
 * tells the announce sub-options apart from their parent row inside the card.
 *
 * `@Config(qualifiers = "w411dp-h891dp")` puts the composition in a 411x835dp viewport (see
 * `ComposeUiHarness`) so neither row is clipped by the ~470x320dp default host viewport.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class NotificationTypeItemTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every value the row reported to its caller, in order. */
    private val reported = mutableListOf<Boolean>()

    private fun renderItem(
        title: String = "Received Message",
        description: String = "Notify when you receive a new message",
        enabled: Boolean = true,
        checked: Boolean = false,
        indented: Boolean = false,
    ) {
        reported.clear()
        composeRule.setContent {
            NotificationTypeItem(
                icon = Icons.Default.Mail,
                title = title,
                description = description,
                enabled = enabled,
                checked = checked,
                onCheckedChange = { reported += it },
                indented = indented,
            )
        }
        composeRule.waitForIdle()
    }

    private val switch get() = composeRule.onAllNodes(hasRole(Role.Switch))[0]

    @Test
    fun notificationTypeItem_checked_switchIsOn() {
        renderItem(checked = true)

        switch.assertIsOn()
    }

    @Test
    fun notificationTypeItem_unchecked_switchIsOff() {
        renderItem(checked = false)

        switch.assertIsOff()
    }

    @Test
    fun notificationTypeItem_tapReportsTheOppositeOfWhatWasRendered() {
        renderItem(checked = false)

        switch.performClick()

        assertEquals(listOf(true), reported)
    }

    @Test
    fun notificationTypeItem_tapOnCheckedRowReportsFalse() {
        renderItem(checked = true)

        switch.performClick()

        assertEquals(listOf(false), reported)
    }

    @Test
    fun notificationTypeItem_disabled_switchIsDisabledAndStaysSilent() {
        renderItem(enabled = false, checked = true)

        switch.assertIsNotEnabled()
        // A disabled Material3 Switch keeps its click action but ignores it, so the proof is the
        // callback, not just the disabled flag (same idiom as ThreadRenameDialogTest).
        switch.performClick()

        assertEquals("a disabled row must not report a change", emptyList<Boolean>(), reported)
    }

    @Test
    fun notificationTypeItem_disabledRow_stillShowsItsText() {
        renderItem(enabled = false, checked = false)

        switch.assertIsNotEnabled()
        composeRule.onNodeWithText("Received Message").assertExists()
        composeRule.onNodeWithText("Notify when you receive a new message").assertExists()
    }

    @Test
    fun notificationTypeItem_enabledRow_switchIsEnabledAndReports() {
        renderItem(enabled = true, checked = false)

        switch.assertIsEnabled()
        switch.performClick()

        assertEquals(listOf(true), reported)
    }

    @Test
    fun notificationTypeItem_titleIsTheIconLabelExactlyOnce() {
        renderItem(title = "Heard Announce")

        composeRule.onAllNodesWithContentDescription("Heard Announce").assertCountEquals(1)
    }

    @Test
    fun notificationTypeItem_indentedRowStartsFurtherRightThanPlainRow() {
        reported.clear()
        // One composition, two rows: `setContent` is once per test, and comparing two rows measured in
        // the same frame rules out any difference in the host viewport between them.
        composeRule.setContent {
            Column {
                NotificationTypeItem(
                    icon = Icons.Default.Mail,
                    title = PLAIN_TITLE,
                    description = DESCRIPTION,
                    enabled = true,
                    checked = false,
                    onCheckedChange = { reported += it },
                    indented = false,
                )
                NotificationTypeItem(
                    icon = Icons.Default.Mail,
                    title = INDENTED_TITLE,
                    description = DESCRIPTION,
                    enabled = true,
                    checked = false,
                    onCheckedChange = { reported += it },
                    indented = true,
                )
            }
        }
        composeRule.waitForIdle()

        val density = context.resources.displayMetrics.density
        val plainStart =
            composeRule
                .onNodeWithText(PLAIN_TITLE)
                .fetchSemanticsNode()
                .boundsInRoot
                .left
        val indentedStart =
            composeRule
                .onNodeWithText(INDENTED_TITLE)
                .fetchSemanticsNode()
                .boundsInRoot
                .left
        val shiftDp = (indentedStart - plainStart) / density
        assertTrue(
            "indented row starts at $indentedStart px vs plain $plainStart px (shift $shiftDp dp): " +
                "the sub-option indent is what distinguishes the announce sub-options from their parent row",
            shiftDp in INDENT_DP - 6f..INDENT_DP + 6f,
        )
    }

    /**
     * Role-based matcher. This Compose version dropped the `hasRole` / `hasAnyRole` matcher, so the
     * harness spells the check out ([NotificationSettingsScreenTest] carries the same helper).
     */
    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private companion object {
        const val INDENT_DP = 36f
        const val PLAIN_TITLE = "Received Message"
        const val INDENTED_TITLE = "Direct Only"
        const val DESCRIPTION = "Notify when you receive a new message"
    }
}
