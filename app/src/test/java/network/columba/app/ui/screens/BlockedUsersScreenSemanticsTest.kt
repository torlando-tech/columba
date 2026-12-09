package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.db.entity.BlockedPeerEntity
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.BlockedUsersViewModel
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
 * Layer A for [BlockedUsersScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility tree of
 * the real screen over a ViewModel seam pinned to one blocked-peer list per key state —
 * a populated list (one named peer with blackhole on, one unnamed peer with it off, so
 * both the display-name and the truncated-hash label branches are in the golden), the
 * empty state, and the unblock-confirmation dialog opened from the first row.
 *
 * The tree comes from [snapshotAllWindows] because the confirmation dialog is its own
 * compose window: a single-root interaction cannot see the dialog's labels at all, which
 * is the part of this screen most likely to regress silently.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BlockedUsersScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun populated_matchesSemanticsSnapshot() {
        render(PEERS)
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "BlockedUsersScreen-populated",
            state =
                "two blocked peers: a named peer whose blackhole toggle is on and an unnamed " +
                    "peer whose toggle is off; each card shows its display name or the 16-char " +
                    "hash prefix, the blocked-on date, the blackhole toggle and an Unblock " +
                    "action; no dialog, no empty state",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Blocked Users",
            "Alice Nomad",
            "Blocked Dec 1, 2025",
            "deadbeefcafebabe...",
            "Blocked Jul 1, 2025",
            "Blackhole (don't relay announces)",
            "Unblock",
        )
        assertTreeLacksContent(tree, "No blocked users", "Unblock Alice Nomad?")
    }

    @Test
    fun empty_matchesSemanticsSnapshot() {
        render(emptyList())
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "BlockedUsersScreen-empty",
            state = "no blocked peers: the centered placeholder under the same top bar, and no row actions",
            tree = tree,
        )
        assertTreeHasContent(tree, "Blocked Users", "No blocked users")
        assertTreeLacksContent(tree, "Unblock", "Blackhole")
    }

    @Test
    fun unblockConfirmDialog_matchesSemanticsSnapshot() {
        render(PEERS)
        composeRule.onAllNodesWithText("Unblock")[0].performClick()
        composeRule.waitForIdle()
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "BlockedUsersScreen-unblockConfirmDialog",
            state =
                "first row's Unblock tapped: the confirmation dialog naming the peer " +
                    "('Unblock <name>?') with Cancel and a second Unblock action as confirm",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Unblock Alice Nomad?",
            "They will be able to send you messages again.",
            "Cancel",
        )
    }

    private fun render(peers: List<BlockedPeerEntity>) {
        val viewModel = mockk<BlockedUsersViewModel>()
        every { viewModel.blockedPeers } returns MutableStateFlow(peers)
        every { viewModel.unblockUser(any()) } just Runs
        every { viewModel.toggleBlackhole(any(), any()) } just Runs
        composeRule.setContent {
            MaterialTheme {
                BlockedUsersScreen(
                    onBackClick = {},
                    viewModel = viewModel,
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
        val PEERS =
            listOf(
                BlockedPeerEntity(
                    peerHash = "0f1e2d3c4b5a697887695a4b3c2d1e0f0f1e2d3c",
                    identityHash = "local-identity",
                    peerIdentityHash = "alice-identity-hash",
                    displayName = "Alice Nomad",
                    blockedTimestamp = 1764601200000L,
                    isBlackholeEnabled = true,
                ),
                BlockedPeerEntity(
                    peerHash = "deadbeefcafebabe0123456789abcdef",
                    identityHash = "local-identity",
                    peerIdentityHash = null,
                    displayName = null,
                    blockedTimestamp = 1751382000000L,
                    isBlackholeEnabled = false,
                ),
            )
    }
}
