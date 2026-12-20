package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowUi
import network.columba.app.ui.model.ThreadSheetUiState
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
 * Layer A for the threads sheet (`.scratch/ui-extraction-harness/plan-harness.md` §1): the
 * merged accessibility tree of [ThreadSheet] recorded as text, so a later extraction of
 * `ui/screens` into `:ui` can be shown to expose the same nodes — header actions, search
 * field, the pinned Main row, section labels, the unread/pin indicators, and the pinned
 * Dormant/Archived footers with their counts.
 *
 * [ThreadSheet] hosts itself in a `ModalBottomSheet`, i.e. in a compose root of its own, so
 * the golden goes through [snapshotAllWindows] and is guarded by [assertSnapshotHasContent]:
 * a capture of the empty host window alone would otherwise record a scaffold-only golden that
 * then passes forever.
 *
 * Timestamps in the fixture are pinned to one instant so every row renders `Now`; a fixture
 * timestamp of `now - N*60_000` would bake the host clock's minute boundaries into the golden.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `ui/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class ThreadSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    /** One instant for every row, so `relativeThreadTime` renders `Now` everywhere. */
    private val now = System.currentTimeMillis()

    private fun row(
        hex: String,
        title: String?,
        unread: Int = 0,
        autoTitle: String? = null,
        preview: String = "",
    ) = ThreadRowUi(
        threadIdHex = hex,
        title = title,
        autoTitle = autoTitle,
        preview = preview,
        timestamp = now,
        unreadCount = unread,
    )

    private fun setSheet(sheetState: ThreadSheetUiState) {
        composeTestRule.setContent {
            MaterialTheme {
                ThreadSheet(
                    state = sheetState,
                    onDismiss = {},
                    onThreadClick = {},
                    onMainClick = {},
                    onCreateThread = {},
                    onRename = { _, _ -> },
                    onMarkRead = {},
                    onArchive = {},
                    onUnarchive = {},
                    onReopenThread = {},
                    onDelete = {},
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun populatedSheet_matchesSemanticsSnapshot() {
        setSheet(
            ThreadSheetUiState(
                active =
                    listOf(
                        row("01", "Trip planning", unread = 3, preview = "hotel is booked"),
                        row("02", null, autoTitle = "Build notes", unread = 1),
                    ),
                dormant = listOf(row("03", "Aleph mesh", preview = "partial demo page loads now")),
                archived = listOf(row("04", "Archived work", unread = 2)),
                main = ThreadMainRowUi(preview = "hello", timestamp = now, unreadCount = 2),
                currentThreadIdHex = "01",
            ),
        )

        val tree = composeTestRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThreadSheet",
            state =
                "two active threads (01 current with 3 unread, 02 automatic title), 1 dormant, " +
                    "1 archived, Main with 2 unread, no query",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            resText(R.string.thread_sheet_title),
            resText(R.string.thread_sheet_close),
            resText(R.string.thread_sheet_new_thread),
            resText(R.string.thread_search_hint),
            resText(R.string.thread_sheet_section_active),
            resText(R.string.thread_chip_main),
            resText(R.string.thread_sheet_section_dormant),
            resText(R.string.thread_sheet_section_archived),
            resText(R.string.thread_more_actions),
            resText(R.string.thread_current_indicator),
            "Trip planning",
            "Build notes",
        )
    }

    @Test
    fun selectionMode_matchesSemanticsSnapshot() {
        setSheet(
            ThreadSheetUiState(
                active = listOf(row("01", "Trip planning", unread = 3, preview = "hotel is booked")),
                main = ThreadMainRowUi(preview = "hello", timestamp = now),
                currentThreadIdHex = "01",
            ),
        )

        // The contextual bar replaces the header, so the selection tree is a different
        // surface than the default one and needs its own golden.
        composeTestRule.onNodeWithText("Trip planning").performTouchInput { longClick() }
        composeTestRule.waitForIdle()

        val tree = composeTestRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThreadSheet-selectionMode",
            state = "single thread selected by long press (contextual bar replaces the header)",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            resText(R.string.thread_selection_exit),
            resText(R.string.thread_action_archive),
            resText(R.string.thread_more_actions),
            "Trip planning",
        )
    }

    @Test
    fun emptySheet_matchesSemanticsSnapshot() {
        setSheet(ThreadSheetUiState(main = ThreadMainRowUi(timestamp = now)))

        val tree = composeTestRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThreadSheet-empty",
            state = "no threads at all (empty guidance row, no pinned section footers)",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            resText(R.string.thread_sheet_empty),
            resText(R.string.thread_chip_main),
        )
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the
     * localized [expected] strings of the sheet, not just an `Unmerged` scaffold.
     */
    private fun assertSnapshotHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * Strips the JVM identity of the `CustomAccessibilityAction` lambdas the swipeable rows
     * publish. `printToString` spells them `ThreadSheetRowsKt$$Lambda/0x…@<hash>`, which the
     * shared sanitizer (folding `package.Class@hex`) does not match because of the
     * `$$Lambda/0x…` spelling, so the raw hash would drift on every JVM. The action's `label=`
     * survives: the announced swipe action is what the golden pins, never the lambda identity.
     */
    private fun String.redactLambdaIdentities(): String = replace(Regex("""Lambda/0x[0-9a-fA-F]+@[0-9a-fA-F]+"""), "Lambda@<id>")

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.redactLambdaIdentities().trimEnd()}\n"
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
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }
}
