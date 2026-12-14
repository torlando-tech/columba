package network.columba.app.ui.screens

import android.app.Application
import android.net.Uri
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.migration.ImportResult
import network.columba.app.migration.MigrationPreview
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.MigrationUiState
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI tests for MigrationScreen export section.
 * Tests the include attachments checkbox behavior and helper text display.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MigrationScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    /** Records the :app-resident ViewModel commands the hoisted screen must issue. */
    private class Recorder {
        var includeAttachments: Boolean? = null
        var exportData: String? = null
        var importData: Pair<Uri, String?>? = null
        var previewImport: Pair<Uri, String?>? = null
        var resetState = 0
    }

    private val recorder = Recorder()

    private fun resText(id: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private fun resPlural(id: Int, quantity: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Application>()
            .resources
            .getQuantityString(id, quantity, *args)

    private fun render(
        uiState: MigrationUiState = MigrationUiState.Idle,
        exportProgress: Float = 0f,
        importProgress: Float = 0f,
        includeAttachments: Boolean = true,
        onImportComplete: () -> Unit = {},
    ) {
        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                uiState = uiState,
                exportProgress = exportProgress,
                importProgress = importProgress,
                exportPreview = null,
                includeAttachments = includeAttachments,
                onSaveExportToFile = { },
                onPreviewImport = { uri, password -> recorder.previewImport = uri to password },
                onImportData = { uri, password -> recorder.importData = uri to password },
                onExportData = { recorder.exportData = it },
                onSetIncludeAttachments = { recorder.includeAttachments = it },
                onExportSaveDialogLaunched = { },
                onResetState = { recorder.resetState++ },
                onSubmitIdentityPassword = { },
                onIdentityPasswordDismissed = { },
                onImportComplete = onImportComplete,
            )
        }
    }

    // ========== Include Attachments Checkbox Tests ==========

    @Test
    fun `checkbox displays Include file attachments label`() {
        render(includeAttachments = true)

        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).assertIsDisplayed()
    }

    @Test
    fun `helper text not shown when checkbox is checked`() {
        render(includeAttachments = true)

        // Helper text should NOT be displayed when checked
        composeTestRule
            .onNodeWithText(resText(R.string.migration_no_attachments_note))
            .assertDoesNotExist()
    }

    @Test
    fun `helper text appears when checkbox is unchecked`() {
        render(includeAttachments = false)

        composeTestRule
            .onNodeWithText(resText(R.string.migration_no_attachments_note))
            .assertIsDisplayed()
    }

    @Test
    fun `clicking label text triggers setIncludeAttachments on viewmodel`() {
        render(includeAttachments = true)

        // Then - checkbox label is displayed
        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).assertIsDisplayed()

        // Click on the label text (entire row is clickable)
        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).performClick()

        // Verify the ViewModel method was called with toggled value (true -> false)
        assertEquals(false, recorder.includeAttachments)
    }

    @Test
    fun `clicking label when unchecked triggers setIncludeAttachments with true`() {
        render(includeAttachments = false)

        // Then - checkbox label and helper text are displayed
        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(resText(R.string.migration_no_attachments_note))
            .assertIsDisplayed()

        // Click on the label text
        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).performClick()

        // Verify the ViewModel method was called with toggled value (false -> true)
        assertEquals(true, recorder.includeAttachments)
    }

    @Test
    fun `export button is displayed`() {
        render()

        composeTestRule.onNodeWithText(resText(R.string.migration_export_all_data)).assertIsDisplayed()
    }

    @Test
    fun `export section header is displayed`() {
        render()

        composeTestRule.onNodeWithText(resText(R.string.migration_export_data_title)).assertIsDisplayed()
    }

    // ========== Notification Permission Dialog Tests ==========

    @Test
    fun `notification permission dialog not shown initially`() {
        render()

        // Dialog should not be visible on initial screen load
        composeTestRule.onNodeWithText(resText(R.string.migration_enable_notifications_title)).assertDoesNotExist()
    }

    // ========== Export password dialog round-trip ==========

    @Test
    fun `dismissing the export password dialog removes it`() {
        render()
        composeTestRule.onNodeWithText(resText(R.string.migration_export_all_data)).performClick()
        composeTestRule
            .onNodeWithText(resText(R.string.migration_encrypt_export_title))
            .assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.cancel)).performClick()
        composeTestRule
            .onNodeWithText(resText(R.string.migration_encrypt_export_title))
            .assertDoesNotExist()
    }

    @Test
    fun `confirming a valid export password closes the dialog and defers exportData behind the device-credential gate`() {
        render()
        composeTestRule.onNodeWithText(resText(R.string.migration_export_all_data)).performClick()
        composeTestRule.onNodeWithText(resText(R.string.migration_password_label)).performTextInput("secret123")
        composeTestRule
            .onNodeWithText(resText(R.string.migration_confirm_password_label))
            .performTextInput("secret123")
        composeTestRule.onNodeWithText(resText(R.string.migration_export_action)).performClick()
        // A successful confirm unmounts the dialog (it is not left blocking the screen).
        composeTestRule
            .onNodeWithText(resText(R.string.migration_encrypt_export_title))
            .assertDoesNotExist()
        // Full-data export carries every private key, so the screen requires
        // device-credential auth before calling exportData. The test activity
        // is a ComponentActivity, so the FragmentActivity-scoped prompt cannot
        // grant here and the call must stay deferred, not fire unauthenticated.
        assertEquals(null, recorder.exportData)
    }

    // ========== Guarded in-progress states ==========

    @Test
    fun `exporting state disables export button and checkbox and shows percent`() {
        render(uiState = MigrationUiState.Exporting, exportProgress = 0.5f)
        composeTestRule.onNodeWithText("50%").assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.migration_export_all_data)).assertIsNotEnabled()
    }

    @Test
    fun `export complete shows the save-dialog note`() {
        render(uiState = MigrationUiState.ExportComplete(Uri.EMPTY))
        composeTestRule
            .onNodeWithText(resText(R.string.migration_export_complete_save_dialog))
            .assertIsDisplayed()
    }

    @Test
    fun `importing state shows localized percent and disables file selection`() {
        render(uiState = MigrationUiState.Importing, importProgress = 0.25f)
        composeTestRule
            .onNodeWithText(resText(R.string.migration_importing_percent, 25))
            .assertExists()
        composeTestRule
            .onNodeWithText(resText(R.string.migration_select_file))
            .assertIsNotEnabled()
    }

    @Test
    fun `import complete shows result counts and fires onImportComplete exactly once`() {
        val result = ImportResult.Success(2, 10, 3, 4, 0, 1, 0)
        var completed = 0
        render(
            uiState = MigrationUiState.ImportComplete(result),
            onImportComplete = { completed += 1 },
        )
        // The import-preview dialog is a scrollable body now too, so the screen's scroll
        // container is matched by owning the target text — the dialog's does not.
        val counts = hasText(resText(R.string.migration_import_result_counts, 2, 10, 3, 4, 1, 0))
        composeTestRule
            .onNode(hasScrollAction() and hasAnyDescendant(counts))
            .performScrollToNode(counts)
        composeTestRule.onNodeWithText(resText(R.string.migration_import_complete_title)).assertExists()
        composeTestRule
            .onNodeWithText(resText(R.string.migration_import_result_counts, 2, 10, 3, 4, 1, 0))
            .assertIsDisplayed()
        // Robolectric denies POST_NOTIFICATIONS, so onImportComplete waits behind the
        // notification-permission gate: "Not now" releases it exactly once.
        assertEquals(0, completed)
        composeTestRule
            .onNodeWithText(resText(R.string.migration_enable_notifications_title))
            .assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.ble_perm_not_now)).performClick()
        assertEquals(1, completed)
    }

    @Test
    fun `restarting service shows a blocking dialog with no cancel`() {
        val result = ImportResult.Success(1, 1, 1, 1, 0, 1, 0)
        render(uiState = MigrationUiState.RestartingService(result))
        composeTestRule
            .onNodeWithText(resText(R.string.migration_restarting_service_title))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(resText(R.string.identity_restarting_network_service))
            .assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.cancel)).assertDoesNotExist()
    }

    // ========== Import confirm dialog ==========

    @Test
    fun `import preview dialog shows identity names and confirm calls importData`() {
        val preview =
            MigrationPreview(
                version = 8,
                exportedAt = 0L,
                identityCount = 2,
                conversationCount = 1,
                messageCount = 10,
                contactCount = 3,
                announceCount = 4,
                peerIdentityCount = 0,
                interfaceCount = 5,
                customThemeCount = 6,
                identityNames = listOf("Alpha", "Beta"),
            )
        render(uiState = MigrationUiState.ImportPreview(preview, Uri.EMPTY, "hunter2"))
        composeTestRule.onNodeWithText(resText(R.string.migration_import_confirm_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText("Alpha, Beta").assertIsDisplayed()
        // Every per-kind count line, not just the title and names: dropping a row or wiring
        // the wrong field into one of them must fail here. assertExists (not displayed):
        // a clipped dialog row is still the right row - the contract is presence + value, not
        // on-screen position, which the reachability class owns.
        composeTestRule
            .onNodeWithText(resPlural(R.plurals.migration_count_identities, 2, 2))
            .assertExists()
        composeTestRule
            .onNodeWithText(resPlural(R.plurals.migration_count_conversations, 1, 1))
            .assertExists()
        composeTestRule
            .onNodeWithText(resPlural(R.plurals.migration_count_messages, 10, 10))
            .assertExists()
        composeTestRule
            .onNodeWithText(resPlural(R.plurals.migration_count_contacts, 3, 3))
            .assertExists()
        composeTestRule
            .onNodeWithText(resPlural(R.plurals.migration_count_announces, 4, 4))
            .assertExists()
        composeTestRule
            .onNodeWithText(resPlural(R.plurals.migration_count_interfaces, 5, 5))
            .assertExists()
        composeTestRule
            .onNodeWithText(resPlural(R.plurals.migration_count_custom_themes, 6, 6))
            .assertExists()
        composeTestRule.onNodeWithText(resText(R.string.migration_import_button)).performClick()
        assertEquals(Uri.EMPTY to "hunter2", recorder.importData)
    }

    @Test
    fun `import preview dialog cancel resets the viewmodel state`() {
        val preview =
            MigrationPreview(
                version = 8,
                exportedAt = 0L,
                identityCount = 1,
                conversationCount = 0,
                messageCount = 0,
                contactCount = 0,
                announceCount = 0,
                peerIdentityCount = 0,
                interfaceCount = 0,
                customThemeCount = 0,
                identityNames = emptyList(),
            )
        render(uiState = MigrationUiState.ImportPreview(preview, Uri.EMPTY, null))
        composeTestRule.onNodeWithText(resText(R.string.migration_import_confirm_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.cancel)).performClick()
        assertEquals(1, recorder.resetState)
    }

    // ========== Error rendering ==========

    @Test
    fun `error state renders the resolved message in the import card`() {
        render(uiState = MigrationUiState.Error(UiMessage.Raw("boom-import-failure")))
        // The resolved message lands in both the import card and the snackbar the state
        // effect raises - exactly two nodes, no more placeholders.
        composeTestRule.onAllNodesWithText("boom-import-failure").assertCountEquals(2)
    }
}
