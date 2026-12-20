package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.data.repository.CustomThemeData
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [ThemeManagementScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1,
 * issue 096): the accessibility tree of the real screen over a strict-mocked
 * [ThemeManagementViewModel] — the screen's only seam, reached through its default
 * `hiltViewModel()` parameter, so the production composable is rendered untouched.
 *
 * Four states, one per surface the screen can put on screen:
 *  - empty: the two-line "no themes yet" prompt, with no card and no row action at all;
 *  - populated: one merged card per theme — name, description only when it has one, and the row's
 *    single spoken action `More options` — with the empty prompt gone;
 *  - the row overflow menu open: `Apply Theme` / `Edit` / `Delete`, the entire per-theme action
 *    set, which lives in a popup window of its own and reaches no non-visual user otherwise;
 *  - the delete confirmation: the dialog body naming the theme, plus both answers.
 *
 * Recorded inside `withWindowHeightDp(800)` per plan §2.1(4): a `LazyColumn` composes only its
 * viewport, so an unwrapped golden would characterize the visible prefix and report a bogus
 * `rowCount`/`ScrollAxisRange`. The tall frame composes both fixture rows (`maxValue=0.0`) and
 * keeps the menu anchor far from the frame's bottom edge, where a popup composes no items.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `ui/src/test/resources/semantics/` instead of asserting; compare
 * runs must omit the flag entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeManagementScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun emptyThemeList_recordsPromptAndCreateActionWithoutAnyRow() {
        render(emptyList())

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        assertSnapshot(
            name = "ThemeManagementScreen-empty",
            state =
                "no custom themes: 'Custom Themes' top bar with the 'Back' action, the 'Create " +
                    "Theme' floating action button, and the two-line 'No custom themes yet' " +
                    "prompt; no theme card and no row action",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Custom Themes",
            "Back",
            "Create Theme",
            "No custom themes yet",
            "Create your first theme",
        )
        assertTreeLacksContent(tree, "More options", "Apply Theme", "Delete Theme?")
    }

    @Test
    fun populatedThemeList_recordsOneCardPerThemeWithItsRowAction() {
        render(THEMES)

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        assertSnapshot(
            name = "ThemeManagementScreen-themeList",
            state =
                "two custom themes, the first with a description line and the second with a " +
                    "blank description (so the omitted second line is part of the record); each " +
                    "card is merged and carries one 'More options' action",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Custom Themes",
            ThemeManagementScreenFixtures.THEME_ONE_NAME,
            ThemeManagementScreenFixtures.THEME_ONE_DESCRIPTION,
            ThemeManagementScreenFixtures.THEME_TWO_NAME,
        )
        assertTreeLacksContent(tree, "No custom themes yet", "Delete Theme?")
        assertTrue(
            "exactly one row action per theme card:\n$tree",
            countOccurrences(tree, "More options") == THEMES.size,
        )
        assertTrue(
            "the list must compose both fixture rows for this golden to characterize them:\n$tree",
            tree.contains("rowCount=${THEMES.size}"),
        )
    }

    @Test
    fun rowOverflowMenu_recordsApplyEditAndDeleteItems() {
        render(THEMES)
        composeRule.onAllNodesWithContentDescription("More options")[0].performClick()
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThemeManagementScreen-overflowMenu",
            state =
                "the first theme card's overflow menu open: 'Apply Theme', 'Edit' and 'Delete' " +
                    "in that order, in the popup window the menu hosts its content in",
            tree = tree,
        )
        assertTreeHasContent(tree, "Apply Theme", "Edit", "Delete")
        assertTreeLacksContent(tree, "Delete Theme?")
    }

    @Test
    fun deleteConfirmation_recordsDialogNamingTheTheme() {
        render(THEMES)
        composeRule.onAllNodesWithContentDescription("More options")[1].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThemeManagementScreen-deleteDialog",
            state =
                "delete confirmation opened from the second theme card ('Ember Ash', the one " +
                    "with a blank description): title, body naming that theme, and both answers",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Delete Theme?",
            "Are you sure you want to delete \"${ThemeManagementScreenFixtures.THEME_TWO_NAME}\"? " +
                "This action cannot be undone.",
            "Delete",
            "Cancel",
        )
    }

    private fun render(themes: List<CustomThemeData>) {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    ThemeManagementScreen(
                        onBackClick = {},
                        onCreateTheme = {},
                        onEditTheme = {},
                        onApplyTheme = {},
                        themes = themes,
                        onDeleteTheme = {},
                    )
                }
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

    private fun countOccurrences(
        haystack: String,
        needle: String,
    ): Int = haystack.split(needle).size - 1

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
        // Module-aware: this test lives in :ui, so its goldens live in :ui's test
        // resources; the bare-module spelling covers a test task whose working
        // dir is the module dir, the "ui/" spelling one whose dir is the repo root.
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(dir, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        /**
         * Tall enough that the `LazyColumn` composes every fixture row, and far enough from the
         * popup anchor that the overflow menu composes its items.
         */
        const val GOLDEN_WINDOW_HEIGHT_DP = 800

        val THEMES =
            listOf(
                ThemeManagementScreenFixtures.themeWithDescription,
                ThemeManagementScreenFixtures.themeWithoutDescription,
            )
    }
}
