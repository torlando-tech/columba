package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.DownloadProgress
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [DownloadingStep] (issue 164, `plan-harness.md` §1).
 *
 * `OfflineMapDownloadScreenTest` walks this step's status labels one mount per state, which proves
 * each label is reachable but not how a state is chosen: the headline comes out of a `when` whose
 * branch order *is* the priority (complete beats error beats the ViewModel's own status line beats
 * the generic "Downloading..." text), the percentage a user stares at is the progress fraction
 * truncated rather than rounded, and the resource counters go into "%1$d / %2$d resources" by
 * position. Those three, plus "cancel is the only thing you can press while a download is running"
 * and "nothing is pressable before it has any numbers", are what this file pins.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadingStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var cancelCount = 0

    @Test
    fun theProgressFractionIsShownAsATruncatedPercentageAndTheResourceCounts() {
        render(
            DownloadProgress(
                progress = 0.4299f,
                completedResources = 21,
                requiredResources = 50,
            ),
        )

        composeRule.onNodeWithText("42%").assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_resources_progress, 21, 50))
            .assertIsDisplayed()
    }

    @Test
    fun aStatusFromTheBackendReplacesTheGenericDownloadingLabel() {
        render(
            DownloadProgress(
                progress = 0.5f,
                completedResources = 1,
                requiredResources = 2,
                statusMessage = UiMessage.Raw("Caching map style"),
            ),
        )

        composeRule.onNodeWithText("Caching map style").assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_status_downloading))
            .assertDoesNotExist()
    }

    @Test
    fun aFailureReplacesTheStatusLineAndKeepsItsReasonOnScreen() {
        render(
            DownloadProgress(
                progress = 1f,
                completedResources = 3,
                requiredResources = 5,
                errorMessage = UiMessage.Raw("Tile server unreachable"),
                statusMessage = UiMessage.Raw("Caching map style"),
            ),
        )

        composeRule.onNodeWithText(resText(R.string.offline_map_download_status_error)).assertIsDisplayed()
        composeRule.onNodeWithText("Tile server unreachable").assertIsDisplayed()
        composeRule.onNodeWithText("Caching map style").assertDoesNotExist()
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun aCompletedDownloadKeepsItsHeadlineEvenBesideAnErrorAndAStatus() {
        render(
            DownloadProgress(
                progress = 1f,
                completedResources = 5,
                requiredResources = 5,
                isComplete = true,
                errorMessage = UiMessage.Raw("Tile server unreachable"),
                statusMessage = UiMessage.Raw("Caching map style"),
            ),
        )

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_status_complete))
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_status_error))
            .assertDoesNotExist()
        composeRule.onNodeWithText("Caching map style").assertDoesNotExist()
        composeRule.onNodeWithText("Tile server unreachable").assertIsDisplayed()
    }

    @Test
    fun anInFlightDownloadOffersCancelAsItsOnlyAction() {
        render(
            DownloadProgress(
                progress = 0.25f,
                completedResources = 1,
                requiredResources = 4,
            ),
        )

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        composeRule.onNodeWithText(resText(R.string.offline_map_download_cancel)).performClick()

        assertEquals("Cancel must fire once per tap", 1, cancelCount)
    }

    @Test
    fun aStepWithoutAnyProgressYetAsksForNothingAndCountsNothing() {
        render(null)

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_preparing_download))
            .assertIsDisplayed()
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertCountEquals(1)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
        composeRule.onAllNodes(showsPercentage()).assertCountEquals(0)
    }

    private fun render(progress: DownloadProgress?) {
        composeRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = { cancelCount++ },
            )
        }
        composeRule.waitForIdle()
    }

    private fun showsPercentage(): SemanticsMatcher =
        SemanticsMatcher("node shows a percentage") { node ->
            node.config.contains(SemanticsProperties.Text) &&
                node.config[SemanticsProperties.Text].any { it.endsWith("%") }
        }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)
}
