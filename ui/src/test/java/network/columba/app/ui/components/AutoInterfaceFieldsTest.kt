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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.InterfaceConfigState
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [AutoInterfaceFields]: Robolectric over the real production composable,
 * recorder at its single seam (`onConfigUpdate`, `InterfaceConfigDialog.kt:272-275`). The section is four
 * edits plus one nested selector, and the nested `DiscoveryScopeSelector` is reached *through* this section's
 * own `copy()` (`:291-294`), which is why its contract is tested here too — a `:ui` extraction that rewires
 * the scope through a separate sink would keep `DiscoveryScopeSelector`'s own tests green.
 *
 * Pinned per callback: each text field reports the text exactly as it stands after typing — these four
 * fields have no trim, no scheme-stripping and no numeric coercion, unlike `TCPClientFields`' proxy host or
 * the dialog's target host, and that asymmetry is part of the contract (`:282-316`) — and each report is the
 * *whole* state with only its own field changed, so a `copy()` that dropped a sibling is a failure rather than
 * a lost edit in a later save.
 *
 * Also pinned, as state rather than callbacks: a `UiMessage` from the ViewModel renders in the field's
 * supporting text (`:303-304`, `:314-315`), both ports at once with their own distinct messages, so the two
 * error slots cannot be the same slot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutoInterfaceFieldsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every state the section handed to its caller, in call order. */
    private class Recorder {
        val updates = mutableListOf<InterfaceConfigState>()
    }

    /**
     * The group id is forwarded verbatim (`:284`) — the whitespace the user typed survives, because Reticulum
     * hashes the group id string — and the two ports plus the discovery scope ride along untouched in the
     * same `copy()`.
     */
    @Test
    fun groupIdField_reportsTypedTextAndLeavesPortsAndScopeAlone() {
        val recorder = Recorder()
        renderSection(Given.copy(groupId = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_group_id_label))
            .performScrollTo()
            .performTextInput("ops-net")

        assertEquals(1, recorder.updates.size)
        assertEquals(Given.copy(groupId = "ops-net"), recorder.updates.last())
    }

    /**
     * The default port is a display hint only: with the field empty, the digits the user types are what the
     * caller gets — `29716` is never written into the state behind their back (`:297-298` reports `it`, the
     * raw text).
     */
    @Test
    fun emptyDiscoveryPort_reportsOnlyTheDigitsTypedWithNothingDefaultedIn() {
        val recorder = Recorder()
        renderSection(Given.copy(discoveryPort = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_discovery_port_label))
            .performScrollTo()
            .performTextInput("29717")

        assertEquals(1, recorder.updates.size)
        assertEquals(Given.copy(discoveryPort = "29717"), recorder.updates.last())
    }

    /** `dataPort` is its own edit: the discovery port the caller already set must survive the copy. */
    @Test
    fun dataPortField_reportsTypedTextAndKeepsTheDiscoveryPort() {
        val recorder = Recorder()
        renderSection(Given.copy(dataPort = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_data_port_label))
            .performScrollTo()
            .performTextInput("42672")

        assertEquals(1, recorder.updates.size)
        assertEquals(Given.copy(dataPort = "42672"), recorder.updates.last())
    }

    /**
     * Both port errors come from the ViewModel as `UiMessage`s and are resolved into the field's supporting
     * text (`:304`, `:315`). Each message is asserted *inside* the node of the field that owns it — that field
     * addressed by its own value, since M3 merges a text field's supporting text into its semantics — so the
     * two slots are shown to be two slots: rendering the discovery-port error under the data-port field (or
     * both under one) matches nothing here instead of passing on a "both strings are somewhere on screen".
     */
    @Test
    fun portErrors_renderTheirOwnMessagesForTheirOwnField() {
        renderSection(
            Given.copy(
                discoveryPort = "99999",
                discoveryPortError = UiMessage.Raw("Discovery port must be between 1 and 65534"),
                dataPort = "0",
                dataPortError = UiMessage.Raw("Data port must be between 1 and 65534"),
            ),
        )

        composeRule.onNode(fieldReporting("99999", "Discovery port must be between 1 and 65534")).assertIsDisplayed()
        composeRule.onNode(fieldReporting("0", "Data port must be between 1 and 65534")).assertIsDisplayed()
    }

    /**
     * The nested scope selector is owned by this section's sink: picking Global must arrive as
     * `discoveryScope = "global"` on a state that still carries the group id, both ports and everything else
     * the caller passed in (`:293`'s `configState.copy(discoveryScope = it)`).
     *
     * The menu is driven through `OnClick` instead of a tap. This section is tall enough that bringing the
     * anchor into the rig's phone-sized viewport puts it against the lower edge, which leaves the opened list
     * below the window where an injected touch is dropped rather than reported; reaching this same control
     * with a finger is `DiscoveryScopeSelectorTest`'s job, and what is pinned here is which sink the nested
     * selector's report lands in.
     */
    @Test
    fun scopeChoiceInsideTheSection_isForwardedWithEveryOtherFieldIntact() {
        val recorder = Recorder()
        renderSection(Given, recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_scope_label))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule
            .onNode(scopeRow(resText(R.string.iface_cfg_scope_global)))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, recorder.updates.size)
        assertEquals(Given.copy(discoveryScope = "global"), recorder.updates.last())
    }

    /**
     * The section's title is rendered from state that has nothing to do with it, but the title is also the
     * only thing that tells the user which interface type the fields below belong to — so it is asserted with
     * the group id field that follows it, in one render.
     */
    @Test
    fun autoInterfaceSection_headsItsFieldsWithItsOwnTitle() {
        renderSection(Given)

        composeRule.onNodeWithText(resText(R.string.iface_cfg_auto_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_group_id_label)).assertIsDisplayed()
    }

    // ========== Rig ==========

    /**
     * The section inside a caller that feeds each report back as its own state, as
     * `InterfaceConfigDialog.kt:176` does, so every assertion below sees the section render what it reported,
     * and inside the scrolling column the dialog hosts it in (`:78-84`) so `performScrollTo()` can bring a
     * control into the rig's viewport the way it does in production.
     */
    private fun renderSection(
        initial: InterfaceConfigState,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            var state by remember { mutableStateOf(initial) }
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                AutoInterfaceFields(
                    configState = state,
                    onConfigUpdate = { updated ->
                        recorder.updates += updated
                        state = updated
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * The text field whose current text is [value] *and* which reports [message] as its own supporting text.
     * M3 merges a field's supporting text into the field's semantics node, so this pair pins the message to
     * that field's slot; a plain `onNodeWithText(message)` would be satisfied by either field.
     */
    private fun fieldReporting(
        value: String,
        message: String,
    ): SemanticsMatcher =
        SemanticsMatcher("field holding \"$value\"") { it.config.getOrNull(SemanticsProperties.EditableText)?.toString() == value }
            .and(hasText(message))

    /**
     * [label] as a row of the open menu. The collapsed field merges its current value into its own
     * semantics, so a plain text matcher would match the field as well whenever the row's label is the value
     * already selected; excluding the dropdown field leaves the row alone.
     */
    private fun scopeRow(label: String): SemanticsMatcher =
        SemanticsMatcher("not the dropdown field") {
            it.config.getOrNull(SemanticsProperties.Role) != Role.DropdownList
        }.and(hasText(label))

    companion object {
        /** A configured `AutoInterface`: group id, one scope, both ports non-empty. */
        private val Given =
            InterfaceConfigState(
                type = "AutoInterface",
                groupId = "field-net",
                discoveryScope = "link",
                discoveryPort = "29716",
                dataPort = "42671",
            )
    }
}
