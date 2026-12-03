package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.snapshotTree
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowUi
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
 * Layer A (semantics goldens) for the row composables of `ThreadSheetRows.kt`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 098).
 *
 * Issue 097 pinned the sheet shell (`ThreadSheetTest`); these goldens pin the ROWS: one
 * composable per snapshot, rendered from that composable rather than the whole sheet, so a
 * drift names the row that changed instead of the screen that contains it. Together they fix
 * the anatomy the extraction must reproduce — title resolution, the secondary line's
 * unread/preview/time choice, the relative-time string, the unread badge's announcement, the
 * swipe action's TalkBack spelling, and the `⋮` menu's contentDescription.
 *
 * The states chosen are the ones where the row makes a decision, not the cross product:
 * unread + current, read + preview, selection mode, the Archived variant (whose swipe label is
 * the un-archive one), the pinned Main row, the section chrome, the capped badge, and the
 * delete confirmation.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting against
 * them (omit the flag entirely to compare — `-PrecordTexts=false` would still record).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class ThreadSheetRowsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun unreadCurrentRowMatchesSemanticsSnapshot() {
        setRow(fixtureThreadRow(unreadCount = 3), isCurrent = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            // Title, the secondary line's "N unread · time" form, the trailing relative time.
            "Trip planning",
            "3 unread · 7m",
            "7m",
            // The current row's pin, and the trailing overflow button.
            "Current thread",
            "Thread actions",
        )
        assertSnapshot(
            "ThreadSheetRows_unreadCurrentRow",
            "active-list row, 3 unread, marked current, four menu actions offered",
            tree,
        )
    }

    @Test
    fun readRowWithPreviewMatchesSemanticsSnapshot() {
        setRow(fixtureThreadRow(unreadCount = 0, preview = "hotel is booked"))

        val tree = tree()
        assertTreeHasContent(tree, "Trip planning", "hotel is booked", "7m")
        assertTreeLacksContent(tree, "unread", "Current thread")
        assertSnapshot(
            "ThreadSheetRows_readRowWithPreview",
            "read row of the active list: secondary line is the last-message preview",
            tree,
        )
    }

    @Test
    fun checkedRowInSelectionModeMatchesSemanticsSnapshot() {
        setRow(
            fixtureThreadRow(unreadCount = 2),
            selectionMode = true,
            checked = true,
        )

        val tree = tree()
        assertTreeHasContent(tree, "Trip planning", "2 unread · 7m")
        // Selection mode replaces the `⋮` with the checkbox and drops the swipe custom action,
        // so neither the overflow label nor an Archive action may appear.
        assertTreeLacksContent(tree, "Thread actions", "CustomAccessibilityAction")
        assertSnapshot(
            "ThreadSheetRows_checkedRowInSelectionMode",
            "selection mode with this row checked: checkbox on, no overflow menu, no swipe action",
            tree,
        )
    }

    @Test
    fun archivedSectionRowMatchesSemanticsSnapshot() {
        setRow(
            fixtureThreadRow(threadIdHex = "04", title = "Old notes", preview = "closed out", unreadCount = 1),
            archived = true,
            archiveLabel = rigText(R.string.thread_action_unarchive),
            archiveIcon = ThreadUnarchiveIcon,
            menuActions = fixtureArchivedThreadMenu { },
        )

        val tree = tree()
        // The swipe label is the row's only spoken archive affordance (the revealed panel is
        // deliberately semantics-clear), so it has to be in the tree as a custom action.
        assertTreeHasContent(tree, "Old notes", "1 unread · 7m", "CustomAccessibilityAction", "Un-archive")
        assertSnapshot(
            "ThreadSheetRows_archivedSectionRow",
            "row rendered inside the Archived section: un-archive swipe label and menu",
            tree,
        )
    }

    @Test
    fun mainRowWithUnreadMatchesSemanticsSnapshot() {
        composeRule.setContent {
            MaterialTheme {
                ThreadSheetMainRow(
                    main =
                        ThreadMainRowUi(
                            preview = "hello from main",
                            timestamp = System.currentTimeMillis() - 2 * MINUTE_MILLIS,
                            unreadCount = 2,
                        ),
                    isCurrent = false,
                    onOpen = {},
                )
            }
        }
        composeRule.waitForIdle()

        val tree = tree()
        assertTreeHasContent(tree, "Main", "hello from main", "2m", "2 unread")
        // Main is never archivable and never offers a menu (spec D6).
        assertTreeLacksContent(tree, "Thread actions", "CustomAccessibilityAction")
        assertSnapshot(
            "ThreadSheetRows_mainRowWithUnread",
            "pinned Main row with a preview, a two-minute-old message and 2 unread",
            tree,
        )
    }

    @Test
    fun sectionHeaderAndFooterRowsMatchSemanticsSnapshot() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    ThreadSheetSectionHeader(rigText(R.string.thread_sheet_section_active))
                    ThreadSectionFooterRow(
                        title = rigText(R.string.thread_sheet_section_dormant),
                        count = 3,
                        expanded = false,
                        onClick = {},
                    )
                    ThreadSectionFooterRow(
                        title = rigText(R.string.thread_sheet_section_archived),
                        count = 12,
                        expanded = true,
                        onClick = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val tree = tree()
        assertTreeHasContent(tree, "Active", "Dormant", "3", "Archived", "12")
        assertSnapshot(
            "ThreadSheetRows_sectionHeaderAndFooterRows",
            "section label above two pinned footer rows: Dormant collapsed, Archived expanded",
            tree,
        )
    }

    @Test
    fun announcedUnreadBadgeMatchesSemanticsSnapshot() {
        composeRule.setContent {
            MaterialTheme {
                UnreadBadge(count = 120, announce = true)
            }
        }
        composeRule.waitForIdle()

        val tree = tree()
        // The badge is a `clearAndSetSemantics` boundary, so the announced form carries the real
        // count and nothing else — not even the `99+` the eye reads, which is therefore paint-only
        // on the JVM (see findings/unread-badge-digits-are-paint-only.md).
        assertTreeHasContent(tree, "120 unread", "ClearAndSetSemantics")
        assertTreeLacksContent(tree, "99+", "Text = ")
        assertSnapshot(
            "ThreadSheetRows_announcedUnreadBadge",
            "badge for 120 unread messages, announced as a count",
            tree,
        )
    }

    @Test
    fun silentUnreadBadgeMatchesSemanticsSnapshot() {
        composeRule.setContent {
            MaterialTheme {
                UnreadBadge(count = 2, announce = false)
            }
        }
        composeRule.waitForIdle()

        val tree = tree()
        // The in-row variant exposes nothing at all: the digits must not merge into the row's
        // text as a bare number, so only the semantics boundary remains.
        assertTreeHasContent(tree, "ClearAndSetSemantics")
        assertTreeLacksContent(tree, "Text = ", "unread")
        assertSnapshot(
            "ThreadSheetRows_silentUnreadBadge",
            "badge for 2 unread messages with the announcement suppressed (the in-row variant)",
            tree,
        )
    }

    @Test
    fun deleteConfirmDialogMatchesSemanticsSnapshot() {
        composeRule.setContent {
            MaterialTheme {
                ThreadDeleteConfirmDialog(onConfirm = {}, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // The AlertDialog hosts its content in a window of its own, so the golden is the joined
        // tree of every window the rule shows.
        val tree = composeRule.snapshotAllWindows().stabilizeLambdas()
        assertTreeHasContent(tree, "Delete thread?", "This removes the thread", "Delete", "Cancel")
        assertSnapshot(
            "ThreadSheetRows_deleteConfirmDialog",
            "destructive delete confirmation opened for one thread",
            tree,
        )
    }

    private fun setRow(
        row: ThreadRowUi,
        isCurrent: Boolean = false,
        selectionMode: Boolean = false,
        checked: Boolean = false,
        archived: Boolean = false,
        archiveLabel: String = rigText(R.string.thread_action_archive),
        archiveIcon: ImageVector = ThreadArchiveIcon,
        menuActions: List<ThreadRowMenuAction> = fixtureThreadMenu { },
    ) {
        composeRule.setContent {
            MaterialTheme {
                ThreadSheetRow(
                    row = row,
                    isCurrent = isCurrent,
                    selectionMode = selectionMode,
                    checked = checked,
                    archived = archived,
                    archiveLabel = archiveLabel,
                    archiveIcon = archiveIcon,
                    menuActions = menuActions,
                    onOpen = {},
                    onToggleSelection = {},
                    onArchiveSwipe = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun tree(): String = composeRule.onRoot().snapshotTree().stabilizeLambdas()

    /**
     * A published `CustomAccessibilityAction` prints the identity of the lambda behind it
     * (`action=…Kt$$Lambda/0x…@1a2b3c`), which the shared sanitizer leaves alone because the JVM
     * spells that token with a slash and a `0x` index instead of a plain class name. It differs
     * per process, so the golden would drift without it; the label and the action's presence stay.
     */
    private fun String.stabilizeLambdas(): String = LAMBDA_IDENTITY.replace(this, "action=<lambda>")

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
        val found = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot carries $found, which this state must not show; the tree was:\n$tree",
            found.isEmpty(),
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
            "Semantics snapshot '$name' is blank; it characterizes nothing.",
            recorded.isNotBlank(),
        )
        assertEquals(
            "Semantics snapshot '$name' differs from the recorded tree " +
                "(re-record with -PrecordTexts if the change is intentional)",
            recorded.trim(),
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
        val LAMBDA_IDENTITY = Regex("action=[A-Za-z0-9_./\\$]*?@[0-9a-fA-F]+")
    }
}
