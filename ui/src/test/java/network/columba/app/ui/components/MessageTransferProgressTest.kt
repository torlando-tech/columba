package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.TransferPhase
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [MessageTransferProgress] (issue 169, `plan-harness.md` §1).
 *
 * `TransferProgressComponentsTest` is a label matrix: which sentence each phase/delivery-method
 * combination picks, and that a non-transferring phase drops the stale percentage. It never touches
 * the arithmetic that turns `update.progress` into what the bubble shows and announces: the value
 * is coerced into 0f..1f before both the percent text and the progress-bar fraction, and that
 * coercion is the whole reason an out-of-range value reported by LXMF cannot render a bar past its
 * end or a negative one. It also never reads the two test tags the message bubbles key their
 * layout on. This file pins the clamp in both directions, the fraction handed to accessibility,
 * and the status/progress tag split — with an incoming transfer, which no existing
 * `MessageTransferProgress` case uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageTransferProgressTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun queuedPhaseRendersTheStatusTagWithoutAnyProgressBar() {
        render(
            update(
                phase = TransferPhase.PREPARING,
                progress = 0.3f,
                currentAttempt = 1,
                maxAttempts = 5,
            ),
        )

        composeRule.onNodeWithTag(STATUS_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("Sending directly").assertIsDisplayed()
        composeRule.onNodeWithTag(PROGRESS_TAG).assertDoesNotExist()
        composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertCountEquals(0)
        composeRule
            .onAllNodesWithText("30%")
            .assertCountEquals(0)
    }

    @Test
    fun progressReportedAboveOneIsClampedToHundredPercent() {
        render(update(progress = 1.4f))

        composeRule.onNodeWithText("100%").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Transferring Resource, 100 percent").assertIsDisplayed()
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo(1f, 0f..1f)))
            .assertCountEquals(1)
    }

    @Test
    fun progressReportedBelowZeroIsClampedToZeroPercent() {
        render(update(progress = -0.5f))

        composeRule.onNodeWithText("0%").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Transferring Resource, 0 percent").assertIsDisplayed()
    }

    @Test
    fun progressBarCarriesTheSameFractionItPrints() {
        render(update(progress = 0.25f))

        composeRule.onNodeWithText("25%").assertIsDisplayed()
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.25f, 0f..1f)))
            .assertCountEquals(1)
    }

    @Test
    fun incomingResourceUsesTheSameProgressContractAsOutgoing() {
        render(
            TransferProgressUpdate(
                transferId = "resource-in",
                direction = Direction.IN,
                progress = 0.7f,
                phase = TransferPhase.TRANSFERRING,
                totalBytes = 2_100_000,
                deliveryMethod = DeliveryMethod.DIRECT,
            ),
        )

        composeRule.onNodeWithTag(PROGRESS_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("70%").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Transferring Resource, 70 percent").assertIsDisplayed()
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.7f, 0f..1f)))
            .assertCountEquals(1)
    }

    private fun render(update: TransferProgressUpdate) {
        composeRule.setContent {
            MaterialTheme {
                MessageTransferProgress(update = update)
            }
        }
        composeRule.waitForIdle()
    }

    private fun update(
        progress: Float,
        phase: TransferPhase = TransferPhase.TRANSFERRING,
        currentAttempt: Int? = null,
        maxAttempts: Int? = null,
    ) = TransferProgressUpdate(
        transferId = "resource-out",
        messageHash = "aabbcc",
        direction = Direction.OUT,
        progress = progress,
        phase = phase,
        totalBytes = 4_800_000,
        deliveryMethod = DeliveryMethod.DIRECT,
        currentAttempt = currentAttempt,
        maxAttempts = maxAttempts,
    )

    private companion object {
        const val STATUS_TAG = "message_transfer_status"
        const val PROGRESS_TAG = "message_resource_progress_bar"
    }
}
