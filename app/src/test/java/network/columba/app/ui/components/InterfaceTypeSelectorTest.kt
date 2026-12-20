package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import network.columba.app.ui.screens.InterfaceTypeSelector as TypeChooserDialog

/**
 * Layer B (interaction contract) for the two public composables named `InterfaceTypeSelector` — issue 175.
 *
 * The ratchet matches `<Name>Test.kt` by name, and the name is overloaded, so one file carries both. The
 * subject it exists for is the `ExposedDropdownMenuBox` in `InterfaceConfigDialog.kt:222` — the editor's
 * type field, which had no interaction contract at all. The second is the chooser dialog in
 * `InterfaceManagementScreen.kt:1489`; `InterfaceManagementScreenTest` already pins that dialog's option
 * list, its `onTypeSelected` arguments and its Cancel button, so only the behaviors that file does not
 * reach are added here: the paste row's own callback, the collapsible Advanced section, and the server
 * option that exists only once Advanced is open.
 *
 * What binds each side to real behavior is the *identifier*, never the label: picking "TCP Client" must
 * report `"TCPClient"`, picking "TCP Server" must report `"TCPServer"`. Those strings are what the config
 * writer switches on, so a row that swaps a display label for an identifier — or `TCPServer` for
 * `TCPClient` — leaves a dialog that reads perfectly and configures the wrong interface. The disabled
 * dropdown is pinned on both halves of the guard: no menu opens, and no change is reported.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class InterfaceTypeSelectorTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Recorders, one per callback, so a cross-wired row shows up as a count on the wrong sink. */
    private val changes = mutableListOf<String>()
    private val chosen = mutableListOf<String>()
    private var pasteRequests = 0

    // ========== The editor's dropdown: `InterfaceConfigDialog.kt:222` ==========

    @Test
    fun dropdownShowsTheSelectedTransportByItsDisplayName() {
        renderDropdown(selectedType = "AutoInterface", enabled = true)

        composeRule.onNodeWithText(AUTO, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_type_label), substring = false).assertIsDisplayed()
    }

    /** The field degrades to a word — not to blank text, and not to a crash — for a type it cannot name. */
    @Test
    fun dropdownReadsAnUnrecognizedTransportAsUnknown() {
        renderDropdown(selectedType = "RNodeInterface[My Radio]", enabled = true)

        composeRule.onNodeWithText(resText(R.string.label_unknown), substring = false).assertIsDisplayed()
        composeRule.onNodeWithText(AUTO, substring = false).assertDoesNotExist()
    }

    @Test
    fun openingTheDropdownListsEveryConfigurableTransport() {
        renderDropdown(selectedType = "AutoInterface", enabled = true)
        composeRule.onNodeWithText(AUTO, substring = false).performClick()

        listOf(TCP_CLIENT, TCP_SERVER, BLUETOOTH_LE).forEach { name ->
            composeRule.onNodeWithText(name, substring = false).assertIsDisplayed()
        }
        assertTrue(
            "the chosen transport must be offered in the list too, not only shown in the field",
            composeRule.onAllNodesWithText(AUTO, substring = false).fetchSemanticsNodes().size >= 2,
        )
    }

    @Test
    fun pickingATransportReportsItsStorageIdentifierNotItsDisplayName() {
        renderDropdown(selectedType = "AutoInterface", enabled = true)
        composeRule.onNodeWithText(AUTO, substring = false).performClick()

        composeRule.onNodeWithText(TCP_CLIENT, substring = false).performClick()

        assertEquals("the editor must receive the identifier it writes to config", listOf("TCPClient"), changes)
    }

    /** The disabled state is the editor's "this type cannot change" guard: no menu, and no callback. */
    @Test
    fun aDisabledSelectorNeitherOpensTheMenuNorReportsAChange() {
        renderDropdown(selectedType = "AutoInterface", enabled = false)

        composeRule.onNodeWithText(AUTO, substring = false).performClick()

        composeRule.onNodeWithText(TCP_CLIENT, substring = false).assertDoesNotExist()
        assertEquals("a disabled selector must not change the type", emptyList<String>(), changes)
    }

    // ========== The chooser dialog: `InterfaceManagementScreen.kt:1489` ==========

    /** The paste row is highlighted and worded like an option, but it opens a different flow entirely. */
    @Test
    fun thePasteRowRaisesItsOwnCallbackInsteadOfChoosingAType() {
        renderTypeChooser()

        scrollDialogTo(resText(R.string.interface_paste_config))
        composeRule.onNodeWithText(resText(R.string.interface_paste_config), substring = false).performClick()

        assertEquals("the paste flow must be requested once", 1, pasteRequests)
        assertEquals("a paste request must not be read as a type choice", emptyList<String>(), chosen)
    }

    /**
     * `TCPServerInterface` sits behind Advanced on purpose, and that row is the only route to
     * `"TCPServer"`: absent before the tap, reported by identifier after it.
     */
    @Test
    fun expandingAdvancedOffersTheServerOptionAndReportsItsIdentifier() {
        renderTypeChooser()
        composeRule.onNodeWithText(TCP_SERVER, substring = false).assertDoesNotExist()

        scrollDialogTo(ADVANCED)
        composeRule.onNodeWithText(ADVANCED, substring = false).performClick()
        composeRule.waitForIdle()

        scrollDialogTo(TCP_SERVER)
        composeRule.onNodeWithText(TCP_SERVER, substring = false).performClick()

        assertEquals(listOf("TCPServer"), chosen)
    }

    /** The section collapses back, so a revealed-but-unwanted server option does not stay tappable. */
    @Test
    fun collapsingAdvancedTakesTheServerOptionAwayAgain() {
        renderTypeChooser()
        scrollDialogTo(ADVANCED)
        composeRule.onNodeWithText(ADVANCED, substring = false).performClick()
        composeRule.waitForIdle()
        scrollDialogTo(TCP_SERVER)
        composeRule.onNodeWithText(TCP_SERVER, substring = false).assertIsDisplayed()

        scrollDialogTo(ADVANCED)
        composeRule.onNodeWithText(ADVANCED, substring = false).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(TCP_SERVER, substring = false).assertDoesNotExist()
    }

    /** The chevron's accessibility label has to follow the section's state, or it lies to a screen reader. */
    @Test
    fun theAdvancedRowAnnouncesWhetherItWillExpandOrCollapse() {
        renderTypeChooser()

        composeRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_expand), substring = false)
            .assertExists()
        composeRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse), substring = false)
            .assertDoesNotExist()

        scrollDialogTo(ADVANCED)
        composeRule.onNodeWithText(ADVANCED, substring = false).performClick()
        composeRule.waitForIdle()

        composeRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse), substring = false)
            .assertExists()
    }

    /**
     * The chooser dialog's body is a height-capped scrollable column: rows past the cap are
     * composed but clipped, and a click on a clipped row lands on nothing. Bring the target
     * row into the viewport the way a user would — by scrolling — before touching it.
     */
    private fun scrollDialogTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = false))
    }

    private fun renderDropdown(
        selectedType: String,
        enabled: Boolean,
    ) {
        composeRule.setContent {
            MaterialTheme {
                InterfaceTypeSelector(
                    selectedType = selectedType,
                    enabled = enabled,
                    onTypeChange = { changes += it },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun renderTypeChooser() {
        composeRule.setContent {
            TypeChooserDialog(
                onTypeSelected = { chosen += it },
                onDismiss = { },
                onPasteConfig = { pasteRequests++ },
            )
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        val AUTO = ApplicationProvider.getApplicationContext<Application>().getString(R.string.iface_cfg_type_auto)
        val TCP_CLIENT = ApplicationProvider.getApplicationContext<Application>().getString(R.string.iface_cfg_type_tcp_client)
        val TCP_SERVER = ApplicationProvider.getApplicationContext<Application>().getString(R.string.iface_cfg_type_tcp_server)
        val BLUETOOTH_LE = ApplicationProvider.getApplicationContext<Application>().getString(R.string.rnode_wizard_conn_bt_le)
        val ADVANCED = ApplicationProvider.getApplicationContext<Application>().getString(R.string.iface_advanced)
    }
}
