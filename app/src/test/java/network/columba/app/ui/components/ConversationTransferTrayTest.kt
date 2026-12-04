package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.TransferPhase
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.service.SyncProgress
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ConversationTransferTray]: Robolectric over the real production
 * composable (`TransferProgressComponents.kt:83-139`). `TransferProgressComponentsTest` already pins the
 * tray's visible arithmetic thoroughly — the relay label, the direct label and its plural, the byte
 * weighting of several transfers, the averaging of size-less ones, and that a relay at `progress = 1f`
 * stops drawing.
 *
 * This class pins the four remaining behaviours, all of which are structure rather than text:
 *
 *  - with no relay sync and nothing incoming the composable composes **nothing** (`:93`, the `?: return`),
 *    so an idle chat list has no empty tray row;
 *  - the whole state is announced to accessibility as one description — `"<label>, <percent> percent"` on
 *    the tray node itself (`:104,112`). The two visible `Text`s are separate nodes, so nothing else in the
 *    suite would notice the semantics block being dropped, and a screen-reader user would be left with a
 *    progress bar with no meaning;
 *  - the "N direct transfers also active" footnote is conditioned on *both* relay progress and a non-empty
 *    incoming list (`:127-137`): relay-only sync must not claim a direct transfer is running alongside it;
 *  - relay precedence only applies while `syncProgress` is an `InProgress` below 1, so a finished
 *    (`Complete`) sync hands the label back to the still-running direct transfers instead of naming a sync
 *    that already ended.
 *
 * The clamp case is the last claim: `weightedProgress()` returns the raw average, and only
 * `progress.coerceIn(0f, 1f)` (`:103,124`) keeps a transfer reporting a byte count ahead of its own total
 * from rendering `140%` and pushing a `LinearProgressIndicator` out of range.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConversationTransferTrayTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Nothing to report means no tray: an idle chat list must not gain a zero-height progress row. */
    @Test
    fun trayIsAbsentWhenSyncIsIdleAndNothingIsIncoming() {
        renderTray(incomingTransfers = emptyList(), syncProgress = SyncProgress.Idle)

        composeRule.onNodeWithTag(TRAY_TAG).assertDoesNotExist()
    }

    /**
     * The tray's user-facing state exists twice: as the label and the percent text, and as one combined
     * content description on the tray node. The second is what a screen reader gets, and it is a separate
     * `semantics` modifier from the visible row, so it is asserted independently of the texts.
     */
    @Test
    fun trayAnnouncesItsLabelAndPercentAsOneAccessibilityDescription() {
        renderTray(incomingTransfers = emptyList(), syncProgress = SyncProgress.InProgress("receiving", 0.41f))

        composeRule
            .onNodeWithTag(TRAY_TAG)
            .assertContentDescriptionEquals("Receiving messages via relay, 41 percent")
    }

    /**
     * Relay sync alone must not mention direct transfers: the footnote needs a non-empty incoming list, not
     * just a relay percentage, or the tray promises activity that is not happening.
     */
    @Test
    fun relayOnlySyncOmitsTheDirectTransfersAlsoActiveFootnote() {
        renderTray(incomingTransfers = emptyList(), syncProgress = SyncProgress.InProgress("receiving", 0.41f))

        composeRule.onNodeWithText("Receiving messages via relay").assertIsDisplayed()
        composeRule.onAllNodesWithText("direct transfer also active", substring = true).assertCountEquals(0)
    }

    /**
     * A sync that has already completed is not progress: relay precedence comes from
     * `syncProgress as? SyncProgress.InProgress` with `progress < 1f`, so with `Complete` and one live
     * incoming resource the tray must show the direct label and the direct percentage instead.
     */
    @Test
    fun finishedSyncHandsTheLabelBackToTheRunningDirectTransfer() {
        renderTray(
            incomingTransfers = listOf(incoming(progress = 0.38f, totalBytes = 2_100_000L)),
            syncProgress = SyncProgress.Complete,
        )

        composeRule.onNodeWithText("Receiving a message directly").assertIsDisplayed()
        composeRule.onNodeWithText("38%").assertIsDisplayed()
        composeRule.onNodeWithText("Receiving messages via relay").assertDoesNotExist()
    }

    /**
     * A transfer that reports more bytes done than its total (a resumed resource whose total shrank) must
     * still render a legal bar: the tray clamps before formatting, so the user reads `100%` and never
     * `140%`.
     */
    @Test
    fun progressBeyondOneIsClampedToOneHundredPercent() {
        renderTray(
            incomingTransfers = listOf(incoming(progress = 1.4f, totalBytes = 1_000_000L)),
            syncProgress = SyncProgress.Idle,
        )

        composeRule.onNodeWithTag(TRAY_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("100%", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("140%").assertDoesNotExist()
    }

    private fun renderTray(
        incomingTransfers: List<TransferProgressUpdate>,
        syncProgress: SyncProgress,
    ) {
        composeRule.setContent {
            MaterialTheme {
                ConversationTransferTray(
                    incomingTransfers = incomingTransfers,
                    syncProgress = syncProgress,
                )
            }
        }
    }

    private fun incoming(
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

    private companion object {
        const val TRAY_TAG = "conversation_transfer_tray"
    }
}
