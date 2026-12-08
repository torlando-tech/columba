package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.R
import network.columba.app.migration.ExportResult
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.MigrationUiState
import network.columba.app.viewmodel.MigrationViewModel
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C of the UI extraction harness for [MigrationScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §5): at the largest font scale the
 * screen must stay operable — the back action is never pushed off-screen and the last content
 * row (the `Select Migration File` button closing the import card, below the stats, the
 * checkbox and the export button) is reachable through the screen's scroll container.
 *
 * Layers A and B run at the default viewport, where this screen's two cards fit without
 * scrolling; they cannot see a layout change that eats the remaining scroll range. At
 * `fontScale 2f` every text line grows, so a lost `verticalScroll` or a spurious fixed-height
 * constraint makes the import card's action permanently unreachable while Layers A and B stay
 * green.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MigrationScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private fun resText(id: Int, vararg args: Any): String =
        androidx.test.core.app.ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    @Test
    fun fontScale2_backActionAndLastContentRowStayReachable() {
        val viewModel = mockk<MigrationViewModel>()
        every { viewModel.uiState } returns MutableStateFlow(MigrationUiState.Idle)
        every { viewModel.exportProgress } returns MutableStateFlow(0f)
        every { viewModel.importProgress } returns MutableStateFlow(0f)
        // Loaded screen: the six export-preview count rows must be present so the reachability
        // contract covers the loaded layout, not the loading spinner.
        every { viewModel.exportPreview } returns
            MutableStateFlow(
                ExportResult.Success(
                    identityCount = 3,
                    messageCount = 42,
                    contactCount = 7,
                    announceCount = 5,
                    peerIdentityCount = 2,
                    interfaceCount = 4,
                    customThemeCount = 1,
                    callHistoryCount = 9,
                ),
            )
        every { viewModel.includeAttachments } returns MutableStateFlow(true)
        every { viewModel.onExportSaveDialogLaunched() } just Runs
        every { viewModel.resetState() } just Runs

        composeTestRule.setContent {
            WithFontScale(2f) {
                MigrationScreen(
                    viewModel = viewModel,
                    onNavigateBack = {},
                    onImportComplete = {},
                )
            }
        }

        assertWithinWindow(
            composeTestRule
                .onAllNodesWithContentDescription(resText(R.string.identity_navigate_back))
                .onFirst(),
        )

        val selectFileText = resText(R.string.migration_select_file)
        composeTestRule
            .onNode(hasScrollAction())
            .performScrollToNode(hasText(selectFileText))
        val selectFile = composeTestRule.onNodeWithText(selectFileText)
        assertWithinWindow(selectFile)
        selectFile.assertIsDisplayed()
    }
}
