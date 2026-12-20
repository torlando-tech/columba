package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.BlockLookupState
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
 * Layer A for [CallDetailsRecord]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility tree of the
 * real record body over three states chosen so the tree's conditional branches all
 * appear somewhere in the goldens —
 *
 * - `completed`: a connected-then-ended outgoing call with a current destination, so
 *   every timestamp row, the duration row and all three actions (Call again / View peer
 *   details / Block peer) appear enabled, and nothing renders as "Not reached".
 * - `missedIncoming`: never connected, no current destination, an unnamed peer and an
 *   inferred ending — pins the fallback title, the "Not reached" placeholders, the
 *   inferred-ending note, and the absence of the duration row and of View peer.
 * - `blockedErrors`: a blocked peer whose local identity no longer matches, carrying a
 *   failure reason — the three error banners, the localized reason and the Unblock
 *   label, all at once.
 *
 * Timestamps are fixed mid-afternoon UTC, and the live-duration branch
 * (`isActiveAttempt` with no `endedAt`) is deliberately never recorded: it renders
 * `System.currentTimeMillis()` once a second, so a golden over it would drift. That
 * state's stable half (outcome live, duration row present) is pinned behaviorally in
 * `CallDetailsRecordTest`.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallDetailsRecordSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun completed_matchesSemanticsSnapshot() {
        render(
            record = completedRecord(),
            blockState = BlockLookupState.UNBLOCKED,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            "Alice Nomad",
            REMOTE_HASH,
            "Connected then ended",
            "Medium Quality",
            "Connected duration",
            "1:00",
            CALL_AGAIN,
            VIEW_PEER,
            "Block peer",
        )
        assertTreeLacksContent(
            tree,
            "Not reached",
            "Ending inferred after service recovery",
            "Recovering call status",
            ACTION_ERROR,
            RECOVERY_REQUIRED,
            IDENTITY_CHANGED,
        )
        assertSnapshot("CallDetailsRecord-completed", "connected then ended, destination available", tree)
    }

    @Test
    fun missedIncoming_matchesSemanticsSnapshot() {
        render(
            record =
                completedRecord().copy(
                    displayName = null,
                    connectedAt = null,
                    outcome = "MISSED_INCOMING",
                    inferredEnding = true,
                    currentDestinationHash = null,
                ),
            blockState = BlockLookupState.UNBLOCKED,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            "Peer BBBBBBBB",
            "Missed",
            "Not reached",
            "Ending inferred after service recovery",
            CALL_AGAIN,
        )
        assertTreeLacksContent(tree, VIEW_PEER, "Connected duration")
        assertSnapshot("CallDetailsRecord-missedIncoming", "never connected, no current destination", tree)
    }

    @Test
    fun blockedErrors_matchesSemanticsSnapshot() {
        render(
            record =
                completedRecord().copy(
                    failureReason = "MICROPHONE_PERMISSION_DENIED",
                    currentDestinationHash = null,
                ),
            blockState = BlockLookupState.BLOCKED,
            actionError = true,
            runtimeBlockRecoveryRequired = true,
            localIdentityMatches = false,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            "Microphone permission denied",
            "Unblock peer",
            ACTION_ERROR,
            RECOVERY_REQUIRED,
            IDENTITY_CHANGED,
        )
        assertTreeLacksContent(tree, VIEW_PEER, "Recovering call status")
        assertSnapshot("CallDetailsRecord-blockedErrors", "blocked peer, identity changed, all banners", tree)
    }

    private fun render(
        record: CallHistoryRecord,
        blockState: BlockLookupState,
        actionError: Boolean = false,
        runtimeBlockRecoveryRequired: Boolean = false,
        localIdentityMatches: Boolean = true,
    ) {
        composeRule.setContent {
            MaterialTheme {
                // A LazyColumn composes only what its viewport shows, so a golden taken at
                // the host viewport would characterize whatever happened to fit. The record
                // body is under ~900dp of rows and actions at font scale 1, so this fixed
                // 1600dp frame composes all of it: the golden then pins the whole body.
                withWindowHeightDp(1600) {
                    CallDetailsRecord(
                        record = record,
                        blockState = blockState,
                        actionError = actionError,
                        runtimeBlockRecoveryRequired = runtimeBlockRecoveryRequired,
                        localIdentityMatches = localIdentityMatches,
                        canStartCall = true,
                        recoveryPending = false,
                        isActiveAttempt = false,
                        onCallAgain = { _, _ -> },
                        onViewPeer = {},
                        onToggleBlocked = {},
                    )
                }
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
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private fun completedRecord() =
        CallHistoryRecord(
            callAttemptId = "attempt-golden",
            localIdentityHash = LOCAL_HASH,
            localIdentityName = "Home",
            remoteIdentityHash = REMOTE_HASH,
            direction = "OUTGOING",
            peerDisplayNameSnapshot = "Snapshot name",
            codecProfileCode = PROFILE_CODE,
            attemptedAt = BASE,
            ringingAt = BASE + 2_000L,
            connectedAt = BASE + 5_000L,
            endedAt = BASE + 65_000L,
            outcome = "CONNECTED_ENDED",
            inferredEnding = false,
            failureReason = null,
            displayName = "Alice Nomad",
            currentDestinationHash = DESTINATION_HASH,
        )

    companion object {
        private val LOCAL_HASH = "a".repeat(32)

        private val REMOTE_HASH = "b".repeat(32)

        private val DESTINATION_HASH = "c".repeat(32)

        /** 0x40 = QUALITY_MEDIUM, so the profile row renders a real label rather than the fallback. */
        private const val PROFILE_CODE = 0x40

        /**
         * Mid-afternoon UTC so a rendered `MMM d, yyyy, h:mm:ss a` label cannot flip to the
         * next day between a machine in UTC-12 and one in UTC+9.
         */
        private const val BASE = 1_764_601_200_000L

        private const val CALL_AGAIN = "Call again"

        private const val VIEW_PEER = "View peer details"

        private const val ACTION_ERROR =
            "The action failed. Check the current block state before retrying."

        private const val RECOVERY_REQUIRED =
            "Runtime block recovery did not complete. Calling is disabled until block state is reconciled."

        private const val IDENTITY_CHANGED =
            "The active local identity changed. Block actions are unavailable for this record."
    }
}
