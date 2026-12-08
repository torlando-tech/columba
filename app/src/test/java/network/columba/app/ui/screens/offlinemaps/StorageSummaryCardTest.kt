package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [StorageSummaryCard] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 171).
 *
 * `OfflineMapsScreenTest` renders this card as part of the screen and checks the happy-looking strings are
 * on screen. This class pins the card's own state→UI contract, which is what the extraction must preserve:
 * the storage string is a pre-formatted value handed in by the screen, and the card must show it
 * verbatim — no reformatting, no truncation; `regionCount` is rendered by `toString()`, so a later switch
 * to a locale-aware number format would silently insert digit grouping the test would catch; the two
 * values stay two distinct nodes even when both are zero-ish ("0 B" and "0"); and the storage value stays
 * in the left column with the count right-aligned, so swapping the two columns is a failure rather than a
 * layout nobody notices.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StorageSummaryCardTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun show(
        totalStorage: String,
        regionCount: Int,
    ) {
        composeRule.setContent {
            StorageSummaryCard(
                totalStorage = totalStorage,
                regionCount = regionCount,
            )
        }
        composeRule.waitForIdle()
    }

    @Test
    fun storageSummaryCard_rendersTheStorageStringVerbatim() {
        show(totalStorage = "1.25 GB", regionCount = 3)

        composeRule.onNodeWithText("1.25 GB").assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.offline_maps_total_storage)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.offline_maps_regions)).assertIsDisplayed()
    }

    @Test
    fun storageSummaryCard_regionCountHasNoDigitGrouping() {
        show(totalStorage = "12.5 MB", regionCount = 12345)

        composeRule.onNodeWithText("12345").assertIsDisplayed()
        composeRule.onNodeWithText("12,345").assertDoesNotExist()
    }

    @Test
    fun storageSummaryCard_zeroBytesAndZeroRegions_stayTwoSeparateValues() {
        show(totalStorage = "0 B", regionCount = 0)

        composeRule.onNodeWithText("0 B").assertIsDisplayed()
        composeRule.onAllNodesWithText("0").assertCountEquals(1)
    }

    @Test
    fun storageSummaryCard_eachLabelAppearsExactlyOnce() {
        show(totalStorage = "150 MB", regionCount = 3)

        composeRule.onAllNodesWithText(res(R.string.offline_maps_total_storage)).assertCountEquals(1)
        composeRule.onAllNodesWithText(res(R.string.offline_maps_regions)).assertCountEquals(1)
    }

    @Test
    fun storageSummaryCard_storageValueSitsLeftOfRegionCount() {
        show(totalStorage = "150 MB", regionCount = 3)

        val storageLeft =
            composeRule
                .onNodeWithText("150 MB")
                .fetchSemanticsNode()
                .boundsInRoot
                .left
        val countLeft =
            composeRule
                .onNodeWithText("3")
                .fetchSemanticsNode()
                .boundsInRoot
                .left
        assertTrue(
            "storage value starts at $storageLeft px and the region count at $countLeft px: the summary " +
                "pairs each label with the column it belongs to, so the two values must not trade places",
            storageLeft < countLeft,
        )
    }

    @Test
    fun storageSummaryCard_longStorageStringDoesNotPushTheRegionCountAway() {
        show(totalStorage = "1.5 TB used of 4 TB", regionCount = 12)

        composeRule.onNodeWithText("1.5 TB used of 4 TB").assertExists()
        composeRule.onNodeWithText("12").assertIsDisplayed()
    }

    private fun res(id: Int): String = context.getString(id)
}
