package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.migration.ExportResult
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.MigrationUiState
import network.columba.app.viewmodel.MigrationViewModel
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [MigrationScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the whole
 * screen as committed text, one golden per state worth pinning.
 *
 * [MigrationScreenTest] and [MigrationScreenPasswordDialogTest] assert individual nodes exist.
 * None of it can see a semantics regression: this screen's meaning lives almost entirely in
 * plain `Text` — which stats are being exported, the pluralized per-kind counts in the import
 * confirm dialog, whether the restart is blocking (no dismiss affordance at all) — so dropping
 * a count line or making the blocking dialog dismissible keeps every existing assertion green
 * while users with a screen reader lose the information or can break a service restart.
 *
 * Four goldens: [MigrationUiState.Idle] with a populated export preview (the full both-cards
 * tree with pluralized stat lines), [MigrationUiState.Exporting] (percent + disabled affordances),
 * [MigrationUiState.WrongPassword] (the unlock dialog carrying its error line), and
 * [MigrationUiState.RestartingService] (the deliberately button-less blocking dialog).
 *
 * Deliberately NOT golden-ed: [MigrationUiState.ImportPreview]'s confirm dialog renders
 * `exportedAt` through `SimpleDateFormat(..., Locale.getDefault())`, so any tree of it is
 * locale/timezone-fragile between dev box and CI runner; and `ImportComplete`/`Loading`'s extra
 * content is a transient `SnackbarHost` entry whose presence depends on how far the test clock
 * advanced. Both are pinned behaviorally in [MigrationScreenTest] instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MigrationScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private fun render(uiState: MigrationUiState, exportPreview: ExportResult? = null) {
        val viewModel = mockk<MigrationViewModel>()
        every { viewModel.uiState } returns MutableStateFlow(uiState)
        every { viewModel.exportProgress } returns MutableStateFlow(0f)
        every { viewModel.importProgress } returns MutableStateFlow(0f)
        every { viewModel.exportPreview } returns MutableStateFlow(exportPreview)
        every { viewModel.includeAttachments } returns MutableStateFlow(true)
        every { viewModel.onExportSaveDialogLaunched() } just Runs
        every { viewModel.resetState() } just Runs
        composeTestRule.setContent {
            MigrationScreen(
                viewModel = viewModel,
                onNavigateBack = {},
                onImportComplete = {},
            )
        }
    }

    @Test
    fun idle_recordsBothCardsWithExportPreviewStats() {
        render(
            MigrationUiState.Idle,
            exportPreview =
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
        assertSemanticsSnapshot(
            "MigrationScreen-idle",
            "Idle with a populated export preview: export and import cards, pluralized " +
                "per-kind counts, attachment checkbox, both action buttons.",
            screenTree(),
        )
    }

    @Test
    fun exporting_recordsPercentWithDisabledAffordances() {
        render(MigrationUiState.Exporting)
        assertSemanticsSnapshot(
            "MigrationScreen-exporting",
            "Exporting: progress percent text plus export button and attachment checkbox " +
                "rendered in their disabled configuration.",
            screenTree(),
        )
    }

    @Test
    fun wrongPassword_recordsUnlockDialogWithErrorLine() {
        render(MigrationUiState.WrongPassword(android.net.Uri.EMPTY))
        assertSemanticsSnapshot(
            "MigrationScreen-wrongPassword",
            "WrongPassword: the import unlock dialog with its incorrect-password error " +
                "message, single password field, Unlock and Cancel actions.",
            screenTree(),
        )
    }

    @Test
    fun restartingService_recordsBlockingDialogWithoutButtons() {
        val result =
            network.columba.app.migration.ImportResult.Success(
                identitiesImported = 1,
                messagesImported = 2,
                contactsImported = 3,
                announcesImported = 4,
                peerIdentitiesImported = 0,
                interfacesImported = 5,
                customThemesImported = 6,
            )
        render(MigrationUiState.RestartingService(result))
        assertSemanticsSnapshot(
            "MigrationScreen-restartingService",
            "RestartingService: blocking dialog with spinner, title and body texts and no " +
                "dismiss affordance — the tree must stay button-less.",
            screenTree(),
        )
    }

    /** All windows merged — what a screen reader actually walks, dialogs included. */
    private fun screenTree(): String = composeTestRule.snapshotAllWindows()

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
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
}
