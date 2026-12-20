package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SharedInstanceBannerCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `hosting card shows copy action and invokes callback`() {
        var copyRequested = false
        renderCard(
            isHostingSharedInstance = true,
            onCopyAccessConfiguration = { copyRequested = true },
        )

        composeRule.onNodeWithText(COPY_ACTION).assertIsDisplayed().performClick()

        assertTrue(copyRequested)
    }

    @Test
    fun `copy action is absent for shared instance client`() {
        renderCard(isUsingSharedInstance = true)
        composeRule.onNodeWithText(COPY_ACTION).assertDoesNotExist()
    }

    @Test
    fun `copy action is absent for standalone instance`() {
        renderCard()
        composeRule.onNodeWithText(COPY_ACTION).assertDoesNotExist()
    }

    @Test
    fun `copy action is absent for hosting conflict`() {
        renderCard(isHostingShareInstanceConflict = true)
        composeRule.onNodeWithText(COPY_ACTION).assertDoesNotExist()
    }

    /**
     * `onExpandToggle` is the card's only header interaction: the whole `Card` carries the clickable
     * (`SharedInstanceBannerCard.kt:153-157`) and the chevron only reports which way it will go. Tapping the
     * chevron lands inside that surface, and the callback must receive the INVERTED flag — a `:ui` extraction
     * that forwards `isExpanded` unchanged would leave the banner stuck.
     */
    @Test
    fun `tapping the chevron of a collapsed banner asks to expand`() {
        var requested: Boolean? = null
        renderCard(isExpanded = false, onExpandToggle = { requested = it })

        composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_expand)).performClick()

        assertEquals(true, requested)
    }

    @Test
    fun `tapping the chevron of an expanded banner asks to collapse`() {
        var requested: Boolean? = null
        renderCard(isExpanded = true, onExpandToggle = { requested = it })

        composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)).performClick()

        assertEquals(false, requested)
    }

    /**
     * The switch is the other half of the seam, and its argument is the NEW checked state, which is
     * "prefer my own instance" — the inverse of `isUsingSharedInstance`. Measured from the client state, so
     * the assertion cannot be satisfied by the card's own click handler.
     */
    @Test
    fun `client switch tap requests Columba's own instance`() {
        var requested: Boolean? = null
        renderCard(isUsingSharedInstance = true, onTogglePreferOwnInstance = { requested = it })

        switch().assertIsOff().performScrollTo().performClick()

        assertEquals(true, requested)
    }

    /** The reverse direction from the own-instance side, with a shared instance online to switch to. */
    @Test
    fun `own instance switch tap requests the shared instance`() {
        var requested: Boolean? = null
        renderCard(sharedInstanceOnline = true, onTogglePreferOwnInstance = { requested = it })

        switch().assertIsOn().performScrollTo().performClick()

        assertEquals(false, requested)
    }

    /**
     * The guarded path: with no shared instance to switch to, `isSharedInstanceToggleEnabled` is false
     * (`SharedInstanceBannerCard.kt:73-78`) and the tap must be inert — otherwise the user is told they can
     * move onto an instance that is not there.
     */
    @Test
    fun `switch is disabled and inert when no shared instance is available`() {
        var requested: Boolean? = null
        renderCard(onTogglePreferOwnInstance = { requested = it })

        switch().assertIsNotEnabled().performScrollTo().performClick()

        assertNull(requested)
    }

    @Test
    fun `save key button is disabled while the field still equals the stored key`() {
        renderCard(isUsingSharedInstance = true, rpcKey = STORED_KEY)

        saveButton().assertIsNotEnabled()
    }

    /**
     * The typed key must reach `onRpcKeyChange` verbatim — that callback is the card's only route to
     * `SettingsViewModel.saveRpcKey`, and the edit buffer lives inside the card (`:331`), so an extraction
     * that lost the buffer would submit the stale stored value.
     */
    @Test
    fun `saving a typed rpc key submits the typed value`() {
        var submitted: String? = UNTOUCHED
        renderCard(isUsingSharedInstance = true, onRpcKeyChange = { submitted = it })

        rpcKeyField().performTextInput(TYPED_KEY)
        saveButton().assertIsEnabled().performScrollTo().performClick()

        assertEquals(TYPED_KEY, submitted)
    }

    /**
     * The `ifEmpty { null }` at `:360`: clearing the field is how the user deletes a stored key, and the
     * seam's contract is null rather than an empty string. `submitted` starts non-null so a callback that
     * never fired cannot pass for one that fired with null.
     */
    @Test
    fun `clearing a stored rpc key submits null`() {
        var submitted: String? = UNTOUCHED
        renderCard(isUsingSharedInstance = true, rpcKey = STORED_KEY, onRpcKeyChange = { submitted = it })

        rpcKeyField().performTextClearance()
        saveButton().assertIsEnabled().performScrollTo().performClick()

        assertNull(submitted)
    }

    /**
     * The informational state (`wasUsingSharedInstance` with the shared instance offline) is a dead end by
     * design: `:247-259` draws copy only, so neither the toggle nor the key input may appear — a client
     * branch leaking into it would offer a switch that cannot work.
     */
    @Test
    fun `informational state offers no toggle and no rpc key input`() {
        renderCard(
            isUsingSharedInstance = true,
            wasUsingSharedInstance = true,
            sharedInstanceOnline = false,
        )

        composeRule
            .onNodeWithText(resText(R.string.settings_shared_gone_body), substring = false)
            .assertExists()
        switch().assertDoesNotExist()
        composeRule.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    /**
     * Precedence of the body `when` (`:232-260`) under the worst input the seam can receive: every state
     * flag true at once. Only the conflict copy may be rendered.
     */
    @Test
    fun `conflict state renders only the conflict copy`() {
        renderCard(
            isUsingSharedInstance = true,
            wasUsingSharedInstance = true,
            sharedInstanceOnline = true,
            isHostingSharedInstance = true,
            isHostingShareInstanceConflict = true,
        )

        composeRule
            .onNodeWithText(resText(R.string.settings_shared_header_conflict), substring = false)
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.settings_shared_conflict_body), substring = false)
            .assertExists()
        for (
            id in listOf(
                R.string.settings_shared_hosting_body,
                R.string.settings_shared_gone_body,
                R.string.settings_shared_client_body,
                R.string.settings_shared_own_body,
                R.string.settings_shared_use_own,
            )
        ) {
            composeRule.onNodeWithText(resText(id), substring = false).assertDoesNotExist()
        }
    }

    // ========== Rig ==========

    /**
     * Render the card the way `SettingsScreen` hosts it — first entry of the screen's single scrolling
     * column, 16 dp padding inside the scroll (`SettingsScreen.kt:324-333`) — so the rows below the fold of
     * the Robolectric window can be scrolled to and tapped rather than assumed visible.
     */
    @Suppress("LongParameterList") // One rig call per card state; each test names only the inputs it varies
    private fun renderCard(
        isExpanded: Boolean = true,
        isUsingSharedInstance: Boolean = false,
        rpcKey: String? = null,
        wasUsingSharedInstance: Boolean = false,
        sharedInstanceOnline: Boolean = isUsingSharedInstance,
        isHostingSharedInstance: Boolean = false,
        isHostingShareInstanceConflict: Boolean = false,
        onExpandToggle: (Boolean) -> Unit = {},
        onTogglePreferOwnInstance: (Boolean) -> Unit = {},
        onRpcKeyChange: (String?) -> Unit = {},
        onCopyAccessConfiguration: () -> Unit = {},
    ) {
        composeRule.setContent {
            InSettingsBand {
                SharedInstanceBannerCard(
                    isExpanded = isExpanded,
                    isUsingSharedInstance = isUsingSharedInstance,
                    rpcKey = rpcKey,
                    wasUsingSharedInstance = wasUsingSharedInstance,
                    sharedInstanceOnline = sharedInstanceOnline,
                    isHostingSharedInstance = isHostingSharedInstance,
                    isHostingShareInstanceConflict = isHostingShareInstanceConflict,
                    onExpandToggle = onExpandToggle,
                    onTogglePreferOwnInstance = onTogglePreferOwnInstance,
                    onRpcKeyChange = onRpcKeyChange,
                    onCopyAccessConfiguration = onCopyAccessConfiguration,
                )
            }
        }
    }

    @Composable
    private fun InSettingsBand(content: @Composable () -> Unit) {
        ColumbaTheme {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                content()
            }
        }
    }

    /**
     * The own-instance `Switch`, which the card gives no `testTag` (`SharedInstanceBannerCard.kt:309-314`).
     * Located by its semantics role, and required to be the only one in the composition: a locator that also
     * matched the card's own clickable surface would let these tests record `onExpandToggle` and call it the
     * toggle contract.
     */
    private fun switch(): SemanticsNodeInteraction =
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))

    /** The RPC key editor — the composition's only text-input node while the client branch is drawn. */
    private fun rpcKeyField(): SemanticsNodeInteraction = composeRule.onNode(hasSetTextAction())

    private fun saveButton(): SemanticsNodeInteraction =
        composeRule.onNodeWithText(resText(R.string.settings_shared_save), substring = false)

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        const val COPY_ACTION = "Copy access configuration"

        /** Sentinel so an RPC-key assertion can tell "callback fired with null" from "callback never fired". */
        const val UNTOUCHED = "callback not invoked"
        const val STORED_KEY = "stored-key-0123456789"
        const val TYPED_KEY = "typed-key-abcdef0123456789"
    }
}
