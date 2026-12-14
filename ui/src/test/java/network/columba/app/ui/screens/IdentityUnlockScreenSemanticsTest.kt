package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.ui.R
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.test.IdentityUnlockTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.IdentityUnlockUiState
import network.columba.app.viewmodel.UiMessage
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
 * Layer A for [IdentityUnlockScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * semantics tree of the real screen over a ViewModel seam pinned to one
 * [IdentityUnlockUiState] per key state — the plain restore prompt, the same prompt naming the
 * identity it is looking for, in-flight loading, a failed attempt, the fail-closed hash mismatch,
 * and the two confirmations the screen owns (start-fresh, explainer).
 *
 * The three dialogs render in their own compose root, so every golden here is taken with
 * [snapshotAllWindows]; a single-root capture of the mismatch state would record the prompt and
 * silently omit the dialog that is the whole point of that state.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityUnlockScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun promptWithoutActiveIdentity_matchesSemanticsSnapshot() {
        render(IdentityUnlockUiState.Idle)
        val tree = allWindowsTree()
        assertSnapshot(
            name = "IdentityUnlockScreen-promptWithoutActiveIdentity",
            state = "restore prompt before any import attempt, with no active identity row: lock icon, " +
                "title, body, both recovery actions enabled, why-button",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Restore your identity",
            "Import identity file",
            "Start fresh",
            "Why did this happen?",
        )
        assertTreeLacksContent(tree, "Looking for:", "Try again", "Different identity", "Reading identity file")
    }

    @Test
    fun promptNamingActiveIdentity_matchesSemanticsSnapshot() {
        render(IdentityUnlockUiState.Idle, activeIdentity = IdentityUnlockTestFixtures.identity())
        val tree = allWindowsTree()
        assertSnapshot(
            name = "IdentityUnlockScreen-promptNamingActiveIdentity",
            state = "restore prompt with the restored database's active identity: adds the " +
                "'Looking for: <name> (<first 8 hash chars>…)' row between body and actions",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Looking for: Work (${IdentityUnlockTestFixtures.ACTIVE_PREFIX}…)",
            "Import identity file",
        )
    }

    @Test
    fun loading_matchesSemanticsSnapshot() {
        render(IdentityUnlockUiState.Loading(UiMessage.Text(R.string.identity_unlock_reading)))
        val tree = allWindowsTree()
        assertSnapshot(
            name = "IdentityUnlockScreen-loading",
            state = "an import attempt is in flight: progress indicator plus the ViewModel's resolved " +
                "message above both recovery actions",
            tree = tree,
        )
        assertTreeHasContent(tree, "Reading identity file...", "Import identity file")
        assertTreeLacksContent(tree, "Try again")
    }

    @Test
    fun error_matchesSemanticsSnapshot() {
        render(IdentityUnlockUiState.Error(UiMessage.Text(R.string.identity_unlock_no_active)))
        val tree = allWindowsTree()
        assertSnapshot(
            name = "IdentityUnlockScreen-error",
            state = "a failed attempt: the resolved error text plus its 'Try again' action, above the " +
                "two recovery actions, which stay enabled",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "No active identity to restore into",
            "Try again",
            "Import identity file",
            "Start fresh",
        )
    }

    @Test
    fun hashMismatch_matchesSemanticsSnapshot() {
        render(
            IdentityUnlockTestFixtures.hashMismatch(),
            activeIdentity = IdentityUnlockTestFixtures.identity(),
        )
        val tree = allWindowsTree()
        assertSnapshot(
            name = "IdentityUnlockScreen-hashMismatch",
            state = "the picked file holds another identity: dialog naming both hashes by their first 8 " +
                "chars, offering only 'Choose another file' (no replace action exists)",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Different identity",
            "Imported: ${IdentityUnlockTestFixtures.IMPORTED_PREFIX}…",
            "Existing: ${IdentityUnlockTestFixtures.ACTIVE_PREFIX}…",
            "Choose another file",
        )
        assertTreeLacksContent(tree, "Replace")
    }

    @Test
    fun startFreshConfirmation_matchesSemanticsSnapshot() {
        render(IdentityUnlockUiState.Idle)
        composeRule.onNodeWithText("Start fresh").performClick()
        composeRule.waitForIdle()
        val tree = allWindowsTree()
        assertSnapshot(
            name = "IdentityUnlockScreen-startFreshConfirmation",
            state = "the start-fresh confirmation over the prompt: destructive-body, 'Cancel' and a " +
                "'Start fresh' confirm button (the trigger row is still in the tree, so the label " +
                "appears exactly twice)",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Start fresh?",
            "This removes your old identity",
            "Cancel",
        )
    }

    @Test
    fun explainer_matchesSemanticsSnapshot() {
        render(IdentityUnlockUiState.Idle)
        composeRule.onNodeWithText("Why did this happen?").performClick()
        composeRule.waitForIdle()
        val tree = allWindowsTree()
        assertSnapshot(
            name = "IdentityUnlockScreen-explainer",
            state = "the Keystore explanation over the prompt: title, body, single 'Got it' dismissal",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Why this happens",
            "hardware-backed Android Keystore",
            "Got it",
        )
    }

    private fun render(
        state: IdentityUnlockUiState,
        activeIdentity: LocalIdentityEntity? = null,
    ) {
        composeRule.setContent {
            MaterialTheme {
                IdentityUnlockScreen(
                    onResolved = {},
                    uiState = state,
                    activeIdentityName = activeIdentity?.displayName,
                    activeIdentityHash = activeIdentity?.identityHash,
                    startFreshRequiresPassword = false,
                    onImportIdentityFile = { },
                    onDismissError = { },
                    onCancelHashMismatch = { },
                    onContinuePortableImport = { _, _ -> },
                    onStartFresh = { },
                    onConfirmStartFresh = { },
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** Every window's tree, sorted by content: the prompt plus any dialog it hosts. */
    private fun allWindowsTree(): String = composeRule.snapshotAllWindows()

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
}
