package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.repository.OfflineMapRegion
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.UpdateCheckResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [OfflineMapRegionCard] (issue 173, `plan-harness.md` §1).
 *
 * `OfflineMapsScreenTest` walks this card's display states and its two confirmation dialogs
 * end-to-end. Unpinned are the guards around those dialogs — cancelling a delete must not delete,
 * confirming must close the dialog so one tap cannot delete twice, `isDeleting` must keep the
 * confirm dialog from opening at all, and "Update now" must not start a multi-minute re-download
 * before the user has confirmed it — plus the default-map star, whose whole contract is *when* it
 * is offered (only a completed region can be the map centre), that its icon says which way the
 * toggle will go, and that it reports the toggle without also deleting the region. The last pin
 * matters because the star and the trash icon sit in the same two-button column.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    // Same reason as OfflineMapsScreenTest: the card's action column and the dialogs it opens must
    // be inside the window for a tap to land.
    qualifiers = "w411dp-h891dp",
)
class OfflineMapRegionCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var deletions = 0
    private var updateChecks = 0
    private var updateNows = 0
    private var defaultToggles = 0

    @Test
    fun cancellingTheDeleteDialog_deletesNothing() {
        mountCard()

        openDeleteDialog()
        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()

        assertEquals("cancel must leave the map on the device", 0, deletions)
        composeRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertDoesNotExist()
    }

    @Test
    fun confirmingTheDeleteDialog_closesItSoOneTapDeletesOnce() {
        mountCard()

        openDeleteDialog()
        confirmButton(R.string.delete).performClick()

        assertEquals(
            "the dialog has to close with the request, or a second tap deletes a second time",
            1,
            deletions,
        )
        composeRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertDoesNotExist()
    }

    @Test
    fun whileADeleteIsRunning_theConfirmDialogNeverOpens() {
        mountCard(isDeleting = true)

        composeRule.onNodeWithContentDescription(deleteLabel).performClick()

        assertEquals("a second delete must not be queued while one is in flight", 0, deletions)
        composeRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertDoesNotExist()
    }

    @Test
    fun setDefaultToggle_offeredForCompleted() {
        // One status per test method: composeRule.setContent is single-shot, and a
        // per-status mount ties the toggle to its own card, so a production check on
        // the wrong status (e.g. ERROR instead of COMPLETE) reddens the exact card.
        assertTogglePresenceFor(OfflineMapRegion.Status.COMPLETE, expected = true)
    }

    @Test
    fun setDefaultToggle_withheldForPending() {
        assertTogglePresenceFor(OfflineMapRegion.Status.PENDING, expected = false)
    }

    @Test
    fun setDefaultToggle_withheldForDownloading() {
        assertTogglePresenceFor(OfflineMapRegion.Status.DOWNLOADING, expected = false)
    }

    @Test
    fun setDefaultToggle_withheldForError() {
        assertTogglePresenceFor(OfflineMapRegion.Status.ERROR, expected = false)
    }

    private fun assertTogglePresenceFor(
        status: OfflineMapRegion.Status,
        expected: Boolean,
    ) {
        mountCard(region = createRegion(status = status))
        if (expected) {
            composeRule
                .onNodeWithContentDescription(setDefaultLabel)
                .assertIsDisplayed()
            composeRule
                .onNodeWithContentDescription(resText(R.string.offline_map_remove_default))
                .assertDoesNotExist()
        } else {
            composeRule
                .onNodeWithContentDescription(setDefaultLabel)
                .assertDoesNotExist()
        }
    }

    @Test
    fun theDefaultStarSaysWhichWayItWillToggle() {
        mountCard(region = createRegion(isDefault = true))

        composeRule.onNodeWithContentDescription(resText(R.string.offline_map_remove_default)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(setDefaultLabel).assertDoesNotExist()
    }

    @Test
    fun theDefaultBadgeMarksOnlyTheRegionThatIsTheDefault() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    OfflineMapRegionCard(
                        region = createRegion(name = "Plain Region", isDefault = false),
                        onDelete = { deletions++ },
                        isDeleting = false,
                    )
                    OfflineMapRegionCard(
                        region = createRegion(name = "Home Region", isDefault = true),
                        onDelete = { deletions++ },
                        isDeleting = false,
                    )
                }
            }
        }

        // Counting one badge is not enough: a badge rendered on the wrong card passes that. The two
        // cards stack in the order given, so the badge has to sit with the region that is actually the
        // default - below the midpoint between the two card titles.
        val badge = composeRule.onAllNodesWithText(resText(R.string.rnode_wizard_default))[0]
        val badgeCenter = centerY(badge.fetchSemanticsNode().boundsInRoot)
        val plainTitleCenter = centerY(composeRule.onNodeWithText("Plain Region").fetchSemanticsNode().boundsInRoot)
        val homeTitleCenter = centerY(composeRule.onNodeWithText("Home Region").fetchSemanticsNode().boundsInRoot)
        assertTrue(
            "the badge marks the card whose region is the default, not just any card",
            badgeCenter > (plainTitleCenter + homeTitleCenter) / 2f,
        )
        assertEquals(
            "one default region, so exactly one badge",
            1,
            composeRule.onAllNodesWithText(resText(R.string.rnode_wizard_default)).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun theDefaultStar_togglesTheDefaultAndNothingElse() {
        mountCard()

        composeRule.onNodeWithContentDescription(setDefaultLabel).performClick()

        assertEquals(1, defaultToggles)
        assertEquals("the star sits beside the trash icon; it must not delete", 0, deletions)
        composeRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertDoesNotExist()
    }

    @Test
    fun updateNow_asksBeforeReplacingTheMapData() {
        val updateAvailable = UpdateCheckResult(regionId = 1L, currentVersion = "v1", latestVersion = "v2")
        mountCard(region = createRegion(tileVersion = "v1"), updateCheckResult = updateAvailable)

        composeRule
            .onNodeWithText(resText(R.string.offline_maps_update_now), useUnmergedTree = true)
            .performClick()
        assertEquals("the update replaces downloaded tiles, so it has to be confirmed first", 0, updateNows)
        composeRule.onNodeWithText(resText(R.string.offline_maps_update_title)).assertIsDisplayed()

        confirmButton(R.string.iface_cfg_update).performClick()

        assertEquals(1, updateNows)
        composeRule.onNodeWithText(resText(R.string.offline_maps_update_title)).assertDoesNotExist()
    }

    @Test
    fun aTileVersionThatIsNotADateIsShownAsItIsRatherThanInventedADate() {
        mountCard(region = createRegion(tileVersion = "v1"))

        composeRule
            .onNodeWithText("Map data: v1", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun theCheckForUpdatesButton_requestsACheck() {
        mountCard(region = createRegion(tileVersion = "v1"))

        composeRule
            .onNodeWithText(resText(R.string.about_check_for_updates), useUnmergedTree = true)
            .performClick()

        assertEquals(1, updateChecks)
    }

    private fun openDeleteDialog() {
        composeRule.onNodeWithContentDescription(deleteLabel).performClick()
        composeRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertIsDisplayed()
    }

    private fun confirmButton(labelRes: Int) =
        composeRule.onNodeWithText(resText(labelRes), useUnmergedTree = true)

    private fun mountCard(
        region: OfflineMapRegion = createRegion(),
        isDeleting: Boolean = false,
        updateCheckResult: UpdateCheckResult? = null,
    ) {
        composeRule.setContent {
            MaterialTheme {
                OfflineMapRegionCard(
                    region = region,
                    onDelete = { deletions++ },
                    isDeleting = isDeleting,
                    updateCheckResult = updateCheckResult,
                    onCheckForUpdates = { updateChecks++ },
                    onUpdateNow = { updateNows++ },
                    onToggleDefault = { defaultToggles++ },
                )
            }
        }
    }

    private fun createRegion(
        name: String = "Test Region",
        status: OfflineMapRegion.Status = OfflineMapRegion.Status.COMPLETE,
        tileVersion: String? = null,
        isDefault: Boolean = false,
    ): OfflineMapRegion =
        OfflineMapRegion(
            id = 1L,
            name = name,
            centerLatitude = 37.7749,
            centerLongitude = -122.4194,
            radiusKm = 10,
            minZoom = 5,
            maxZoom = 14,
            status = status,
            mbtilesPath = "/path/to/test.mbtiles",
            tileCount = 500,
            // 15 MB, so the size string is stable for the delete confirmation.
            sizeBytes = 15 * 1024 * 1024L,
            downloadProgress = 1.0f,
            errorMessage = null,
            createdAt = 0L,
            completedAt = 0L,
            source = OfflineMapRegion.Source.HTTP,
            tileVersion = tileVersion,
            isDefault = isDefault,
        )

    /** Vertical centre of a node in root coordinates, enough to say which of two stacked cards it is on. */
    private fun centerY(rect: Rect): Float = (rect.top + rect.bottom) / 2

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private val deleteLabel get() = resText(R.string.delete)

    private val setDefaultLabel get() = resText(R.string.offline_map_set_default)
}
