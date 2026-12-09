package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.data.model.InterfaceType
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.test.snapshotTree
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) of the extraction-equivalence harness for
 * [PeerCard] — `plan-harness.md` §3.
 *
 * Pins the accessibility tree the announce card renders in one fully-populated
 * state: peer name, abbreviated destination hash, the "just now" last-seen line,
 * the node-type badge, the star (favorite) action's content description, the
 * interface-history row (current-path description plus the "+N" other-paths
 * count) and the hop-count signal indicator. Every interaction is exercised and
 * every callback pinned in [PeerCardTest]; this file only fixes the *shape* of
 * the rendered semantics so a modifier/semantics regression in `PeerCard` (or a
 * subtree it renders) shows up as a golden drift.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PeerCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun populatedPeerCard_rendersRecordedSemanticsTree() {
        val announce =
            TestFactories.createAnnounce(
                destinationHash = "a1b2c3d4e5f6",
                peerName = "Harness Peer",
                hops = 2,
                nodeType = "PROPAGATION_NODE",
                isFavorite = false,
                receivingInterface = "AutoInterface[Local]",
                recentInterfaceTypes = setOf(InterfaceType.BLE, InterfaceType.RNODE),
            )

        composeTestRule.setContent {
            PeerCard(
                announce = announce,
                onClick = {},
                onFavoriteClick = {},
            )
        }
        composeTestRule.waitForIdle()

        val tree = composeTestRule.onRoot().snapshotTree()

        assertSnapshotMatches(
            name = "PeerCard",
            state =
                "PeerCard(peerName = 'Harness Peer', hops = 2, nodeType = 'PROPAGATION_NODE', " +
                    "isFavorite = false, receivingInterface = 'AutoInterface[Local]', " +
                    "recentInterfaceTypes = {BLE, RNODE}, lastSeenTimestamp = now): a Relay badge, " +
                    "the star (Save to contacts) action, a 'Current path Local' interface row with a " +
                    "'+2' other-path count, the 'just now' time line and a 2-hop signal indicator",
            tree = tree,
        )
    }

    /**
     * Compare [tree] against `app/src/test/resources/semantics/<name>.txt`.
     *
     * The first run writes the file and fails, so a snapshot can never pass
     * without having been read and committed; every later run compares
     * byte-for-byte. Volatile node ids and bounds are already stripped by
     * [snapshotTree]; no per-test normalizer is added here so a golden that
     * drifts on a per-composition object hash surfaces instead of being masked
     * locally (see the pending central sanitizer, PR #1332).
     */
    private fun assertSnapshotMatches(
        name: String,
        state: String,
        tree: String,
    ) {
        val dir = semanticsDir()
        dir.mkdirs()
        val file = File(dir, "$name.txt")
        val expected = "# State: $state\n\n$tree\n"
        if (!file.exists() || file.readText() == "") {
            file.writeText(expected)
            fail(
                "Recorded a new semantics snapshot for '$name' at ${file.path}. " +
                    "Review the recorded tree for the meaningful nodes (texts, content " +
                    "descriptions, states), commit it, and re-run to assert stability.",
            )
        }
        val golden = file.readText()
        if (golden != expected) {
            fail(
                "Semantics snapshot for '$name' no longer matches the committed golden.\n" +
                    "--- committed ---\n$golden\n--- this run ---\n$expected",
            )
        }
    }

    /** `app/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun semanticsDir(): File {
        val cwd = File(System.getProperty("user.dir"))
        val moduleRelative = File(cwd, "src/test/resources/semantics")
        val repoRelative = File(cwd, "app/src/test/resources/semantics")
        return when {
            moduleRelative.isDirectory -> moduleRelative
            repoRelative.isDirectory -> repoRelative
            else -> moduleRelative
        }
    }
}
