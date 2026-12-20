package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.BlockLookupState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [CallDetailsRecord]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): every callback and every
 * guarded path of the record body, rendered directly so the props the screen wrapper
 * hides can be pinned one at a time.
 *
 * `CallDetailsContentTest` already pins the content-level wiring (the Call-again payload,
 * the View-peer tap, `LOADING` disabling Call again, the missing-record and
 * projection-error states). This class deliberately does not repeat those; it covers
 * what only the record itself can show — the block-authority labels and the
 * identity-change guard, the three error banners, `recoveryPending`, the
 * `failureReason` localization boundary (a raw reason token must never reach the
 * screen), the display-name fallback, duration-row presence and formatting, the
 * inferred-ending note, the malformed-hash guard on Call again, and the live row of an
 * in-flight attempt.
 *
 * The body is a `LazyColumn`, so a row below the host viewport is not composed at all
 * and asking for it would fail for the wrong reason: assertions on such a row either
 * scroll the list first ([Scenario.frameDp] `null`) or render inside a frame tall
 * enough to compose the whole body.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallDetailsRecordTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `call again hands the remote hash and the recorded profile code to the callback`() {
        var called: Pair<String, Int>? = null
        render(onCallAgain = { hash, profile -> called = hash to profile })

        scrollTo(CALL_AGAIN)
        composeRule.onNodeWithText(CALL_AGAIN).performClick()

        assertEquals(REMOTE_HASH to PROFILE_CODE, called)
    }

    @Test
    fun `call again reports an absent profile code as the sentinel and labels the row unknown`() {
        var called: Pair<String, Int>? = null
        render(
            Scenario(record = DEFAULT_RECORD.copy(codecProfileCode = null)),
            onCallAgain = { hash, profile -> called = hash to profile },
        )

        scrollTo("Unknown")
        composeRule.onNodeWithText("Unknown").assertIsDisplayed()
        scrollTo(CALL_AGAIN)
        composeRule.onNodeWithText(CALL_AGAIN).performClick()

        assertEquals(REMOTE_HASH to -1, called)
    }

    @Test
    fun `call again stays disabled for a remote identity that is not a hash`() {
        var called = false
        render(
            Scenario(record = DEFAULT_RECORD.copy(remoteIdentityHash = "not-a-hash")),
            onCallAgain = { _, _ -> called = true },
        )

        scrollTo(CALL_AGAIN)
        composeRule.onNodeWithText(CALL_AGAIN).assertIsNotEnabled()
        composeRule.onNodeWithText(CALL_AGAIN).performClick()

        assertFalse("A malformed peer identity must not start a call", called)
    }

    @Test
    fun `call again stays disabled while the block authority reports an error`() {
        var called = false
        render(
            Scenario(blockState = BlockLookupState.ERROR),
            onCallAgain = { _, _ -> called = true },
        )

        scrollTo(CALL_AGAIN)
        composeRule.onNodeWithText(CALL_AGAIN).assertIsNotEnabled()
        composeRule.onNodeWithText(CALL_AGAIN).performClick()

        assertFalse("An unresolved block authority must not start a call", called)
    }

    @Test
    fun `call again stays disabled when the runtime cannot start a call`() {
        var called = false
        render(
            Scenario(canStartCall = false),
            onCallAgain = { _, _ -> called = true },
        )

        scrollTo(CALL_AGAIN)
        composeRule.onNodeWithText(CALL_AGAIN).assertIsNotEnabled()
        composeRule.onNodeWithText(CALL_AGAIN).performClick()

        assertFalse("A runtime that cannot start a call must not be asked to", called)
    }

    @Test
    fun `block action is labelled for the blocked peer and reports the tap`() {
        var toggled = false
        render(
            Scenario(
                record = DEFAULT_RECORD.copy(currentDestinationHash = null),
                blockState = BlockLookupState.BLOCKED,
            ),
            onToggleBlocked = { toggled = true },
        )

        scrollTo(UNBLOCK)
        composeRule.onNodeWithText(BLOCK).assertDoesNotExist()
        composeRule.onNodeWithText(UNBLOCK).performClick()

        assertTrue("The block toggle must reach the caller", toggled)
    }

    @Test
    fun `block action is disabled while the block authority is still loading`() {
        var toggled = false
        render(
            Scenario(blockState = BlockLookupState.LOADING),
            onToggleBlocked = { toggled = true },
        )

        scrollTo(BLOCK)
        composeRule.onNodeWithText(BLOCK).assertIsNotEnabled()
        composeRule.onNodeWithText(BLOCK).performClick()

        assertFalse("Block state must be known before a block action fires", toggled)
    }

    @Test
    fun `block action is disabled once the local identity behind the record changed`() {
        var toggled = false
        render(
            Scenario(localIdentityMatches = false),
            onToggleBlocked = { toggled = true },
        )

        scrollTo(BLOCK)
        composeRule.onNodeWithText(BLOCK).assertIsNotEnabled()
        composeRule.onNodeWithText(BLOCK).performClick()

        assertFalse("A record from another local identity must not be mutable", toggled)
    }

    @Test
    fun `all three error banners show when their conditions are set`() {
        render(
            Scenario(
                actionError = true,
                runtimeBlockRecoveryRequired = true,
                localIdentityMatches = false,
                frameDp = FULL_BODY_FRAME_DP,
            ),
        )

        composeRule.onNodeWithText(ACTION_ERROR).assertExists()
        composeRule.onNodeWithText(RECOVERY_REQUIRED).assertExists()
        composeRule.onNodeWithText(IDENTITY_CHANGED).assertExists()
    }

    @Test
    fun `recovery pending replaces the stored outcome label`() {
        render(Scenario(recoveryPending = true))

        composeRule.onNodeWithText(RECOVERING).assertIsDisplayed()
        composeRule.onNodeWithText(CONNECTED_ENDED).assertDoesNotExist()
    }

    @Test
    fun `a blank display name falls back to the uppercased head of the remote hash`() {
        render(Scenario(record = DEFAULT_RECORD.copy(displayName = "   ")))

        composeRule.onNodeWithText("Peer BBBBBBBB").assertIsDisplayed()
    }

    @Test
    fun `a known failure reason is localized and the raw token never reaches the screen`() {
        render(Scenario(record = DEFAULT_RECORD.copy(failureReason = "NETWORK_UNAVAILABLE")))

        scrollTo("Network unavailable")
        composeRule.onNodeWithText("Network unavailable").assertExists()
        composeRule.onNodeWithText("NETWORK_UNAVAILABLE").assertDoesNotExist()
    }

    @Test
    fun `an unrecognized failure reason falls back to the generic label`() {
        render(Scenario(record = DEFAULT_RECORD.copy(failureReason = "TELEPATHY_LINK_DROPPED")))

        scrollTo("Unknown failure")
        composeRule.onNodeWithText("Unknown failure").assertExists()
    }

    @Test
    fun `the duration row reports the connected span in minutes and seconds`() {
        render()

        scrollTo(DURATION_LABEL)
        composeRule.onNodeWithText(DURATION_LABEL).assertExists()
        composeRule.onNodeWithText("1:00").assertExists()
    }

    @Test
    fun `the duration row is absent for a record that never connected`() {
        render(
            Scenario(
                record =
                    DEFAULT_RECORD.copy(
                        connectedAt = null,
                        outcome = "MISSED_INCOMING",
                    ),
            ),
        )

        composeRule.onNodeWithText(CONNECTED_LABEL).assertIsDisplayed()
        composeRule.onNodeWithText("Not reached").assertIsDisplayed()
        composeRule.onNodeWithText(DURATION_LABEL).assertDoesNotExist()
    }

    @Test
    fun `the inferred-ending note shows only for an inferred ending`() {
        render(Scenario(record = DEFAULT_RECORD.copy(inferredEnding = true)))

        scrollTo(INFERRED_ENDING)
        composeRule.onNodeWithText(INFERRED_ENDING).assertExists()
    }

    @Test
    fun `an in-flight attempt keeps the outcome live and keeps a duration row`() {
        // The record recomputes the duration once a second while an attempt runs, so the
        // clock is parked: the digits are whatever the wall clock says, and only the
        // rows' presence is a stable contract. The tall frame composes the whole body,
        // so nothing has to be scrolled while the clock is stopped.
        composeRule.mainClock.autoAdvance = false
        render(
            Scenario(
                record = DEFAULT_RECORD.copy(endedAt = null, outcome = null),
                isActiveAttempt = true,
                frameDp = FULL_BODY_FRAME_DP,
            ),
        )

        composeRule.onNodeWithText("In progress").assertExists()
        composeRule.onNodeWithText(DURATION_LABEL).assertExists()
    }

    private fun render(
        scenario: Scenario = Scenario(),
        onCallAgain: (String, Int) -> Unit = { _, _ -> },
        onViewPeer: () -> Unit = {},
        onToggleBlocked: () -> Unit = {},
    ) {
        composeRule.setContent {
            MaterialTheme {
                val body: @Composable () -> Unit = {
                    CallDetailsRecord(
                        record = scenario.record,
                        blockState = scenario.blockState,
                        actionError = scenario.actionError,
                        runtimeBlockRecoveryRequired = scenario.runtimeBlockRecoveryRequired,
                        localIdentityMatches = scenario.localIdentityMatches,
                        canStartCall = scenario.canStartCall,
                        recoveryPending = scenario.recoveryPending,
                        isActiveAttempt = scenario.isActiveAttempt,
                        onCallAgain = onCallAgain,
                        onViewPeer = onViewPeer,
                        onToggleBlocked = onToggleBlocked,
                    )
                }
                val frame = scenario.frameDp
                if (frame == null) {
                    body()
                } else {
                    withWindowHeightDp(frame) { body() }
                }
            }
        }
        if (composeRule.mainClock.autoAdvance) {
            composeRule.waitForIdle()
        } else {
            // One frame only: the caller parked the clock so the once-a-second live
            // duration ticker cannot run, but the initial composition still has to happen.
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    /** The record body is a LazyColumn, so an action below the fold only exists once it has been scrolled to. */
    private fun scrollTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text))
    }
}

