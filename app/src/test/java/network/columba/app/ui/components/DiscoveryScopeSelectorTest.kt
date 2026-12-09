package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
 * Layer B (interaction contract) for [DiscoveryScopeSelector]: Robolectric over the real production
 * composable, recorder at its single seam (`onScopeChange`, `InterfaceConfigDialog.kt:451-453`). The selector
 * owns no state beyond whether its menu is open (`:455`), so "state in → UI out" and "which token goes back
 * out" are the complete contract — and the token is what reaches Reticulum as the interface's
 * `AUTO_DISCOVERY_SCOPE`, which is why every test asserts the raw lowercase token rather than the label the
 * user saw.
 *
 * Pinned per path: the selected scope renders its own label and nothing fires on first composition; an
 * unrecognised value falls back to `iface_cfg_scope_fallback` instead of leaking the raw token into the UI
 * (`:471`); opening the menu lists all five scopes (`:457-464`) while still reporting nothing; each row
 * reports *its own* token, so the label→token table cannot be shuffled; re-tapping the already-selected scope
 * reports it again, because `onClick` compares nothing (`:489-492`); and dismissing the menu reports nothing.
 *
 * Every menu interaction targets [scopeRow], not a bare text matcher: the collapsed field merges its current
 * value into its semantics, so "Admin" as text is both the field and its row once the menu is open, and an
 * ambiguous matcher would silently tap whichever node the tree yields first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiscoveryScopeSelectorTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every scope token the selector reported, in call order. */
    private class Recorder {
        val scopes = mutableListOf<String>()
    }

    /**
     * `selectedScope` is displayed through the table, not printed: `site` shows "Site"
     * (`iface_cfg_scope_site`) and the raw token appears nowhere, which is the property a `:ui` extraction
     * must keep for a value that is stored lowercase.
     */
    @Test
    fun knownScope_rendersItsOwnDisplayLabelAndReportsNothingOnFirstComposition() {
        val recorder = Recorder()
        renderSelector("site", recorder)

        composeRule.onNodeWithText(resText(R.string.iface_cfg_scope_label)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_scope_site)).assertIsDisplayed()
        composeRule.onNodeWithText("site").assertDoesNotExist()
        assertEquals(emptyList<String>(), recorder.scopes)
    }

    /**
     * A token the table does not contain (`:471`'s `?:` branch) must degrade to the fallback label rather
     * than surface the raw string — an unknown scope in a migrated interface would otherwise be displayed as
     * something the user cannot parse or reselect.
     */
    @Test
    fun unknownScope_fallsBackToTheLinkLabelInsteadOfShowingTheRawToken() {
        renderSelector("planetary")

        composeRule.onNodeWithText(resText(R.string.iface_cfg_scope_fallback)).assertIsDisplayed()
        composeRule.onNodeWithText("planetary").assertDoesNotExist()
    }

    /**
     * The whole vocabulary is reachable from one open, and merely opening the menu is not an edit: the five
     * rows appear, no token is reported, and the unselected raw token of the fallback stays out of the tree.
     * The menu is opened over an unknown scope so that no row label coincides with the collapsed value.
     */
    @Test
    fun openingTheMenu_listsEveryRowAndOpeningReportsNothing() {
        val recorder = Recorder()
        renderSelector("planetary", recorder)

        openMenu()

        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_link))).assertIsDisplayed()
        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_admin))).assertIsDisplayed()
        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_site))).assertIsDisplayed()
        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_organisation))).assertIsDisplayed()
        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_global))).assertIsDisplayed()
        assertEquals(emptyList<String>(), recorder.scopes)
    }

    /**
     * The label→token table itself, walked from one open menu after another: the row the user reads as
     * "Admin" must be the row that reports `admin`. A migration that zips the tokens against the labels in a
     * different order, or that reports the label, fails on the first mismatching row while the "tap something
     * and a token comes back" tests would still pass.
     */
    @Test
    fun everyMenuRow_reportsItsOwnWireTokenInProductionOrder() {
        val recorder = Recorder()
        renderSelector("planetary", recorder)

        val vocabulary =
            listOf(
                "link" to R.string.iface_cfg_scope_link,
                "admin" to R.string.iface_cfg_scope_admin,
                "site" to R.string.iface_cfg_scope_site,
                "organisation" to R.string.iface_cfg_scope_organisation,
                "global" to R.string.iface_cfg_scope_global,
            )

        vocabulary.forEach { (token, labelId) ->
            openMenu()
            composeRule.onNode(scopeRow(resText(labelId))).performClick()
            composeRule.waitForIdle()
        }

        assertEquals(vocabulary.map { it.first }, recorder.scopes)
    }

    /**
     * The central claim: tapping "Global" reports the wire token `global`, once, and with the report fed back
     * the field itself now reads Global — the label the user tapped and the token the caller stores are two
     * different values, and both are asserted here so a swap of one for the other cannot pass.
     */
    @Test
    fun choosingGlobal_reportsTheRawTokenAndThenShowsItAfterTheCallerWritesItBack() {
        val recorder = Recorder()
        renderSelector("link", recorder)

        openMenu()
        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_global))).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("global"), recorder.scopes)
        // The menu has closed by now, so the only visible "Global" is the anchor's own value, and the scope
        // the caller replaced is gone from the tree: label out, token in, and the field re-rendered.
        composeRule.onNodeWithText(resText(R.string.iface_cfg_scope_global)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_scope_link)).assertDoesNotExist()
    }

    /**
     * Re-picking the scope that is already selected re-reports it, twice over: `DropdownMenuItem.onClick`
     * (`:489-492`) never compares against `selectedScope`. That redundancy is the characterized contract —
     * the caller's `copy()` is idempotent, and deciding otherwise is not this selector's job.
     */
    @Test
    fun choosingTheAlreadySelectedScope_reportsItAgainRatherThanClearingIt() {
        val recorder = Recorder()
        renderSelector("admin", recorder)

        openMenu()
        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_admin))).performClick()
        composeRule.waitForIdle()

        openMenu()
        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_admin))).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("admin", "admin"), recorder.scopes)
        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_scope_label))
            .assert(
                SemanticsMatcher("the collapsed field reads the selected scope back") {
                    it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Admin"
                },
            )
    }

    /**
     * Opening and closing the menu is not an edit: the item list appears, then leaves again when the anchor is
     * activated a second time, and the recorder stays empty throughout.
     */
    @Test
    fun dismissingTheMenuWithoutChoosing_reportsNothing() {
        val recorder = Recorder()
        renderSelector("link", recorder)

        openMenu()
        composeRule.onNode(scopeRow(resText(R.string.iface_cfg_scope_organisation))).assertIsDisplayed()

        openMenu()

        composeRule.onNodeWithText(resText(R.string.iface_cfg_scope_organisation)).assertDoesNotExist()
        assertEquals(emptyList<String>(), recorder.scopes)
    }

    // ========== Rig ==========

    /**
     * The selector with a caller that feeds its own report back in — what `InterfaceConfigDialog.kt:291-294`
     * does through `configState.discoveryScope` — so choosing a scope is observable both as a report and as a
     * re-render, inside the scrolling column the dialog hosts the section in (`:78-84`).
     */
    private fun renderSelector(
        initialScope: String,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            var scope by remember { mutableStateOf(initialScope) }
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                DiscoveryScopeSelector(
                    selectedScope = scope,
                    onScopeChange = { reported ->
                        recorder.scopes += reported
                        scope = reported
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** Opens, or closes, the menu through the anchor the user taps. */
    private fun openMenu() {
        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_scope_label))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * [label] as a row of the open menu. The collapsed field merges its current value into its own semantics
     * (`EditableText`/`InputText` carry it), so a plain text matcher matches the field too whenever the row's
     * label is the value already selected; excluding the dropdown field leaves the row alone.
     */
    private fun scopeRow(label: String): SemanticsMatcher =
        SemanticsMatcher("not the dropdown field") {
            it.config.getOrNull(SemanticsProperties.Role) != Role.DropdownList
        }.and(hasText(label))
}
