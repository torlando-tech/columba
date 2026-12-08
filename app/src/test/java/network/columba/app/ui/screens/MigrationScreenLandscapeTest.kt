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
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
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
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §5): in a short landscape window
 * (320dp tall) the back action must stay inside the visible frame and the import card's
 * `Select Migration File` button — the last content row, sitting under the export stats, the
 * attachment checkbox and the export button — must stay reachable through the screen's scroll
 * container.
 *
 * At 320dp of height only the top of the export card fits the fold; the whole point of this
 * class is that the scroll range below the fold still exists. A layout change that drops the
 * screen's `verticalScroll` or caps its height keeps Layers A and B green (they render at the
 * default viewport) while the primary import action becomes permanently unopenable in
 * landscape.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
class MigrationScreenLandscapeTest {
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
    fun shortLandscape_backActionAndLastContentRowStayReachable() {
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
            withWindowHeightDp(320) {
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
