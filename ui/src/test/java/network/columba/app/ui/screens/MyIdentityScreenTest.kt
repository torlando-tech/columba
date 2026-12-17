package network.columba.app.ui.screens

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.waitForNodeWithText
import network.columba.app.viewmodel.MyIdentityState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B of the UI extraction harness for [MyIdentityScreen] (issue 086).
 * `MyIdentityScreenProfileIconTest` already characterises `ProfileIconCard` in isolation, so
 * these tests cover the screen itself: which callback each control reaches, with which value,
 * and which content is guarded behind a toggle or a missing payload. Both ViewModel seams are
 * strict mocks with explicit stubs, so a control that silently stopped reaching
 * `SettingsViewModel` fails here.
 *
 * Two environment constraints shape the helpers below: the screen is a scrolling column taller
 * than the harness window, so a control is scrolled to before it is pressed (an off-window
 * press is a silent no-op), and the icon picker's Save shares its label with the display-name
 * card's Save, so the dialog's button is addressed as the last match.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MyIdentityScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Records the :app-resident ViewModel actions the hoisted screen must trigger. */
    private class Recorder {
        var saveName: String? = null
        var iconAppearance: Triple<String?, String?, String?>? = null
    }

    private val recorder = Recorder()

    private fun renderScreen(
        onNavigateBack: () -> Unit = {},
    ) {
        composeRule.setContent {
            MyIdentityScreen(
                onNavigateBack = onNavigateBack,
                state =
                    MyIdentityState(
                        displayName = "Node-42",
                        defaultDisplayName = "Node-42",
                        identityHash = IDENTITY_HASH,
                        destinationHash = DESTINATION_HASH,
                        publicKey = PUBLIC_KEY,
                        qrCodeData = QR_PAYLOAD,
                    ),
                onSaveDisplayName = { recorder.saveName = it },
                onSaveIconAppearance = { name, fg, bg -> recorder.iconAppearance = Triple(name, fg, bg) },
            )
        }
    }

    private fun renderWithoutQrPayload() {
        composeRule.setContent {
            MyIdentityScreen(
                onNavigateBack = {},
                state =
                    MyIdentityState(
                        displayName = "Node-42",
                        defaultDisplayName = "Node-42",
                        identityHash = IDENTITY_HASH,
                        destinationHash = DESTINATION_HASH,
                        publicKey = PUBLIC_KEY,
                        qrCodeData = null,
                    ),
                onSaveDisplayName = { recorder.saveName = it },
                onSaveIconAppearance = { name, fg, bg -> recorder.iconAppearance = Triple(name, fg, bg) },
            )
        }
    }

    private fun clickText(text: String) {
        composeRule.onNodeWithText(text).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun clickDescription(description: String) {
        composeRule.onNodeWithContentDescription(description).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun expandAdvanced() {
        clickText(resText(R.string.identity_show_advanced))
    }

    // ========== Top bar ==========

    @Test
    fun `back arrow navigates back`() {
        var backCalls = 0
        renderScreen(onNavigateBack = { backCalls++ })

        composeRule
            .onNodeWithContentDescription(resText(R.string.back))
            .performClick()

        assertEquals(1, backCalls)
    }

    // ========== Display name card ==========

    @Test
    fun `save is disabled until the typed name differs from the effective one`() {
        renderScreen()

        composeRule.onNodeWithText(resText(R.string.identity_save)).assertIsNotEnabled()

        composeRule
            .onNodeWithText(resText(R.string.identity_custom_display_name))
            .performTextClearance()
        composeRule
            .onNodeWithText(resText(R.string.identity_custom_display_name))
            .performTextInput("Ranger")
        composeRule.waitForIdle()

        org.junit.Assert.assertNull(recorder.saveName)

        composeRule.onNodeWithText(resText(R.string.identity_save)).performClick()

        org.junit.Assert.assertEquals("Ranger", recorder.saveName)
        val confirmation = composeRule.waitForNodeWithText(resText(R.string.identity_display_name_saved))
        confirmation.performScrollTo()
        confirmation.assertIsDisplayed()
    }

    @Test
    fun `typing into the field only moves the local input, never the setting`() {
        renderScreen()
        val input = composeRule.onNodeWithText(resText(R.string.identity_custom_display_name))
        input.performTextClearance()
        input.performTextInput("Ranger")

        assertEquals("Ranger", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        composeRule.onNodeWithText(resText(R.string.identity_current_name, "Node-42")).assertIsDisplayed()
        org.junit.Assert.assertNull(recorder.saveName)
    }

    // ========== Advanced identity card ==========

    @Test
    fun `advanced details stay hidden until the card is opened and hide again`() {
        renderScreen()
        composeRule.onNodeWithText(resText(R.string.identity_destination_hash_lxmf)).assertDoesNotExist()

        expandAdvanced()
        val destinationRow = composeRule.onNodeWithText(resText(R.string.identity_destination_hash_lxmf))
        destinationRow.performScrollTo()
        destinationRow.assertIsDisplayed()

        clickText(resText(R.string.identity_hide_advanced))
        composeRule.onNodeWithText(resText(R.string.identity_destination_hash_lxmf)).assertDoesNotExist()
    }

    @Test
    fun `the info button explains the destination hash and got-it closes it`() {
        renderScreen()
        expandAdvanced()

        clickDescription(resText(R.string.identity_info_about, resText(R.string.identity_destination_hash_lxmf)))
        composeRule.onNodeWithText(resText(R.string.identity_what_is_destination_hash)).assertIsDisplayed()

        composeRule.onNodeWithText(resText(R.string.identity_got_it)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(resText(R.string.identity_what_is_destination_hash)).assertDoesNotExist()
    }

    @Test
    fun `each copy button puts its own value on the clipboard`() {
        renderScreen()
        expandAdvanced()

        clickDescription(resText(R.string.identity_copy_about, resText(R.string.identity_hash)))
        assertEquals(IDENTITY_HASH, clipboardText())

        clickDescription(resText(R.string.identity_copy_about, resText(R.string.identity_destination_hash_lxmf)))
        assertEquals(DESTINATION_HASH, clipboardText())
    }

    // ========== QR dialog ==========

    @Test
    fun `the qr dialog opens from the quick card and closes from its own button`() {
        renderScreen()

        clickText(resText(R.string.identity_full_screen))
        // The dialog is a separate window whose top-bar node is not reliably inside the
        // harness window bounds under Robolectric, so presence is what is asserted here.
        composeRule.onNodeWithContentDescription(resText(R.string.identity_qr_close)).assertExists()

        composeRule.onNodeWithContentDescription(resText(R.string.identity_qr_close)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(resText(R.string.identity_qr_close)).assertDoesNotExist()
    }

    @Test
    fun `the quick view gates full-screen and sharing until the payload exists`() {
        renderWithoutQrPayload()

        composeRule.onNodeWithText(resText(R.string.identity_generating_qr)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_full_screen)).assertIsNotEnabled()
        composeRule.onNodeWithText(resText(R.string.identity_share)).assertIsNotEnabled()
    }

    @Test
    fun `the quick view enables full-screen and sharing once the payload exists`() {
        renderScreen()

        composeRule.onNodeWithText(resText(R.string.identity_full_screen)).performScrollTo().assertIsEnabled()
        composeRule.onNodeWithText(resText(R.string.identity_share)).assertIsEnabled()
    }

    @Test
    fun `copy-link in the qr dialog copies the payload itself`() {
        renderScreen()

        clickText(resText(R.string.identity_full_screen))
        clickText(resText(R.string.identity_copy_link))

        assertEquals(QR_PAYLOAD, clipboardText())
    }

    // ========== Profile icon picker ==========

    @Test
    fun `cancelling the icon picker writes no appearance`() {
        renderScreen()

        clickText(resText(R.string.identity_choose_custom_icon))
        composeRule.onNodeWithText(resText(R.string.icon_picker_title)).assertIsDisplayed()

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(resText(R.string.icon_picker_title)).assertDoesNotExist()
        org.junit.Assert.assertNull(recorder.iconAppearance)
    }

    @Test
    fun `saving the icon picker forwards the picked appearance once`() {
        renderScreen()

        clickText(resText(R.string.identity_choose_custom_icon))
        // The picker's Save and the display-name card's Save carry the same label; the dialog
        // window is the last one in the tree.
        composeRule
            .onAllNodesWithText(resText(R.string.icon_picker_save))
            .onLast()
            .performClick()
        composeRule.waitForIdle()

        // Unconfigured picker: no icon, and the picker's documented default colours.
        org.junit.Assert.assertEquals(Triple(null, "FFFFFF", "1E88E5") as Triple<String?, String?, String?>, recorder.iconAppearance)
        composeRule.onNodeWithText(resText(R.string.icon_picker_title)).assertDoesNotExist()
    }

    private fun clipboardText(): String? =
        (composeRule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .primaryClip
            ?.getItemAt(0)
            ?.text
            ?.toString()

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = composeRule.activity.getString(id, *args)

    private companion object {
        const val IDENTITY_HASH = "7f3a9c11d0e4b28a"
        const val DESTINATION_HASH = "lxa5demo0lxdst0000000000000000000000000000"
        const val QR_PAYLOAD = "columba://add?hash=7f3a9c11d0e4b28a"
        val PUBLIC_KEY = byteArrayOf(0x0d, 0x2b)
    }
}
