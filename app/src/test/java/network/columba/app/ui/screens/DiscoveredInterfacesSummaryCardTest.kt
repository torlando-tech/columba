package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [DiscoveredInterfacesSummaryCard]: Robolectric over the real production
 * composable (`InterfaceManagementScreen.kt:1691-1811`) with a recorder for its single callback `onClick`, which
 * `InterfaceManagementScreen.kt:345-355` routes to the discovered-interfaces detail screen. The four counts and
 * `isDiscoveryEnabled` are plain parameters, so there is nothing to fake: the only seam is the tap.
 *
 * The interesting behaviour is a precedence the counts alone cannot express. `isDiscoveryEnabled` gates the whole
 * body (`:1750`), so a card rendered with discovery off must show the configure line even when the caller hands
 * it seven discovered interfaces and a full 3/2/1 breakdown — those numbers came from a previous session's
 * cache, and presenting them as current would tell the user discovery is working when it is switched off. Each
 * `StatusBadge` is then gated on its *own* count, not on the total (`:1762-1782`), so a total with an empty
 * breakdown renders the total line alone, and a zero badge never appears.
 *
 * The card is one `Card(onClick = ...)`, so the heading, the total line, a badge and the trailing "View details"
 * icon are all the same merged target: tapping each of them must raise `onClick` exactly once, and the whole
 * composition must expose exactly one clickable node. That is what keeps a refactor that split the row into a
 * clickable title plus a clickable chevron (two taps for one navigation) or one that dropped the icon's
 * affordance (a title-only tap target, invisible to a user aiming right) from passing unnoticed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class DiscoveredInterfacesSummaryCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * The card's five inputs, observable: the compose rule's activity accepts exactly one `setContent`, so the
     * discovery-mode test moves the same composition instead of building a second one — which is also how the
     * management screen changes the card, as its discovery flow republishes the counts.
     */
    private class Shown(
        totalCount: Int,
        availableCount: Int,
        unknownCount: Int,
        staleCount: Int,
        isDiscoveryEnabled: Boolean,
    ) {
        var totalCount by mutableStateOf(totalCount)
        var availableCount by mutableStateOf(availableCount)
        var unknownCount by mutableStateOf(unknownCount)
        var staleCount by mutableStateOf(staleCount)
        var isDiscoveryEnabled by mutableStateOf(isDiscoveryEnabled)

        fun update(
            totalCount: Int,
            availableCount: Int,
            unknownCount: Int,
            staleCount: Int,
            isDiscoveryEnabled: Boolean,
        ) {
            this.totalCount = totalCount
            this.availableCount = availableCount
            this.unknownCount = unknownCount
            this.staleCount = staleCount
            this.isDiscoveryEnabled = isDiscoveryEnabled
        }
    }

    /** The inputs of the composition this test installed. */
    private lateinit var shown: Shown

    /** The card's only callback. */
    private class Recorder {
        var opens = 0
    }

    // ========== Enabled / disabled precedence ==========

    /**
     * Discovery switched off outranks every count the caller passes: the configure line replaces the found line,
     * and no badge is drawn at all (`:1750`, `:1791-1797`). The counts handed over here are deliberately a full
     * 7 / 3 / 2 / 1 — that is the stale-cache state a user actually sees right after turning discovery off, and a
     * card that rendered the breakdown because the numbers were non-zero would report a discovery run that never
     * happened.
     */
    @Test
    fun disabledDiscoveryReplacesEvenAFullBreakdownWithTheConfigureLine() {
        renderCard(
            totalCount = DISABLED_TOTAL,
            availableCount = AVAILABLE_COUNT,
            unknownCount = UNKNOWN_COUNT,
            staleCount = STALE_COUNT,
            isDiscoveryEnabled = false,
            recorder = Recorder(),
        )

        composeRule.onNodeWithText(resText(R.string.iface_discovery_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_mgmt_discovery_configure)).assertIsDisplayed()
        composeRule.onNodeWithText(formatRes(R.string.iface_mgmt_discovery_found, DISABLED_TOTAL)).assertDoesNotExist()
        assertNoBreakdownBadges()
    }

    /**
     * With discovery on and a populated cache, the card states the total and repeats each non-zero bucket as
     * `"<count> <label>"` (`StatusBadge`, `:1922-1942`) — so the badge count and the total come from different
     * parameters and are asserted separately: a card that derived the badge from the total, or dropped one bucket,
     * cannot match all four strings.
     */
    @Test
    fun enabledDiscoveryWithACacheStatesTheTotalAndEveryNonZeroBucket() {
        renderCard(
            totalCount = TOTAL_WITH_BREAKDOWN,
            availableCount = AVAILABLE_COUNT,
            unknownCount = UNKNOWN_COUNT,
            staleCount = STALE_COUNT,
            isDiscoveryEnabled = true,
            recorder = Recorder(),
        )

        composeRule.onNodeWithText(resText(R.string.iface_discovery_title)).assertIsDisplayed()
        composeRule.onNodeWithText(formatRes(R.string.iface_mgmt_discovery_found, TOTAL_WITH_BREAKDOWN)).assertIsDisplayed()
        composeRule.onNodeWithText("$AVAILABLE_COUNT ${resText(R.string.iface_mgmt_badge_available)}").assertIsDisplayed()
        composeRule.onNodeWithText("$UNKNOWN_COUNT ${resText(R.string.iface_mgmt_badge_unknown)}").assertIsDisplayed()
        composeRule.onNodeWithText("$STALE_COUNT ${resText(R.string.iface_mgmt_badge_stale)}").assertIsDisplayed()
    }

    /**
     * Discovery on with a total but three zero buckets: the total line still renders (the user did discover
     * interfaces) and no badge appears, because each bucket is gated on its own count rather than on the total
     * (`:1762-1782`). The empty-cache arm right below it is a different string entirely — "no interfaces found"
     * is not the same statement as "found, none classified" — so both are pinned.
     */
    @Test
    fun enabledDiscoveryWithATotalButNoClassifiedBucketsShowsTheTotalAlone() {
        renderCard(
            totalCount = TOTAL_WITHOUT_BREAKDOWN,
            availableCount = 0,
            unknownCount = 0,
            staleCount = 0,
            isDiscoveryEnabled = true,
            recorder = Recorder(),
        )

        composeRule.onNodeWithText(formatRes(R.string.iface_mgmt_discovery_found, TOTAL_WITHOUT_BREAKDOWN)).assertIsDisplayed()
        assertNoBreakdownBadges()
        composeRule.onNodeWithText(resText(R.string.iface_mgmt_discovery_empty)).assertDoesNotExist()
    }

    /**
     * Discovery on with nothing discovered: the "no interfaces yet" line, and neither the found line nor any
     * configure line — the user's next action is to wait or re-scan, not to reconfigure.
     */
    @Test
    fun enabledDiscoveryWithNothingFoundSaysNothingWasFoundWithoutOfferingConfiguration() {
        renderCard(
            totalCount = 0,
            availableCount = 0,
            unknownCount = 0,
            staleCount = 0,
            isDiscoveryEnabled = true,
            recorder = Recorder(),
        )

        composeRule.onNodeWithText(resText(R.string.iface_mgmt_discovery_empty)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_mgmt_discovery_configure)).assertDoesNotExist()
        composeRule.onNodeWithText(formatRes(R.string.iface_mgmt_discovery_found, 0)).assertDoesNotExist()
    }

    // ========== Tap target ==========

    /**
     * One navigation from each region a user can actually aim at: heading, total line, a status badge and the
     * trailing "View details" icon. Each is looked up in the **unmerged** tree and hit with a raw gesture at its
     * own centre — the merged tree collapses all four into the card, so four `performClick()`s there would re-tap
     * a single node and say nothing about coverage. Their centres are required to be four distinct points first,
     * so the test cannot quietly degrade into four taps on one spot; then every tap must raise `onClick` exactly
     * once more, which is what rules out both a dead region and a double-fire from a nested clickable.
     */
    @Test
    fun everyRegionOfAnEnabledCardOpensTheDetailScreenOncePerTap() {
        val recorder = Recorder()
        renderCard(
            totalCount = TOTAL_WITH_BREAKDOWN,
            availableCount = AVAILABLE_COUNT,
            unknownCount = UNKNOWN_COUNT,
            staleCount = STALE_COUNT,
            isDiscoveryEnabled = true,
            recorder = recorder,
        )

        val regions =
            listOf(
                composeRule.onNode(hasText(resText(R.string.iface_discovery_title)), useUnmergedTree = true),
                composeRule.onNode(
                    hasText(formatRes(R.string.iface_mgmt_discovery_found, TOTAL_WITH_BREAKDOWN)),
                    useUnmergedTree = true,
                ),
                composeRule.onNode(
                    hasText("$AVAILABLE_COUNT ${resText(R.string.iface_mgmt_badge_available)}"),
                    useUnmergedTree = true,
                ),
                composeRule.onNode(hasContentDescription(resText(R.string.iface_view_details)), useUnmergedTree = true),
            )
        val centres = regions.map { it.fetchSemanticsNode().boundsInRoot.center }
        assertEquals(
            "The four regions must be four distinct points to be worth tapping separately: $centres",
            4,
            centres.distinct().size,
        )

        regions.forEachIndexed { index, region ->
            region.performTouchInput { click() }
            assertEquals(index + 1, recorder.opens)
        }
    }

    /**
     * The disabled state is navigable too — tapping it is how the user reaches the screen where discovery can be
     * turned on — and it must expose exactly one clickable node, with no badges left behind to imply state.
     */
    @Test
    fun disabledCardStillNavigatesOnTapAndExposesExactlyOneClickableTarget() {
        val recorder = Recorder()
        renderCard(
            totalCount = 0,
            availableCount = 0,
            unknownCount = 0,
            staleCount = 0,
            isDiscoveryEnabled = false,
            recorder = recorder,
        )

        composeRule.onNodeWithContentDescription(resText(R.string.iface_view_details)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_discovery_title)).performClick()

        assertEquals(1, recorder.opens)
        assertEquals(1, composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }

    /**
     * The trailing arrow is the only accessibility-labelled affordance on the card, in both modes (`:1799-1808`):
     * a screen-reader user's only way to name the action. The tint differs by mode, which is paint, so the
     * assertion is on the published label rather than a color.
     */
    @Test
    fun arrowAffordanceKeepsItsViewDetailsLabelInBothDiscoveryModes() {
        renderCard(
            totalCount = TOTAL_WITH_BREAKDOWN,
            availableCount = AVAILABLE_COUNT,
            unknownCount = UNKNOWN_COUNT,
            staleCount = STALE_COUNT,
            isDiscoveryEnabled = true,
            recorder = Recorder(),
        )
        composeRule.onNodeWithContentDescription(resText(R.string.iface_view_details)).assertIsDisplayed()

        shown.update(
            totalCount = 0,
            availableCount = 0,
            unknownCount = 0,
            staleCount = 0,
            isDiscoveryEnabled = false,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(resText(R.string.iface_view_details)).assertIsDisplayed()
    }

    // ========== Rig ==========

    private fun assertNoBreakdownBadges() {
        composeRule.onNodeWithText(resText(R.string.iface_mgmt_badge_available), substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.iface_mgmt_badge_unknown), substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.iface_mgmt_badge_stale), substring = true).assertDoesNotExist()
    }

    private fun renderCard(
        totalCount: Int,
        availableCount: Int,
        unknownCount: Int,
        staleCount: Int,
        isDiscoveryEnabled: Boolean,
        recorder: Recorder,
    ) {
        shown = Shown(totalCount, availableCount, unknownCount, staleCount, isDiscoveryEnabled)
        composeRule.setContent {
            ColumbaTheme {
                DiscoveredInterfacesSummaryCard(
                    totalCount = shown.totalCount,
                    availableCount = shown.availableCount,
                    unknownCount = shown.unknownCount,
                    staleCount = shown.staleCount,
                    isDiscoveryEnabled = shown.isDiscoveryEnabled,
                    onClick = { recorder.opens++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun formatRes(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    companion object {
        private const val DISABLED_TOTAL = 7
        private const val TOTAL_WITH_BREAKDOWN = 6
        private const val TOTAL_WITHOUT_BREAKDOWN = 4
        private const val AVAILABLE_COUNT = 3
        private const val UNKNOWN_COUNT = 2
        private const val STALE_COUNT = 1
    }
}
