package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.TcpClientWizardState
import network.columba.app.viewmodel.TcpClientWizardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [TcpClientWizardScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility tree of the wizard
 * shell, pinned once per branch of the shell's own `when (state.currentStep)` mapping plus the error
 * dialog the shell owns.
 *
 * The shell has exactly three decisions to characterize, and each golden is one of them:
 *  - **step 1**: title `Choose Server`, bottom-bar label `Next`, one active step dot;
 *  - **step 2**: title `Review Settings`, bottom-bar label `Save`, two active step dots — the tree
 *    must *lose* step 1's header, because switching the label without switching the body (or vice
 *    versa) is precisely the shell-level regression a title-presence test cannot see;
 *  - **save failure**: the `AlertDialog` the shell renders over the current step (title, detail, `OK`).
 *
 * The step *bodies* are characterized by their own issues (`ReviewConfigureStep` 137,
 * `ServerSelectionStep` 138); they appear inside these trees as the shell renders them, so a step's
 * semantics move with a deliberate step change here too — that coupling is the point: the shell's
 * contract is that it renders the selected step whole.
 *
 * `TcpClientWizardViewModel` is the screen's only input besides the two navigation callbacks, so
 * every golden is produced by pinning one [TcpClientWizardState] plus the two values the shell reads
 * per frame (`canProceed()`, and the community-server list the step asks its seam for). The list is
 * the fixture's, so a future community-server catalogue edit cannot rewrite these goldens. Nothing
 * below the ViewModel seam enters the composition: no repository, no config manager, no Reticulum.
 *
 * Every golden is rendered inside [withWindowHeightDp] at a tall frame so the step's `LazyColumn`
 * composes its whole body rather than the viewport prefix (plan §2.1 note 4) — and because that
 * helper pins the frame width at 640 dp, which is what makes these trees independent of the phone
 * width layer C measures. Graphics mode stays at Robolectric's legacy default: real glyph
 * measurement belongs to layer C, and here it would make the recorded `ScrollAxisRange` pixel values
 * depend on host fonts.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting. Compare runs must
 * omit the flag entirely (`-PrecordTexts=false` still records — finding `plan-harness.md` §7.0).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TcpClientWizardScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun serverSelectionStep_matchesSemanticsSnapshot() {
        render(TcpClientWizardTestFixtures.serverSelectionState(), canProceed = false)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "TcpClientWizardScreen-serverSelection",
            state =
                "step 1 SERVER_SELECTION with nothing selected: 'Choose Server' as app-bar title and step " +
                    "header, Custom card, both community server cards, 'Next' disabled, one active step dot",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Choose Server",
            "Select a community server or enter custom connection details.",
            "Custom",
            "Enter server details manually",
            "Test Server",
            "test.example.com:4242",
            "Another Server",
            "another.example.com:5000",
            "Next",
            "Back",
        )
        assertTreeLacksContent(tree, "Review Settings", "Save", "Error", "OK")
    }

    @Test
    fun reviewConfigureStep_matchesSemanticsSnapshot() {
        render(TcpClientWizardTestFixtures.reviewConfigureState(), canProceed = true)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "TcpClientWizardScreen-reviewConfigure",
            state =
                "step 2 REVIEW_CONFIGURE for community server 'Test Server': 'Review Settings' app-bar title, " +
                    "the shell's 'Save' label, and step 1's header absent — the body switched with the label",
            tree = tree,
        )
        assertTreeHasContent(tree, "Review Settings", "Save", "Back", "Test Server", "test.example.com", "4242")
        assertTreeLacksContent(tree, "Choose Server", "Next", "Error", "OK")
    }

    @Test
    fun saveErrorDialog_matchesSemanticsSnapshot() {
        render(TcpClientWizardTestFixtures.errorState("Connection failed"), canProceed = true)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "TcpClientWizardScreen-saveErrorDialog",
            state =
                "step 2 with saveError set: the shell's AlertDialog ('Error' title, the raw failure detail, " +
                    "'OK') recorded beside the still-rendered review step, in both compose windows",
            tree = tree,
        )
        assertTreeHasContent(tree, "Error", "Connection failed", "OK", "Review Settings")
    }

    /**
     * The shell over one pinned state. [canProceed] is passed through rather than derived, because the
     * shell's contract is to hand that boolean to the bottom bar unchanged; the ViewModel's own rule for
     * it lives in `TcpClientWizardViewModelTest`.
     */
    private fun render(
        state: TcpClientWizardState,
        canProceed: Boolean,
    ) {
        val viewModel = mockk<TcpClientWizardViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.canProceed() } returns canProceed
        every { viewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers

        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    TcpClientWizardScreen(
                        onNavigateBack = {},
                        onComplete = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        // `AnimatedContent` slides the step in; capture the tree once the transition has settled.
        composeRule.mainClock.advanceTimeBy(STEP_TRANSITION_MS)
        composeRule.waitForIdle()
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the [expected]
     * strings the state is supposed to expose, not just an empty scaffold.
     */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    /** The counterpart: a state that must not render what another state renders. */
    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val leaked = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot still contains $leaked, which belong to a different wizard state; the " +
                "captured tree was:\n$tree",
            leaked.isEmpty(),
        )
    }

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        /**
         * Tall enough that the step's `LazyColumn` composes its whole body (plan §2.1 note 4), so the
         * recorded tree reports the true row set instead of the ~470x320 dp host viewport's prefix.
         */
        const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        /** Longer than the wizard's step-slide duration. */
        const val STEP_TRANSITION_MS = 1000L
    }
}
