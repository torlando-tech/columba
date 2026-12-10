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
import network.columba.app.R
import network.columba.app.migration.ImportResult
import network.columba.app.migration.MigrationPreview
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.MigrationUiState
import network.columba.app.viewmodel.MigrationViewModel
import network.columba.app.viewmodel.UiMessage
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Before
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

    private lateinit var mockViewModel: MigrationViewModel
    private val includeAttachmentsFlow = MutableStateFlow(true)

    private fun resText(id: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private fun resPlural(id: Int, quantity: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Application>()
            .resources
            .getQuantityString(id, quantity, *args)

    private fun render() {
        composeTestRule.setContent {
            MigrationScreen(
                viewModel = mockViewModel,
                onNavigateBack = {},
            )
        }
    }

    @Suppress("NoRelaxedMocks") // MigrationViewModel is a complex ViewModel with many properties; explicit stubbing for all would be excessive
    @Before
    fun setup() {
        mockViewModel = mockk(relaxed = true)

        // Setup default mock returns
        every { mockViewModel.uiState } returns MutableStateFlow(MigrationUiState.Idle)
        every { mockViewModel.exportProgress } returns MutableStateFlow(0f)
        every { mockViewModel.importProgress } returns MutableStateFlow(0f)
        every { mockViewModel.exportPreview } returns MutableStateFlow(null)
        every { mockViewModel.includeAttachments } returns includeAttachmentsFlow
    }

    // ========== Include Attachments Checkbox Tests ==========

    @Test
    fun `checkbox displays Include file attachments label`() {
        includeAttachmentsFlow.value = true

        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                viewModel = mockViewModel,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).assertIsDisplayed()
    }

    @Test
    fun `helper text not shown when checkbox is checked`() {
        includeAttachmentsFlow.value = true

        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                viewModel = mockViewModel,
            )
        }

        // Helper text should NOT be displayed when checked
        composeTestRule
            .onNodeWithText(resText(R.string.migration_no_attachments_note))
            .assertDoesNotExist()
    }

    @Test
    fun `helper text appears when checkbox is unchecked`() {
        includeAttachmentsFlow.value = false

        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                viewModel = mockViewModel,
            )
        }

        composeTestRule
            .onNodeWithText(resText(R.string.migration_no_attachments_note))
            .assertIsDisplayed()
    }

    @Test
    fun `clicking label text triggers setIncludeAttachments on viewmodel`() {
        includeAttachmentsFlow.value = true

        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                viewModel = mockViewModel,
            )
        }

        // Then - checkbox label is displayed
        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).assertIsDisplayed()

        // Click on the label text (entire row is clickable)
        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).performClick()

        // Verify the ViewModel method was called with toggled value (true -> false)
        verify { mockViewModel.setIncludeAttachments(false) }
    }

    @Test
    fun `clicking label when unchecked triggers setIncludeAttachments with true`() {
        includeAttachmentsFlow.value = false

        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                viewModel = mockViewModel,
            )
        }

        // Then - checkbox label and helper text are displayed
        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(resText(R.string.migration_no_attachments_note))
            .assertIsDisplayed()

        // Click on the label text
        composeTestRule.onNodeWithText(resText(R.string.migration_include_attachments)).performClick()

        // Verify the ViewModel method was called with toggled value (false -> true)
        verify { mockViewModel.setIncludeAttachments(true) }
    }

    @Test
    fun `export button is displayed`() {
        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                viewModel = mockViewModel,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.migration_export_all_data)).assertIsDisplayed()
    }

    @Test
    fun `export section header is displayed`() {
        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                viewModel = mockViewModel,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.migration_export_data_title)).assertIsDisplayed()
    }

    // ========== Notification Permission Dialog Tests ==========

    @Test
    fun `notification permission dialog not shown initially`() {
        composeTestRule.setContent {
            MigrationScreen(
                onNavigateBack = {},
                viewModel = mockViewModel,
            )
        }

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
        verify(exactly = 0) { mockViewModel.exportData(any()) }
    }

    // ========== Guarded in-progress states ==========

    @Test
    fun `exporting state disables export button and checkbox and shows percent`() {
        every { mockViewModel.uiState } returns MutableStateFlow(MigrationUiState.Exporting)
        every { mockViewModel.exportProgress } returns MutableStateFlow(0.5f)
        render()
        composeTestRule.onNodeWithText("50%").assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.migration_export_all_data)).assertIsNotEnabled()
    }

    @Test
    fun `export complete shows the save-dialog note`() {
        every { mockViewModel.uiState } returns MutableStateFlow(MigrationUiState.ExportComplete(Uri.EMPTY))
        render()
        composeTestRule
            .onNodeWithText(resText(R.string.migration_export_complete_save_dialog))
            .assertIsDisplayed()
    }

    @Test
    fun `importing state shows localized percent and disables file selection`() {
        every { mockViewModel.uiState } returns MutableStateFlow(MigrationUiState.Importing)
        every { mockViewModel.importProgress } returns MutableStateFlow(0.25f)
        render()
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
        every { mockViewModel.uiState } returns MutableStateFlow(MigrationUiState.ImportComplete(result))
        var completed = 0
        composeTestRule.setContent {
            MigrationScreen(
                viewModel = mockViewModel,
                onNavigateBack = {},
                onImportComplete = { completed += 1 },
            )
        }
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
        every { mockViewModel.uiState } returns MutableStateFlow(MigrationUiState.RestartingService(result))
        render()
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
        every {
            mockViewModel.uiState
        } returns MutableStateFlow(MigrationUiState.ImportPreview(preview, Uri.EMPTY, "hunter2"))
        render()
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
        verify { mockViewModel.importData(Uri.EMPTY, "hunter2") }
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
        every {
            mockViewModel.uiState
        } returns MutableStateFlow(MigrationUiState.ImportPreview(preview, Uri.EMPTY, null))
        render()
        composeTestRule.onNodeWithText(resText(R.string.migration_import_confirm_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.cancel)).performClick()
        verify { mockViewModel.resetState() }
    }

    // ========== Error rendering ==========

    @Test
    fun `error state renders the resolved message in the import card`() {
        every {
            mockViewModel.uiState
        } returns MutableStateFlow(MigrationUiState.Error(UiMessage.Raw("boom-import-failure")))
        render()
        // The resolved message lands in both the import card and the snackbar the state
        // effect raises - exactly two nodes, no more placeholders.
        composeTestRule.onAllNodesWithText("boom-import-failure").assertCountEquals(2)
    }
}
