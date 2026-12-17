package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.IdentityManagerUiState
import network.columba.app.viewmodel.ManagedIdentity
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
 * Layer A for [IdentityManagerScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility tree of the
 * real screen over a ViewModel seam pinned to one identity list per key state — a populated
 * list whose three cards cover the active badge, the formatted `Last used:` label and the
 * `Never used` label, the empty state with its three entry points, and the switch-confirmation
 * dialog opened by tapping an inactive card.
 *
 * The tree comes from [snapshotAllWindows] because both the dropdown menus and the dialogs are
 * their own compose windows: a single-root interaction cannot see their labels at all, which is
 * the part of this screen most likely to regress silently.
 *
 * Every state renders inside a tall fixed frame, per plan §2.1 note 4: a `LazyColumn` composes
 * only what its viewport shows, so an unframed golden would characterize the visible prefix and
 * call it the whole screen. The recorded `rowCount` is asserted alongside the file so a future
 * truncation cannot pass as "the same tree".
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityManagerScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun populated_matchesSemanticsSnapshot() {
        render(IDENTITIES, HOME)
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "IdentityManagerScreen-populated",
            state =
                "three identities: the active one (check icon, formatted last-used date) and two " +
                    "inactive ones that were never used; each card shows its name, identity hash " +
                    "and an overflow menu; the create-identity action button and the top bar " +
                    "back / paste-key / import actions are present; no dialog, no empty state",
            tree = tree,
        )
        assertTreeHasRowCount(tree, expected = 3)
        assertTreeHasContent(
            tree,
            "Identity Manager",
            "Home Node",
            "Work Node",
            "Anonymous",
            "Last used: Dec 1, 2025",
            "Never used",
            "Active",
            "More options",
            "Create identity",
            "Navigate back",
        )
        assertTreeLacksContent(tree, "No Identities Yet", "Switch Identity?", "Delete Identity?")
    }

    @Test
    fun empty_matchesSemanticsSnapshot() {
        render(emptyList(), null)
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "IdentityManagerScreen-empty",
            state =
                "no identities at all: the headline, the explanatory body and the three entry " +
                    "points (create, import from file, paste key), still with the top bar and the " +
                    "create-identity action button; no cards, so no overflow menu",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Identity Manager",
            "No Identities Yet",
            "Create New Identity",
            "Import from File",
            "Paste Key",
            "Create identity",
        )
        assertTreeLacksContent(tree, "More options", "Last used", "Never used")
    }

    @Test
    fun switchDialog_matchesSemanticsSnapshot() {
        render(IDENTITIES, HOME)
        composeRule
            .onAllNodes(hasClickAction() and hasText(WORK.displayName, substring = true))
            .onFirst()
            .performClick()
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "IdentityManagerScreen-switchDialog",
            state =
                "the switch confirmation opened from an inactive card: the warning that the " +
                    "network service restarts, the current identity and the requested one, and " +
                    "SWITCH / CANCEL, layered over the still-visible card list",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Switch Identity?",
            "Switching to \"Work Node\" will restart the network service.",
            "Current: Home Node",
            "New: Work Node",
            "SWITCH",
            "CANCEL",
            "Home Node",
        )
        assertTreeLacksContent(tree, "Delete Identity?", "Rename Identity")
    }

    private fun render(
        identities: List<LocalIdentityEntity>,
        active: LocalIdentityEntity?,
    ) {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(1600) {
                    IdentityManagerScreen(
                        onNavigateBack = {},
                        identities = identities.map { it.toRow() },
                        activeIdentity = active?.toRow(),
                        uiState = IdentityManagerUiState.Idle,
                onCreateIdentity = { },
                onSwitchToIdentity = { _, _ -> },
                onDeleteIdentity = { },
                onRenameIdentity = { _, _ -> },
                onImportIdentity = { _, _ -> },
                onImportIdentityFromBase32 = { _, _ -> },
                onImportIdentityFromBackup = { _, _ -> },
                onRequestExport = { _, _, _ -> },
                onContinueExport = { _, _, _, _ -> },
                onContinueEncryptedImport = { _, _, _ -> },
                onSetPasswordProtection = { _, _ -> },
                onChangeProtectionPassword = { _, _, _ -> },
                onRemovePasswordProtection = { _, _ -> },
                onIsIdentityPasswordProtected = { false },
                onSaveExportedIdentityToFile = { },
                onResetUiState = { },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Guards against a snapshot that captured only the composed prefix of the list: the
     * collection info must name [expected] rows, whatever the window size does to the tree.
     */
    private fun assertTreeHasRowCount(
        tree: String,
        expected: Int,
    ) {
        assertTrue(
            "Semantics tree does not report rowCount=$expected, so the golden no longer " +
                "characterizes the whole list:\n${tree.lineSequence().filter { "CollectionInfo" in it }.joinToString("\n")}",
            tree.contains("rowCount=$expected"),
        )
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the
     * [expected] strings the state is supposed to expose, not just an empty scaffold.
     */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        for (needle in expected) {
            assertTrue("Semantics tree is missing '$needle':\n$tree", tree.contains(needle))
        }
    }

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        for (needle in forbidden) {
            assertTrue("Semantics tree must not contain '$needle':\n$tree", !tree.contains(needle))
        }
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

    companion object {
        /**
         * Timestamps are mid-afternoon UTC so the rendered `MMM d, yyyy` label cannot flip to
         * the next day between a machine in UTC-12 and one in UTC+9 — a golden that depends on
         * the recording machine's clock zone would drift in CI.
         */
        private val HOME =
            LocalIdentityEntity(
                identityHash = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
                displayName = "Home Node",
                destinationHash = "0f1e2d3c4b5a697887695a4b3c2d1e0f",
                filePath = "/data/user/0/network.columba.app/files/identities/home.identity",
                createdTimestamp = 1735689600000L,
                lastUsedTimestamp = 1764601200000L,
                isActive = true,
            )

        private val WORK =
            LocalIdentityEntity(
                identityHash = "0badc0ffee0ddf00d123456789abcdef",
                displayName = "Work Node",
                destinationHash = "1f1e2d3c4b5a697887695a4b3c2d1e0f",
                filePath = "/data/user/0/network.columba.app/files/identities/work.identity",
                createdTimestamp = 1738368000000L,
                lastUsedTimestamp = 0L,
                isActive = false,
            )

        private val ANON =
            LocalIdentityEntity(
                identityHash = "cafebabe0123456789abcdef01234567",
                displayName = "Anonymous",
                destinationHash = "2f1e2d3c4b5a697887695a4b3c2d1e0f",
                filePath = "/data/user/0/network.columba.app/files/identities/anon.identity",
                createdTimestamp = 1740787200000L,
                lastUsedTimestamp = 0L,
                isActive = false,
            )

        private val IDENTITIES = listOf(HOME, WORK, ANON)
    }
}

/** The hoisted screen takes a distilled row; the :app tests keep their entity constants. */
private fun LocalIdentityEntity.toRow(): ManagedIdentity =
    ManagedIdentity(
        identityHash = identityHash,
        displayName = displayName,
        filePath = filePath,
        lastUsedTimestamp = lastUsedTimestamp,
    )
