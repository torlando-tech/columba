package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.AnnounceDetailStub
import network.columba.app.test.AnnounceDetailTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [AnnounceDetailScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the whole screen
 * as committed text, one golden per state the screen can be in.
 *
 * `AnnounceDetailScreenTest` asserts individual nodes exist ("25 MB is displayed") but never the
 * tree those assertions live in - and this screen is built almost entirely out of one generic
 * `InfoCard` composable fed by twelve call sites, plus action buttons that appear and disappear on
 * the announce's `aspect` and `nodeType`. A refactor that drops the aspect card, swaps a card's
 * title for its subtitle, or loses the star toggle in the top bar leaves every existing assertion
 * green while the screen a user navigates to from a peer's name becomes a wall of unlabeled cards.
 * The screen also owns the block / remove-contact / unset-relay dialogs' wiring, which nothing
 * pinned before layer B.
 *
 * The six goldens are the screen's meaningful states: the two headline actions it can show
 * (`Start Chat` for `lxmf.delivery`, `Browse Site` + the auto-identify switch for
 * `nomadnetwork.node`), a propagation relay with and without ownership (the two relay buttons render
 * different labels and become disabled), the not-found state, and the block dialog over the screen.
 *
 * The one volatile part of this tree is the "Last Seen" card's absolute timestamp subtitle
 * (`MMM dd, yyyy 'at' HH:mm:ss`, [AnnounceDetailScreen] formats `lastSeenTimestamp` with the default
 * locale and timezone). [clocklessTree] asserts the format is present - so a change to it still
 * shows up as a red test, not as silent drift - and then replaces it, because a golden that embeds
 * the wall clock cannot be re-run tomorrow or on a machine in another timezone. The relative form
 * the same card shows ("just now") comes from the fixture's timestamp being the current instant.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceDetailScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun announceDetail_lxmfDeliveryPeer_recordsTreeWithStartChat() {
        render(
            AnnounceDetailTestFixtures.announceDetailStub(
                announce =
                    AnnounceDetailTestFixtures.announce(
                        peerName = "Harness Peer",
                        aspect = "lxmf.delivery",
                    ),
            ),
        )

        val tree = clocklessTree()
        assertSemanticsSnapshot(
            name = "AnnounceDetailScreen-lxmfDelivery",
            state = "lxmf.delivery peer, not saved, one hop: Start Chat, hash/distance/aspect/last-seen cards, Save peer action",
            tree = tree,
        )

        for (expected in DELIVERY_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun announceDetail_propagationNode_recordsTreeWithRelayActions() {
        render(
            AnnounceDetailTestFixtures.announceDetailStub(
                announce =
                    AnnounceDetailTestFixtures
                        .announce(
                            peerName = "Harness Relay",
                            nodeType = "PROPAGATION_NODE",
                            aspect = "lxmf.propagation",
                            stampCost = 16,
                            stampCostFlexibility = 2,
                        )
                        .copy(
                            hops = 2,
                            propagationTransferLimitKb = 25600,
                        ),
            ),
        )

        val tree = clocklessTree()
        assertSemanticsSnapshot(
            name = "AnnounceDetailScreen-propagationNode",
            state = "propagation node not owned: Set as My Relay + Add to priority list enabled, transfer limit, stamp cost with flexibility",
            tree = tree,
        )

        for (expected in RELAY_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun announceDetail_relayAlreadyOwned_recordsDisabledRelayActions() {
        render(
            AnnounceDetailTestFixtures.announceDetailStub(
                announce =
                    AnnounceDetailTestFixtures
                        .announce(
                            peerName = "Harness Relay",
                            nodeType = "PROPAGATION_NODE",
                            aspect = "lxmf.propagation",
                        )
                        .copy(hops = 2, peeringCost = 30),
                isMyRelay = true,
                isPreferredRelay = true,
            ),
        )

        val tree = clocklessTree()
        assertSemanticsSnapshot(
            name = "AnnounceDetailScreen-relayOwned",
            state = "same node as current relay and in the priority list: both relay buttons relabelled and disabled",
            tree = tree,
        )

        for (expected in OWNED_RELAY_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun announceDetail_nomadNetNodeAutoIdentified_recordsBrowseAndSwitch() {
        render(
            AnnounceDetailTestFixtures.announceDetailStub(
                announce =
                    AnnounceDetailTestFixtures.announce(
                        peerName = "Harness Site",
                        nodeType = "NODE",
                        aspect = "nomadnetwork.node",
                    ),
            ),
            autoIdentifyNodes = setOf(AnnounceDetailTestFixtures.HASH),
        )

        val tree = clocklessTree()
        assertSemanticsSnapshot(
            name = "AnnounceDetailScreen-nomadNetNode",
            state = "nomadnetwork.node already in the auto-identify set: Browse Site button plus a checked Auto-Identify switch",
            tree = tree,
        )

        for (expected in NOMADNET_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun announceDetail_nodeMissing_recordsNotFoundState() {
        render(AnnounceDetailTestFixtures.announceDetailStub(announce = null))

        // The not-found branch renders no cards, so there is no timestamp to fold out.
        val tree = clocklessTree(requiresTimestamp = false)
        assertSemanticsSnapshot(
            name = "AnnounceDetailScreen-notFound",
            state = "announce flow emits null: only the title bar, the not-found label and a Go Back action",
            tree = tree,
        )

        for (expected in NOT_FOUND_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun announceDetail_blockDialog_recordsDialogOverScreen() {
        render(AnnounceDetailTestFixtures.announceDetailStub())

        composeTestRule.onNodeWithText("Block").performClick()
        composeTestRule.waitForIdle()

        val tree = clocklessTree()
        assertSemanticsSnapshot(
            name = "AnnounceDetailScreen-blockDialog",
            state = "block dialog summoned from the screen's Block button, over the still-mounted screen: both checkboxes unticked",
            tree = tree,
        )

        for (expected in BLOCK_DIALOG_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    // ========== Helpers ==========

    private fun render(
        stub: AnnounceDetailStub,
        autoIdentifyNodes: Set<String> = emptySet(),
    ) {
        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = AnnounceDetailTestFixtures.HASH,
                    onBackClick = {},
                    onStartChat = { _, _ -> },
                    onViewAnnounce = {},
                    announce = stub.announce,
                    isContact = stub.isContact,
                    isMyRelay = stub.isMyRelay,
                    isPreferredRelay = stub.isPreferredRelay,
                    linkedAnnounces = stub.linkedAnnounces,
                    isTransportEnabled = stub.transportEnabled,
                    autoIdentifyNodes = autoIdentifyNodes,
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    /** The merged tree - what a screen reader actually walks. */
    private fun screenTree(): String = composeTestRule.snapshotAllWindows()

    /**
     * The tree with the wall clock folded out: the assertion inside keeps the timestamp's *format*
     * pinned, so [clocklessTree] can only hide the value, never the presence or shape of the
     * "Last Seen" subtitle.
     */
    private fun clocklessTree(requiresTimestamp: Boolean = true): String {
        val tree = screenTree()
        if (requiresTimestamp) {
            assertTrue(
                "expected the Last Seen card to render an absolute timestamp matching $TIMESTAMP in:\n$tree",
                TIMESTAMP.containsMatchIn(tree),
            )
        }
        return tree.replace(TIMESTAMP, "<timestamp>")
    }

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        org.junit.Assert.assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics")
    }

    private companion object {
        /** `MMM dd, yyyy 'at' HH:mm:ss` as [AnnounceDetailScreen.formatFullTimestamp] renders it. */
        val TIMESTAMP = Regex("[A-Z][a-z]{2} \\d{2}, \\d{4} at \\d{2}:\\d{2}:\\d{2}")

        val DELIVERY_STRINGS =
            listOf(
                "Text = '[Node Details]'",
                "Text = '[Start Chat]'",
                "ContentDescription = '[Save peer]'",
                "Text = '[Destination Hash, 0102030405060708090a0b0c0d0e0f10]'",
                "Text = '[Network Distance]'",
                "Text = '[1 hop]'",
                "Text = '[Destination Aspect]'",
                "Text = '[LXMF messaging peer]'",
                "Text = '[Last Seen]'",
                "Text = '[Block]'",
            )

        val RELAY_STRINGS =
            listOf(
                "Text = '[Set as My Relay]'",
                "Text = '[Add to priority list]'",
                "Text = '[Transfer Size Limit]'",
                "Text = '[25 MB]'",
                "Text = '[Stamp Cost]'",
                "Text = '[2 hops]'",
            )

        val OWNED_RELAY_STRINGS =
            listOf(
                "Text = '[Current Relay]'",
                "Text = '[In priority list]'",
                "Text = '[Peering Cost]'",
            )

        val NOMADNET_STRINGS =
            listOf(
                "Text = '[Browse Site]'",
                "Text = '[Auto-Identify]'",
                "Role = 'Switch'",
                "ToggleableState = 'On'",
            )

        val NOT_FOUND_STRINGS =
            listOf(
                "Text = '[Node not found]'",
                "Text = '[Go Back]'",
            )

        val BLOCK_DIALOG_STRINGS =
            listOf(
                "Text = '[Block Harness Peer?]'",
                "Text = '[Also delete conversation and messages]'",
                "Text = '[Also blackhole (don't relay their announces)]'",
                "Text = '[Cancel]'",
            )
    }
}
