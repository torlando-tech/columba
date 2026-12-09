package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.ui.screens.WelcomeScreenFixtures.ERROR_TEXT
import network.columba.app.ui.screens.WelcomeScreenFixtures.TYPED_NAME
import network.columba.app.ui.screens.WelcomeScreenFixtures.anonymousForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.loadingForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.namedForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.rejectedForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.resText
import network.columba.app.ui.screens.WelcomeScreenFixtures.savingForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.strictViewModel
import network.columba.app.ui.screens.onboarding.OnboardingState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [WelcomeScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 103): the
 * accessibility tree of the real screen over a strict-mocked [network.columba.app.viewmodel.OnboardingViewModel],
 * for the five states the first-launch flow can put it in.
 *
 * Each golden is the whole window ([snapshotAllWindows]) because this screen has one window and no
 * popups; a single-root capture would be identical, and using one call for every state keeps the
 * records comparable.
 *
 * The states are chosen for what they prove that a "does it render" check cannot:
 *  - the blank form renders `Continue as Anonymous Peer`, not `Continue`: the primary action's label
 *    is the only hint that a blank name is an acceptable answer;
 *  - a typed name swaps that label and fills the field;
 *  - while saving, the button carries no text at all (a spinner replaces it) and all three exits are
 *    disabled — the state that protects a half-written identity;
 *  - a rejected save adds one supporting line under the field and nothing else;
 *  - `isLoading` renders no text whatsoever: the branding, form and every exit are inside the `else`
 *    branch, so an early frame that leaked the form behind the spinner is visible in this record.
 *
 * Recorded at the plain host viewport: the body is one non-lazy `verticalScroll` column, so unlike
 * the `LazyColumn` case of plan §2.1(4) every element is composed whatever the frame, and the record
 * carries the true `VerticalScrollAxisRange`.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must
 * omit the flag entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WelcomeScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun anonymousForm_recordsBrandingNameCardAndAllThreeExits() {
        render(anonymousForm)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "WelcomeScreen-anonymousForm",
            state =
                "fresh install with no display name typed: 'Welcome to Columba' branding over the " +
                    "'Choose Your Display Name' card (empty field with the 'Anonymous Peer' " +
                    "placeholder), then the three exits — 'Continue as Anonymous Peer', 'Skip' and " +
                    "'Restore from backup' — and the 'change this later' footer",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.welcome_title),
            resText(R.string.welcome_subtitle),
            resText(R.string.welcome_choose_name),
            resText(R.string.welcome_name_desc),
            resText(R.string.welcome_display_name),
            resText(R.string.welcome_anonymous_peer),
            resText(R.string.welcome_continue_anonymous),
            resText(R.string.welcome_skip),
            resText(R.string.welcome_restore_backup),
            resText(R.string.welcome_change_later),
        )
        // "Continue" (the named variant) must not be present as its own action here.
        assertTreeLacksContent(tree, TYPED_NAME, ERROR_TEXT)
        composeRule.onNodeWithText(resText(R.string.welcome_skip), substring = false).assertIsEnabled()
        assertTrue(
            "the welcome body must publish a scroll range, or the lower half of this screen is " +
                "stranded on a small window:\n$tree",
            tree.contains("ScrollAxisRange"),
        )
    }

    @Test
    fun typedName_recordsContinueLabelWithoutTheAnonymousVariant() {
        render(namedForm)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "WelcomeScreen-namedForm",
            state =
                "the same form with 'Mesh Mouse' typed into the Display Name field: the field now " +
                    "carries that value and the primary action reads 'Continue' instead of " +
                    "'Continue as Anonymous Peer'",
            tree = tree,
        )
        assertTreeHasContent(tree, TYPED_NAME, resText(R.string.welcome_continue))
        assertTreeLacksContent(tree, resText(R.string.welcome_continue_anonymous))
    }

    @Test
    fun saving_recordsSpinnerInsteadOfTheLabelAndDisablesEveryExit() {
        render(savingForm)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "WelcomeScreen-savingForm",
            state =
                "isSaving with a name typed: the primary button shows a progress spinner instead of " +
                    "its 'Continue' label, and Skip plus 'Restore from backup' are disabled so no " +
                    "second exit can be taken mid-save",
            tree = tree,
        )
        assertTreeLacksContent(tree, resText(R.string.welcome_continue))
        composeRule.onNodeWithText(resText(R.string.welcome_skip), substring = false).assertIsNotEnabled()
        composeRule
            .onNodeWithText(resText(R.string.welcome_restore_backup), substring = false)
            .assertIsNotEnabled()
        // The name card is still on screen while saving — only the exits are blocked.
        composeRule.onNodeWithText(resText(R.string.welcome_choose_name), substring = false).assertExists()
    }

    @Test
    fun rejectedSave_recordsSupportingLineUnderTheField() {
        render(rejectedForm)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "WelcomeScreen-rejectedForm",
            state =
                "a save the ViewModel rejected (state.error set, isSaving false): one supporting " +
                    "line reading 'Could not save your settings' under the Display Name field, with " +
                    "the named form's actions still enabled so the user can retry",
            tree = tree,
        )
        assertTreeHasContent(tree, ERROR_TEXT, resText(R.string.welcome_continue))
        composeRule.onNodeWithText(resText(R.string.welcome_continue), substring = false).assertIsEnabled()
    }

    @Test
    fun loading_recordsNoTextAtAllBehindTheSpinner() {
        render(loadingForm)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "WelcomeScreen-loading",
            state =
                "isLoading true, before the persisted onboarding flag has been read: the spinner and " +
                    "nothing else — no branding, no name card, no exit — because all of that lives " +
                    "in the else branch of the loading check",
            tree = tree,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.welcome_title),
            resText(R.string.welcome_choose_name),
            resText(R.string.welcome_display_name),
            resText(R.string.welcome_continue_anonymous),
            resText(R.string.welcome_skip),
            resText(R.string.welcome_restore_backup),
            resText(R.string.welcome_change_later),
        )
        assertTrue(
            "the loading frame must render no text node at all:\n$tree",
            !tree.contains("Text = '"),
        )
    }

    private fun render(state: OnboardingState) {
        composeRule.setContent {
            MaterialTheme {
                WelcomeScreen(
                    onOnboardingComplete = {},
                    onImportData = {},
                    viewModel = strictViewModel(state),
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the
     * [expected] strings the state is supposed to expose, not just an empty scaffold.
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

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
            present.isEmpty(),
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
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional):\n" +
                differenceReport(recorded, contents),
            recorded.trim() == contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** First differing line pair, so a drift failure points at the node that moved. */
    private fun differenceReport(
        recorded: String,
        actual: String,
    ): String {
        val recordedLines = recorded.trim().lines()
        val actualLines = actual.trim().lines()
        val index =
            (0 until maxOf(recordedLines.size, actualLines.size))
                .firstOrNull { i -> recordedLines.getOrNull(i) != actualLines.getOrNull(i) }
                ?: return "<files equal after trim>"
        return "first difference at line ${index + 1}:\n" +
            "  recorded: ${recordedLines.getOrNull(index) ?: "<eof>"}\n" +
            "  actual:   ${actualLines.getOrNull(index) ?: "<eof>"}"
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }
}