/** The record props under test; [frameDp] renders the body inside a harness window that tall. */
private data class Scenario(
    val record: CallHistoryRecord = DEFAULT_RECORD,
    val blockState: BlockLookupState = BlockLookupState.UNBLOCKED,
    val actionError: Boolean = false,
    val runtimeBlockRecoveryRequired: Boolean = false,
    val localIdentityMatches: Boolean = true,
    val canStartCall: Boolean = true,
    val recoveryPending: Boolean = false,
    val isActiveAttempt: Boolean = false,
    val frameDp: Int? = null,
)

private val REMOTE_HASH = "b".repeat(32)

private val DESTINATION_HASH = "c".repeat(32)

/** 0x40 = QUALITY_MEDIUM; a code the profile table does not know would render "Unknown". */
private const val PROFILE_CODE = 0x40

/**
 * Mid-afternoon UTC so a rendered `MMM d, yyyy, h:mm:ss a` label cannot flip to the
 * next day between a machine in UTC-12 and one in UTC+9.
 */
private const val BASE = 1_764_601_200_000L

/** Tall enough that the record's `LazyColumn` composes every row and action. */
private const val FULL_BODY_FRAME_DP = 1600

private const val CALL_AGAIN = "Call again"

private const val BLOCK = "Block peer"

private const val UNBLOCK = "Unblock peer"

private const val CONNECTED_LABEL = "Connected"

private const val DURATION_LABEL = "Connected duration"

private const val CONNECTED_ENDED = "Connected then ended"

private const val RECOVERING = "Recovering call status"

private const val ACTION_ERROR =
    "The action failed. Check the current block state before retrying."

private const val RECOVERY_REQUIRED =
    "Runtime block recovery did not complete. Calling is disabled until block state is reconciled."

private const val IDENTITY_CHANGED =
    "The active local identity changed. Block actions are unavailable for this record."

private const val INFERRED_ENDING = "Ending inferred after service recovery"

private val DEFAULT_RECORD =
    CallHistoryRecord(
        callAttemptId = "attempt-record",
        localIdentityHash = "a".repeat(32),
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
