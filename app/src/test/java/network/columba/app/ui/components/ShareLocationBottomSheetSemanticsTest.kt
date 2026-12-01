package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import network.columba.app.data.db.entity.ContactStatus
import network.columba.app.data.model.EnrichedContact
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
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
 * Layer A for the multi-contact location-share sheet
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [ShareLocationBottomSheet] recorded as text for the three states the
 * sheet branches on — nothing selected (Start Sharing disabled, contact list in
 * recency order), contacts pre-selected (removable InputChips, button enabled)
 * and an active search query (list narrowed to the match).
 *
 * The sheet is a [androidx.compose.material3.ModalBottomSheet], whose content may
 * live in a window the plain test root does not cover. Rather than grab one root
 * blindly (which can capture an empty host window instead of the sheet), this test
 * walks every reachable semantics root — the same treatment [TextGoldens] uses for
 * dialogs/popups — and keeps only the roots that actually carry the sheet title, so
 * a snapshot that captured the wrong (empty) tree fails loudly instead of
 * recording a blank golden.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ShareLocationBottomSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun defaultSheet_matchesSemanticsSnapshot() {
        renderSheet(contacts = CONTACTS)
        val tree = sheetTree()
        assertSnapshot(
            name = "ShareLocationBottomSheet-default",
            state = "Nothing selected: title, search field, contact rows sorted most-recent-first (Bob, Charlie, Alice), duration chips with '1 hour' selected, disabled Start Sharing",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            SHEET_TITLE,
            "Search contacts",
            "Bob",
            "Charlie",
            "Alice",
            "Duration:",
            "1 hour",
            "Start Sharing",
        )
    }

    @Test
    fun preselectedContacts_matchSemanticsSnapshot() {
        renderSheet(
            contacts = CONTACTS,
            initialSelectedHashes = setOf("hash_Alice", "hash_Bob"),
        )
        val tree = sheetTree()
        assertSnapshot(
            name = "ShareLocationBottomSheet-preselected",
            state = "Alice and Bob pre-selected: removable 'Remove Alice' / 'Remove Bob' input chips above the list, Start Sharing enabled",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            SHEET_TITLE,
            "Remove Alice",
            "Remove Bob",
            "Start Sharing",
        )
    }

    @Test
    fun searchQuery_matchesSemanticsSnapshot() {
        renderSheet(contacts = CONTACTS)
        composeRule.onNodeWithText("Search contacts").performTextInput("Ali")
        composeRule.waitForIdle()
        val tree = sheetTree()
        assertSnapshot(
            name = "ShareLocationBottomSheet-searchFiltered",
            state = "Typing 'Ali' in the search field: list narrowed to Alice; Bob and Charlie rows gone",
            tree = tree,
        )
        assertSnapshotHasContent(tree, SHEET_TITLE, "Ali", "Alice")
        val excluded = listOf("Bob", "Charlie").filter { tree.contains(it) }
        assertTrue(
            "Filtered snapshot still lists $excluded; tree was:\n$tree",
            excluded.isEmpty(),
        )
    }

    private fun renderSheet(
        contacts: List<EnrichedContact>,
        initialSelectedHashes: Set<String> = emptySet(),
    ) {
        composeRule.setContent {
            MaterialTheme {
                ShareLocationBottomSheet(
                    contacts = contacts,
                    onDismiss = {},
                    onStartSharing = { _, _ -> },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    initialSelectedHashes = initialSelectedHashes,
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The sheet's merged semantics tree. A [androidx.compose.material3.ModalBottomSheet]
     * can contribute a semantics root separate from the host window, so rather than
     * assume which of [isRoot] the content landed in (grabbing the wrong one records
     * a blank golden) every root is snapshotted and only the roots that actually
     * carry the sheet title are kept — the same dialog/popups handling
     * [TextGoldens.dumpTexts] applies.
     */
    private fun sheetTree(): String {
        val collection = composeRule.onAllNodes(isRoot())
        val count = collection.fetchSemanticsNodes().size
        // REMOVE-AFTER-#1332 — the search field and the LazyColumn leak per-JVM
        // identity hashes into property values (AndroidFillableData@…,
        // VerticalScrollableClipShape@…); normalized() folds them, recording and
        // comparing alike. Delete once ComposeUiHarness.sanitizeSnapshot() does it.
        val trees = (0 until count).map { collection[it].snapshotTree().normalized() }
        val sheetTrees = trees.filter { it.contains(SHEET_TITLE) }
        assertTrue(
            "No semantics root carried the sheet title '$SHEET_TITLE'; the snapshot captured the wrong " +
                "root.\nTrees were:\n${trees.joinToString("\n---\n")}",
            sheetTrees.isNotEmpty(),
        )
        return sheetTrees.joinToString("\n")
    }

    // REMOVE-AFTER-#1332 (W1B recipe, findings/harness-wave1-006-007-013.md §1)
    private fun String.normalized(): String = replace(identityHash) { "${it.groupValues[1]}@<id>" }

    // REMOVE-AFTER-#1332 — identity hashes are ints printed as 1-8 hex digits;
    // anchoring on the closing quote keeps ordinary text that contains '@' out.
    private val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
     * empty scaffold.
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

    /** Same record switch as [TextGoldens]: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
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
        const val SHEET_TITLE = "Share your location"

        /**
         * Deterministic contacts (fixed timestamps, unlike the shared factory) so
         * the recency ordering baked into the goldens does not depend on
         * wall-clock time.
         */
        private fun createContact(
            name: String,
            addedTimestamp: Long,
        ): EnrichedContact =
            EnrichedContact(
                destinationHash = "hash_$name",
                publicKey = null,
                displayName = name,
                customNickname = null,
                announceName = name,
                lastSeenTimestamp = null,
                hops = null,
                isOnline = false,
                hasConversation = false,
                unreadCount = 0,
                lastMessageTimestamp = null,
                notes = null,
                tags = null,
                addedTimestamp = addedTimestamp,
                addedVia = "MANUAL",
                isPinned = false,
                status = ContactStatus.ACTIVE,
                isMyRelay = false,
                nodeType = null,
            )

        // Most recently added sorts first: Bob, Charlie, Alice.
        val CONTACTS =
            listOf(
                createContact("Alice", addedTimestamp = 1000L),
                createContact("Bob", addedTimestamp = 3000L),
                createContact("Charlie", addedTimestamp = 2000L),
            )
    }
}
