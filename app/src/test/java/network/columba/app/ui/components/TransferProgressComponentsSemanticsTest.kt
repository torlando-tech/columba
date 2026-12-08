package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.TransferPhase
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.service.SyncProgress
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
 * Layer A for the transfer-progress row components
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * trees of [MessageTransferProgress] and [ConversationTransferTray] recorded as
 * text, so a later extraction of `ui/components` into `:ui` can be shown to expose
 * the same nodes — the per-branch status label, the percentage that only the
 * TRANSFERRING phase renders, the announced contentDescription, and the
 * progress-bar node with its testTag.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TransferProgressComponentsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun transferringResource_matchesSemanticsSnapshot() {
        render {
            MessageTransferProgress(outgoing(progress = 0.64f))
        }
        val tree = rootTree()
        assertSnapshot(
            name = "TransferProgressComponents-messageTransferring",
            state = "OUT, TRANSFERRING, DIRECT, progress 0.64: 'Transferring Resource' label, 64% text, announced 'Transferring Resource, 64 percent', tagged progress bar",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Transferring Resource",
            "64%",
            "Transferring Resource, 64 percent",
            "message_resource_progress_bar",
        )
    }

    @Test
    fun directRetry_matchesSemanticsSnapshot() {
        render {
            MessageTransferProgress(
                outgoing(
                    progress = 0.03f,
                    phase = TransferPhase.PREPARING,
                    currentAttempt = 2,
                    maxAttempts = 5,
                ),
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "TransferProgressComponents-directRetry",
            state = "OUT, PREPARING, DIRECT, attempt 2 of 5: plain 'Retrying direct send (2/5)' status line, no percentage and no progress bar",
            tree = tree,
        )
        assertTreeHasContent(tree, "Retrying direct send (2/5)", "message_transfer_status")
        assertTreeLacksContent(tree, "%")
    }

    @Test
    fun propagatingFallback_matchesSemanticsSnapshot() {
        render {
            MessageTransferProgress(
                outgoing(
                    progress = 0.03f,
                    phase = TransferPhase.PREPARING,
                    deliveryMethod = DeliveryMethod.PROPAGATED,
                ),
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "TransferProgressComponents-propagating",
            state = "OUT, PREPARING, PROPAGATED: plain 'Sending to relay network' status line, no percentage and no progress bar",
            tree = tree,
        )
        assertTreeHasContent(tree, "Sending to relay network", "message_transfer_status")
        assertTreeLacksContent(tree, "%")
    }

    @Test
    fun trayRelayWithDirectActive_matchesSemanticsSnapshot() {
        render {
            ConversationTransferTray(
                incomingTransfers = listOf(incomingSized(progress = 0.38f, totalBytes = 2_100_000L)),
                syncProgress = SyncProgress.InProgress("receiving", 0.41f),
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "TransferProgressComponents-trayRelayWithDirect",
            state = "Relay sync 0.41 with one direct transfer active: 'Receiving messages via relay', 41%, announced percentage description, '1 direct transfer also active' note",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Receiving messages via relay",
            "41%",
            "Receiving messages via relay, 41 percent",
            "1 direct transfer also active",
            "conversation_transfer_tray",
        )
    }

    @Test
    fun trayWeightedDirect_matchesSemanticsSnapshot() {
        render {
            ConversationTransferTray(
                incomingTransfers =
                    listOf(
                        incomingSized(progress = 0.5f, totalBytes = 1_000_000L),
                        incomingSized(progress = 0.1f, totalBytes = 3_000_000L),
                    ),
                syncProgress = SyncProgress.Idle,
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "TransferProgressComponents-trayWeightedDirect",
            state = "Two direct downloads 1 MB @50% and 3 MB @10%: byte-weighted aggregate shows 'Receiving 2 messages directly' at 20%, no relay note",
            tree = tree,
        )
        assertTreeHasContent(tree, "Receiving 2 messages directly", "20%", "conversation_transfer_tray")
        assertTreeLacksContent(tree, "via relay")
    }

    @Test
    fun idleSyncAndNoTransfers_rendersNothing() {
        render {
            ConversationTransferTray(
                incomingTransfers = emptyList(),
                syncProgress = SyncProgress.Idle,
            )
        }
        val tree = rootTree()
        assertTreeLacksContent(tree, "conversation_transfer_tray", "Receiving")
    }

    private fun render(content: @Composable () -> Unit) {
        composeRule.setContent {
            MaterialTheme {
                content()
            }
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
     * empty scaffold.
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

    private fun outgoing(
        progress: Float,
        phase: TransferPhase = TransferPhase.TRANSFERRING,
        deliveryMethod: DeliveryMethod = DeliveryMethod.DIRECT,
        currentAttempt: Int? = null,
        maxAttempts: Int? = null,
    ) = TransferProgressUpdate(
        transferId = "resource-out",
        messageHash = "aabbcc",
        direction = Direction.OUT,
        progress = progress,
        phase = phase,
        totalBytes = 4_800_000,
        deliveryMethod = deliveryMethod,
        currentAttempt = currentAttempt,
        maxAttempts = maxAttempts,
    )

    private fun incomingSized(
        progress: Float,
        totalBytes: Long?,
    ) = TransferProgressUpdate(
        transferId = "resource-in",
        direction = Direction.IN,
        progress = progress,
        phase = TransferPhase.TRANSFERRING,
        totalBytes = totalBytes,
        deliveryMethod = DeliveryMethod.DIRECT,
    )
}
