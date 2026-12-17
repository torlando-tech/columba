package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.MyIdentityState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [MyIdentityScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 086).
 *
 * Six states over the screen's two ViewModel seams (`SettingsViewModel.state` plus the four
 * `DebugViewModel` identity flows); nothing is stubbed inside the UI:
 *  - the fresh-install shape: no custom icon (identicon fallback), hashes present, advanced
 *    collapsed, QR still ungenerated;
 *  - the same screen with a custom icon chosen (different preview line and button label);
 *  - the advanced card expanded (identity / destination / public-key rows with copy + info);
 *  - the save-success row after replacing the display name;
 *  - the full-screen QR dialog once the payload exists (share action, copy-link button);
 *  - the "what is an identity hash" help dialog.
 *
 * Every hash/key/payload value is a literal from this file, so no clock- or settings-derived
 * text can drift a golden. `identity_share_your_identity` is on screen twice (quick-view card
 * title and dialog title), so dialog states are located through dialog-only nodes. The screen
 * is a scrolling column taller than the harness window: everything below the fold is scrolled
 * to before it is clicked, otherwise the press is a silent no-op.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MyIdentityScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var myIdentityState =
        MyIdentityState(
            displayName = "Node-42",
            defaultDisplayName = "Node-42",
            identityHash = IDENTITY_HASH,
            destinationHash = DESTINATION_HASH,
            publicKey = byteArrayOf(0x0d, 0x2b, 0x7f),
            qrCodeData = null,
        )

    @Test
    fun freshIdentity_recordsIdenticonAndCollapsedAdvanced() {
        render()

        assertGolden(
            name = "MyIdentityScreen-freshIdentity",
            state = "no custom icon, hashes present, advanced collapsed, QR not generated",
        )
    }

    @Test
    fun customIcon_recordsTheSelectedAppearance() {
        myIdentityState =
            myIdentityState.copy(
                iconName = "rocket",
                iconForegroundColor = "FFFFFF",
                iconBackgroundColor = "1E88E5",
            )
        render()

        assertGolden(
            name = "MyIdentityScreen-customIcon",
            state = "custom icon (rocket/FFFFFF/1E88E5) with the change-icon button",
        )
    }

    @Test
    fun advancedExpanded_recordsHashRowsWithCopyAndInfo() {
        render()
        clickText(resText(R.string.identity_show_advanced))
        val destinationRow = composeRule.onNodeWithText(DESTINATION_HASH)
        destinationRow.performScrollTo()
        destinationRow.assertIsDisplayed()

        assertGolden(
            name = "MyIdentityScreen-advancedExpanded",
            state = "advanced card expanded: identity, destination and public-key rows",
        )
    }

    @Test
    fun displayNameSaved_recordsTheConfirmationRow() {
        render()
        composeRule
            .onNodeWithText(resText(R.string.identity_custom_display_name))
            .performTextInput("Ranger")
        composeRule.onNodeWithText(resText(R.string.identity_save)).performClick()
        composeRule.waitForIdle()

        assertGolden(
            name = "MyIdentityScreen-displayNameSaved",
            state = "display name edited and saved: success row visible, save still enabled",
        )
    }

    @Test
    fun qrDialogRecordsTheShareableFullScreen() {
        myIdentityState = myIdentityState.copy(qrCodeData = QR_PAYLOAD)
        render()
        clickText(resText(R.string.identity_full_screen))
        composeRule
            .onNodeWithContentDescription(resText(R.string.identity_qr_close))
            .assertIsDisplayed()
        // QrCodeImage decodes each bitmap on Dispatchers.Default, which waitForIdle() does not
        // wait for. Its Surface carries the "QR Code" description together with an OnClick action
        // only once the bitmap has loaded (a spinner otherwise), and the card's static QR icon is
        // not clickable — so this polls until both the quick-view card and the dialog image have
        // finished rendering. A slower run can then never capture spinners in place of the QR.
        val loadedQrImage =
            hasContentDescription(resText(R.string.qr_composables_qr_code)) and hasClickAction()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodes(loadedQrImage).fetchSemanticsNodes().size == 2
        }

        assertGolden(
            name = "MyIdentityScreen-qrDialog",
            state = "full-screen QR dialog with a generated payload, share action and copy-link button",
        )
    }

    @Test
    fun identityHashHelp_recordsTheExplanationDialog() {
        render()
        clickText(resText(R.string.identity_show_advanced))
        clickDescription(resText(R.string.identity_info_about, resText(R.string.identity_hash)))

        assertGolden(
            name = "MyIdentityScreen-identityHashHelp",
            state = "identity-hash help dialog opened from the advanced card",
        )
    }

    private fun render() {
        composeRule.setContent {
            MyIdentityScreen(
                onNavigateBack = {},
                state = myIdentityState,
            )
        }
        composeRule.waitForIdle()
    }

    private fun clickText(text: String) {
        composeRule.onNodeWithText(text).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun clickDescription(description: String) {
        composeRule.onNodeWithContentDescription(description).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private fun assertGolden(
        name: String,
        state: String,
    ) {
        val tree = composeRule.snapshotAllWindows()
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        const val IDENTITY_HASH = "7f3a9c11d0e4b28a"
        const val DESTINATION_HASH = "lxa5demo0lxdst0000000000000000000000000000"
        const val QR_PAYLOAD = "columba://add?hash=7f3a9c11d0e4b28a"
    }
}
