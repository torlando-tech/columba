package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.repository.Announce
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.ui.components.PropagationNodeRow
import network.columba.app.viewmodel.PropagationNodesUiState
import network.columba.app.viewmodel.PropagationNodesViewModel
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
 * Layer A for [PropagationNodesScreen] (issue 092): the merged accessibility tree over a
 * ViewModel seam pinned to one [PropagationNodesUiState] per meaningful screen state —
 * a populated priority list (active relay plus one restricted inactive node, so the header's
 * active branch, the "Current relay" indicator and the short-hash line are all in the
 * golden), the empty state that offers the one-time relay import, and the add dialog opened
 * from the FAB with its default "Saved relays" tab resolved.
 *
 * The tree comes from [snapshotAllWindows] because the add dialog is its own compose window:
 * a single-root interaction cannot see the candidate rows or the tab labels at all, which is
 * precisely the part of this screen that can regress silently.
 *
 * Row internals (drag handle, per-row actions, the decoded failure line) are the subject of
 * `PropagationNodeReorderListSemanticsTest`; this file pins the screen chrome around them —
 * top bar, active-relay card, empty state, FAB and dialog — and the wiring of the rows into
 * that chrome.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/` instead of
 * asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
// Goldens are recorded on a modern-phone shape so each state renders fully: the recorded node set
// and the list's `ScrollAxisRange` are a function of that frame, as `ReactionComponents*` goldens
// pin theirs.
@Config(
    sdk = [34],
    qualifiers = "w411dp-h891dp",
    application = Application::class,
)
class PropagationNodesScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun populatedList_matchesSemanticsSnapshot() {
        render(POPULATED)
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "PropagationNodesScreen-populated",
            state =
                "two preferred nodes: the first is the active relay (priority badge 1, " +
                    "'Current relay' indicator, no 'Set active now', no short-hash line) and " +
                    "the second is Wi-Fi-only and inactive (short-hash line shown); the active " +
                    "relay card names the active relay and shows the 12-char hash prefix; each " +
                    "row carries its restriction chip and Remove action; no dialog, no empty state",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Propagation Nodes",
            "Currently active",
            ACTIVE_RELAY_NAME,
            ALPHA_HASH.take(12),
            ALPHA_ROW.displayName,
            BETA_ROW.displayName,
            "Wi-Fi only",
            BETA_HASH.take(8),
            "Current relay",
            "Set active now",
            "Remove",
        )
        assertTreeLacksContent(tree, "No preferred propagation nodes", "Import your current relay", "Saved relays")
    }

    @Test
    fun emptyListWithImportOffer_matchesSemanticsSnapshot() {
        render(EMPTY_WITH_IMPORT_OFFER)
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "PropagationNodesScreen-emptyWithImportOffer",
            state =
                "no preferred nodes while a relay is active and the import offer has not been " +
                    "made yet: the active relay card above the centered placeholder, which shows " +
                    "the globe icon, the empty title and body and the 'Import your current relay' " +
                    "text button; no list rows and no row actions",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Propagation Nodes",
            "Currently active",
            ACTIVE_RELAY_NAME,
            "No preferred propagation nodes",
            "Import your current relay",
        )
        assertTreeLacksContent(tree, "Remove", "Set active now", "Current relay")
    }

    @Test
    fun addDialogSavedRelaysTab_matchesSemanticsSnapshot() {
        render(POPULATED)
        composeRule.onNodeWithTag(ADD_FAB_TAG).performClick()
        composeRule.waitForIdle()
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "PropagationNodesScreen-addDialogSavedRelays",
            state =
                "FAB tapped with the two-node list from the populated state: the add dialog over " +
                    "the screen, defaulting to the 'Saved relays' tab of its three-tab selector, " +
                    "listing a not-yet-preferred candidate with its two-hop line and a candidate " +
                    "whose hash is already preferred, dimmed with the 'Added' label instead of a " +
                    "tap action; the loaded list replaced the spinner",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Add propagation node",
            "Saved relays",
            "From announces",
            "By destination hash",
            GAMMA_CANDIDATE.peerName,
            "${GAMMA_HASH.take(8)} · 2 hops",
            "Added",
            "Cancel",
        )
        assertTreeLacksContent(tree, "Loading…")
    }

    private fun render(state: PropagationNodesUiState) {
        val viewModel = mockk<PropagationNodesViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        coEvery { viewModel.loadSavedRelayCandidates() } returns listOf(GAMMA_CANDIDATE, ALPHA_CANDIDATE)
        coEvery { viewModel.loadTopCandidates(any()) } returns listOf(DELTA_CANDIDATE)
        composeRule.setContent {
            MaterialTheme {
                PropagationNodesScreen(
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
        private const val ALPHA_HASH = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        private const val BETA_HASH = "0fedcba9876543210fedcba987654321"
        private const val GAMMA_HASH = "5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a"
        private const val ADD_FAB_TAG = "prop_node_add_fab"

        /** Display name of the relay the router currently pushes (`state.activeName`). */
        const val ACTIVE_RELAY_NAME = "Alpine Gateway"

        val ALPHA_ROW =
            PropagationNodeRow(
                destinationHash = ALPHA_HASH,
                displayName = "Alpha Gateway",
                networkRestriction = "ANY",
                isActive = true,
            )

        val BETA_ROW =
            PropagationNodeRow(
                destinationHash = BETA_HASH,
                displayName = "Beta Hills",
                networkRestriction = "WIFI_ONLY",
            )

        val POPULATED =
            PropagationNodesUiState(
                list = listOf(ALPHA_ROW, BETA_ROW),
                activeHash = ALPHA_HASH,
                activeName = ACTIVE_RELAY_NAME,
            )

        val EMPTY_WITH_IMPORT_OFFER =
            PropagationNodesUiState(
                list = emptyList(),
                activeHash = ALPHA_HASH,
                activeName = ACTIVE_RELAY_NAME,
                canImportCurrent = true,
            )

        /** A saved relay the user has not preferred yet: tappable candidate row, plural hops line. */
        val GAMMA_CANDIDATE =
            Announce(
                destinationHash = GAMMA_HASH,
                peerName = "Cyan Repeater",
                publicKey = ByteArray(16) { (it + 1).toByte() },
                appData = null,
                hops = 2,
                lastSeenTimestamp = 1764601200000L,
                nodeType = "propagation",
            )

        /** The same relay the screen already prefers: dimmed "Added" row. */
        val ALPHA_CANDIDATE =
            Announce(
                destinationHash = ALPHA_HASH,
                peerName = "Alpha Gateway",
                publicKey = ByteArray(16) { (it + 2).toByte() },
                appData = null,
                hops = 1,
                lastSeenTimestamp = 1764601200000L,
                nodeType = "propagation",
            )

        val DELTA_CANDIDATE =
            Announce(
                destinationHash = "9e8d7c6b5a4f3e2d1c0b9a8f7e6d5c4b",
                peerName = "Delta Ridge",
                publicKey = ByteArray(16) { (it + 3).toByte() },
                appData = null,
                hops = 3,
                lastSeenTimestamp = 1764601200000L,
                nodeType = "propagation",
            )
    }
}
