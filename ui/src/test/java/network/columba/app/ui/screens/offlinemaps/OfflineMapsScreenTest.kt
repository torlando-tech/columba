package network.columba.app.ui.screens.offlinemaps

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.repository.OfflineMapRegion
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.OfflineMapsState
import network.columba.app.viewmodel.UiMessage
import network.columba.app.viewmodel.UpdateCheckResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for `OfflineMapsScreen` and its cards
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * Component half:
 * - EmptyOfflineMapsState display
 * - StorageSummaryCard display
 * - OfflineMapRegionCard for various statuses
 * - StatusChip rendering for all status types
 * - Delete / update dialog interactions and their guarded paths
 *
 * Screen half (issue 115): [OfflineMapsScreen] over its real seam — `viewModel.state` plus the
 * three navigation callbacks. It pins which affordance fires which callback with which argument
 * (the back arrow, the download FAB, per-region delete / star / update-check / update-now routed
 * to *that* region and never to its neighbour), which state suppresses which affordance
 * (`isDeleting` disables every delete action, `isImporting` replaces the top-bar import action with
 * a spinner), and that `state.errorMessage` reaches the user as a snackbar that the screen then
 * consumes with `clearError()`.
 *
 * The ViewModel is a strict `mockk` stubbed only on what this screen calls, so a call the screen
 * has no business making fails the test that made it.
 */
@RunWith(RobolectricTestRunner::class)
// Robolectric's default 320dp-wide host window leaves the second region card below the fold, where
// a tap silently no-ops, and this class pins the screen-level interaction contract. The short-window
// shapes are layer C's contract (`OfflineMapsScreenFontScaleTest` / `…LandscapeTest`).
@Config(
    sdk = [34],
    qualifiers = "w411dp-h891dp",
    application = Application::class,
)
class OfflineMapsScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    /** The Compose test host: the picker request goes to it, and the answer comes back from it. */
    private lateinit var hostActivity: Activity

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    private fun resText(id: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    // ========== EmptyOfflineMapsState Tests ==========

    @Test
    fun emptyState_displaysNoOfflineMapsText() {
        composeTestRule.setContent {
            EmptyOfflineMapsState()
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_empty_title)).assertIsDisplayed()
    }

    @Test
    fun emptyState_displaysInstructions() {
        composeTestRule.setContent {
            EmptyOfflineMapsState()
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_empty_subtitle)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_empty_hint)).assertIsDisplayed()
    }

    // ========== StorageSummaryCard Tests ==========

    @Test
    fun storageSummaryCard_displaysTotalStorage() {
        composeTestRule.setContent {
            StorageSummaryCard(
                totalStorage = "150 MB",
                regionCount = 3,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_total_storage)).assertIsDisplayed()
        composeTestRule.onNodeWithText("150 MB").assertIsDisplayed()
    }

    @Test
    fun storageSummaryCard_displaysRegionCount() {
        composeTestRule.setContent {
            StorageSummaryCard(
                totalStorage = "50 MB",
                regionCount = 5,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_regions)).assertIsDisplayed()
        composeTestRule.onNodeWithText("5").assertIsDisplayed()
    }

    @Test
    fun storageSummaryCard_displaysZeroRegions() {
        composeTestRule.setContent {
            StorageSummaryCard(
                totalStorage = "0 B",
                regionCount = 0,
            )
        }

        composeTestRule.onNodeWithText("0 B").assertIsDisplayed()
        composeTestRule.onNodeWithText("0").assertIsDisplayed()
    }

    @Test
    fun storageSummaryCard_displaysGBStorage() {
        composeTestRule.setContent {
            StorageSummaryCard(
                totalStorage = "1.5 GB",
                regionCount = 10,
            )
        }

        composeTestRule.onNodeWithText("1.5 GB").assertIsDisplayed()
        composeTestRule.onNodeWithText("10").assertIsDisplayed()
    }

    // ========== StatusChip Tests ==========

    @Test
    fun statusChip_displaysPendingText() {
        composeTestRule.setContent {
            StatusChip(status = OfflineMapRegion.Status.PENDING)
        }

        composeTestRule.onNodeWithText(resText(R.string.message_detail_status_pending)).assertIsDisplayed()
    }

    @Test
    fun statusChip_displaysDownloadingText() {
        composeTestRule.setContent {
            StatusChip(status = OfflineMapRegion.Status.DOWNLOADING)
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_status_downloading)).assertIsDisplayed()
    }

    @Test
    fun statusChip_displaysCompleteText() {
        composeTestRule.setContent {
            StatusChip(status = OfflineMapRegion.Status.COMPLETE)
        }

        composeTestRule.onNodeWithText(resText(R.string.flasher_title_complete)).assertIsDisplayed()
    }

    @Test
    fun statusChip_displaysErrorText() {
        composeTestRule.setContent {
            StatusChip(status = OfflineMapRegion.Status.ERROR)
        }

        composeTestRule.onNodeWithText(resText(R.string.iface_error)).assertIsDisplayed()
    }

    // ========== OfflineMapRegionCard Tests ==========

    @Test
    fun regionCard_displaysRegionName() {
        val region = createTestRegion(name = "San Francisco")

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText("San Francisco").assertIsDisplayed()
    }

    @Test
    fun regionCard_displaysSize() {
        val region = createTestRegion(sizeBytes = 50 * 1024 * 1024L) // 50 MB

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText("50 MB").assertIsDisplayed()
    }

    @Test
    fun regionCard_displaysRadiusAndZoom() {
        val region = createTestRegion(radiusKm = 10, minZoom = 5, maxZoom = 14)

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_radius_zoom, 10, 5, 14)).assertIsDisplayed()
    }

    @Test
    fun regionCard_displaysCompleteStatus() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE)

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.flasher_title_complete)).assertIsDisplayed()
    }

    @Test
    fun regionCard_displaysDownloadingStatus() {
        val region =
            createTestRegion(
                status = OfflineMapRegion.Status.DOWNLOADING,
                downloadProgress = 0.5f,
                tileCount = 1000,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_status_downloading)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_download_progress, 50, 1000)).assertIsDisplayed()
    }

    @Test
    fun regionCard_displaysErrorMessage() {
        val region =
            createTestRegion(
                status = OfflineMapRegion.Status.ERROR,
                errorMessage = "Network error occurred",
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.iface_error)).assertIsDisplayed()
        composeTestRule.onNodeWithText("Network error occurred").assertIsDisplayed()
    }

    @Test
    fun regionCard_hasDeleteButton() {
        val region = createTestRegion()

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithContentDescription(resText(R.string.delete)).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription(resText(R.string.delete)).assertIsEnabled()
    }

    @Test
    fun regionCard_deleteButtonDisabledWhileDeleting() {
        val region = createTestRegion()

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = true,
            )
        }

        composeTestRule.onNodeWithContentDescription(resText(R.string.delete)).assertIsNotEnabled()
    }

    @Test
    fun regionCard_showsDeleteDialogOnClick() {
        val region = createTestRegion(name = "Test Region")

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithContentDescription(resText(R.string.delete)).performClick()

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(resText(R.string.offline_maps_delete_confirm, "Test Region", "15 MB"))
            .assertIsDisplayed()
    }

    @Test
    fun regionCard_deleteDialogHasCancelButton() {
        val region = createTestRegion()

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithContentDescription(resText(R.string.delete)).performClick()
        composeTestRule.onNodeWithText(resText(R.string.cancel)).assertIsDisplayed()
    }

    @Test
    fun regionCard_deleteDialogCancelDismisses() {
        val region = createTestRegion()

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithContentDescription(resText(R.string.delete)).performClick()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertIsDisplayed()

        composeTestRule.onNodeWithText(resText(R.string.cancel)).performClick()

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertDoesNotExist()
    }

    @Test
    fun regionCard_deleteDialogConfirmCallsOnDelete() {
        var deleteCalled = false
        val region = createTestRegion()

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = { deleteCalled = true },
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithContentDescription(resText(R.string.delete)).performClick()
        composeTestRule
            .onNodeWithText(resText(R.string.delete), useUnmergedTree = true)
            .performClick()

        assert(deleteCalled) { "onDelete should have been called" }
    }

    @Test
    fun regionCard_displaysCompletedDate() {
        // Dec 31, 2023
        val region =
            createTestRegion(
                status = OfflineMapRegion.Status.COMPLETE,
                completedAt = 1703980800000L,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        // The exact date format depends on locale, just check it contains "Downloaded"
        composeTestRule.onNodeWithText("Downloaded", substring = true).assertIsDisplayed()
    }

    @Test
    fun regionCard_pendingStatusNoCompletedDate() {
        val region =
            createTestRegion(
                status = OfflineMapRegion.Status.PENDING,
                completedAt = null,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.message_detail_status_pending)).assertIsDisplayed()
        composeTestRule.onNodeWithText("Downloaded", substring = true).assertDoesNotExist()
    }

    // ========== Update Check UI Tests ==========

    @Test
    fun regionCard_displaysCheckForUpdatesButton() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = null,
                onCheckForUpdates = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.about_check_for_updates), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun regionCard_noCheckForUpdatesWithoutTileVersion() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = null)

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = null,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.about_check_for_updates), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun regionCard_displaysCheckingState() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")
        val updateResult =
            network.columba.app.viewmodel.UpdateCheckResult(
                regionId = 1L,
                currentVersion = "v1",
                latestVersion = null,
                isChecking = true,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = updateResult,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_checking), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun regionCard_displaysUpdateAvailableState() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")
        val updateResult =
            network.columba.app.viewmodel.UpdateCheckResult(
                regionId = 1L,
                currentVersion = "v1",
                latestVersion = "v2",
                isChecking = false,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = updateResult,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_available), useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_now), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun regionCard_displaysUpToDateState() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")
        val updateResult =
            network.columba.app.viewmodel.UpdateCheckResult(
                regionId = 1L,
                currentVersion = "v1",
                latestVersion = "v1",
                isChecking = false,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = updateResult,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_up_to_date), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun regionCard_checkForUpdatesCallsCallback() {
        var callbackCalled = false
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = null,
                onCheckForUpdates = { callbackCalled = true },
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.about_check_for_updates), useUnmergedTree = true).performClick()

        assert(callbackCalled) { "onCheckForUpdates should have been called" }
    }

    @Test
    fun regionCard_showsUpdateDialogOnUpdateNowClick() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, name = "Test Region", tileVersion = "v1")
        val updateResult =
            network.columba.app.viewmodel.UpdateCheckResult(
                regionId = 1L,
                currentVersion = "v1",
                latestVersion = "v2",
                isChecking = false,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = updateResult,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_now), useUnmergedTree = true).performClick()

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_confirm, "Test Region")).assertIsDisplayed()
    }

    @Test
    fun regionCard_updateDialogCancelDismisses() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")
        val updateResult =
            network.columba.app.viewmodel.UpdateCheckResult(
                regionId = 1L,
                currentVersion = "v1",
                latestVersion = "v2",
                isChecking = false,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = updateResult,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_now), useUnmergedTree = true).performClick()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_title)).assertIsDisplayed()

        composeTestRule.onNodeWithText(resText(R.string.cancel)).performClick()

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_title)).assertDoesNotExist()
    }

    @Test
    fun regionCard_updateDialogConfirmCallsCallback() {
        var callbackCalled = false
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")
        val updateResult =
            network.columba.app.viewmodel.UpdateCheckResult(
                regionId = 1L,
                currentVersion = "v1",
                latestVersion = "v2",
                isChecking = false,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = updateResult,
                onUpdateNow = { callbackCalled = true },
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_now), useUnmergedTree = true).performClick()
        composeTestRule.onNodeWithText(resText(R.string.iface_cfg_update), useUnmergedTree = true).performClick()

        assert(callbackCalled) { "onUpdateNow should have been called" }
    }

    @Test
    fun regionCard_displaysTileVersion() {
        val region =
            createTestRegion(
                status = OfflineMapRegion.Status.COMPLETE,
                tileVersion = "20260107_001001_pt",
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText("Map data: 2026-01-07", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun regionCard_pendingStatusNoCheckForUpdates() {
        val region = createTestRegion(status = OfflineMapRegion.Status.PENDING)

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.about_check_for_updates), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun regionCard_downloadingStatusNoCheckForUpdates() {
        val region =
            createTestRegion(
                status = OfflineMapRegion.Status.DOWNLOADING,
                downloadProgress = 0.5f,
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.about_check_for_updates), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun regionCard_displaysUpdateCheckError() {
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")
        val updateResult =
            network.columba.app.viewmodel.UpdateCheckResult(
                regionId = 1L,
                currentVersion = null,
                latestVersion = null,
                isChecking = false,
                error = network.columba.app.viewmodel.UiMessage.Raw("Could not reach update server"),
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = updateResult,
            )
        }

        composeTestRule.onNodeWithText("Could not reach update server", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.call_history_retry), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun regionCard_retryButtonCallsCheckForUpdates() {
        var callbackCalled = false
        val region = createTestRegion(status = OfflineMapRegion.Status.COMPLETE, tileVersion = "v1")
        val updateResult =
            network.columba.app.viewmodel.UpdateCheckResult(
                regionId = 1L,
                currentVersion = null,
                latestVersion = null,
                isChecking = false,
                error = network.columba.app.viewmodel.UiMessage.Raw("Could not reach update server"),
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
                updateCheckResult = updateResult,
                onCheckForUpdates = { callbackCalled = true },
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.call_history_retry), useUnmergedTree = true).performClick()

        assert(callbackCalled) { "onCheckForUpdates should have been called on retry" }
    }

    @Test
    fun regionCard_errorStatusNoCheckForUpdates() {
        val region =
            createTestRegion(
                status = OfflineMapRegion.Status.ERROR,
                errorMessage = "Test error",
            )

        composeTestRule.setContent {
            OfflineMapRegionCard(
                region = region,
                onDelete = {},
                isDeleting = false,
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.about_check_for_updates), useUnmergedTree = true).assertDoesNotExist()
    }

    // ========== OfflineMapsScreen-level contract (issue 115, layer B) ==========

    @Test
    fun screen_backArrow_click_firesOnNavigateBackOnce() {
        var backClicks = 0
        renderScreen(state = twoRegionState(), onNavigateBack = { backClicks++ })

        composeTestRule.onNodeWithContentDescription(resText(R.string.back)).performClick()

        assertEquals(1, backClicks)
    }

    @Test
    fun screen_downloadFab_click_firesOnNavigateToDownloadOnce() {
        var downloads = 0
        renderScreen(state = twoRegionState(), onNavigateToDownload = { downloads++ })

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_maps_download_new_region_content_description))
            .performClick()

        assertEquals(1, downloads)
    }

    @Test
    fun screen_twoRegions_rendersStorageSummaryAndOneCardEach() {
        renderScreen(state = twoRegionState(totalStorageBytes = 230L * 1024 * 1024L))

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_total_storage)).assertIsDisplayed()
        composeTestRule.onNodeWithText("230 MB").assertIsDisplayed()
        composeTestRule.onNodeWithText(twoRegionState().regions.size.toString()).assertIsDisplayed()
        composeTestRule.onNodeWithText(alphaRegion.name).assertIsDisplayed()
        composeTestRule.onNodeWithText(betaRegion.name).assertIsDisplayed()
        composeTestRule
            .onAllNodesWithContentDescription(resText(R.string.delete))
            .assertCountEquals(2)
    }

    @Test
    fun screen_deleteConfirmOnSecondCard_deletesThatRegionOnly() {
        val recorded = renderScreen(twoRegionState())

        composeTestRule
            .onAllNodesWithContentDescription(resText(R.string.delete))[1]
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.delete), useUnmergedTree = true).performClick()

        assertEquals(listOf(betaRegion), recorded.deletes)
        assertEquals("only the tapped card may be deleted", listOf(betaRegion), recorded.deletes)
        // the row list belongs to the repository: with `state` pinned the deleted card must still
        // render, so the screen cannot be quietly dropping rows itself
        composeTestRule.onNodeWithText(betaRegion.name).assertIsDisplayed()
    }

    @Test
    fun screen_isDeleting_everyDeleteActionDisabledAndNothingDeleted() {
        val recorded = renderScreen(twoRegionState().copy(isDeleting = true))

        val deleteActions = composeTestRule.onAllNodesWithContentDescription(resText(R.string.delete))
        deleteActions[0].assertIsNotEnabled()
        deleteActions[1].assertIsNotEnabled()
        deleteActions[1].performClick()

        assertEquals(0, recorded.deletes.size)
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_delete_title)).assertDoesNotExist()
    }

    @Test
    fun screen_starOnNonDefaultRegion_setsThatRegionDefault() {
        val recorded = renderScreen(twoRegionState())

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_map_set_default))
            .performClick()

        assertEquals(listOf(betaRegion.id), recorded.setDefault)
        assertEquals(0, recorded.clearDefault)
        // the star is state-driven: with the pinned flow it must not repaint itself filled
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_map_set_default))
            .assertIsDisplayed()
    }

    @Test
    fun screen_starOnDefaultRegion_clearsDefaultRegion() {
        val recorded = renderScreen(twoRegionState())

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_map_remove_default))
            .performClick()

        assertEquals(1, recorded.clearDefault)
        assertEquals(0, recorded.setDefault.size)
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_map_remove_default))
            .assertIsDisplayed()
    }

    @Test
    fun screen_checkForUpdatesOnSecondCard_firesForThatRegionOnly() {
        val recorded = renderScreen(twoRegionState())

        composeTestRule
            .onAllNodesWithText(resText(R.string.about_check_for_updates))[1]
            .performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf(betaRegion), recorded.updates)
        assertEquals("only the tapped card may be checked", listOf(betaRegion), recorded.updates)
        // no optimistic "Checking…": the update block is a function of state, which the pinned
        // flow has not republished, so both cards still offer the plain action
        val checkActions =
            composeTestRule.onAllNodesWithText(resText(R.string.about_check_for_updates))
        checkActions[0].assertIsDisplayed()
        checkActions[1].assertIsDisplayed()
    }

    @Test
    fun screen_updateNowConfirm_navigatesToThatRegionId() {
        val updateForBeta =
            UpdateCheckResult(
                regionId = betaRegion.id,
                currentVersion = betaRegion.tileVersion,
                latestVersion = "20260107_001002_pt",
                isChecking = false,
            )
        val navigated = mutableListOf<Long>()
        renderScreen(
            state = twoRegionState().copy(updateCheckResults = mapOf(betaRegion.id to updateForBeta)),
            onNavigateToUpdate = { navigated.add(it) },
        )

        composeTestRule
            .onNodeWithText(resText(R.string.offline_maps_update_now), substring = false)
            .performClick()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_title)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(resText(R.string.iface_cfg_update), useUnmergedTree = true)
            .performClick()

        assertEquals(listOf(betaRegion.id), navigated)
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_update_title)).assertDoesNotExist()
    }

    @Test
    fun screen_isImporting_topBarImportActionReplacedAndDisabled() {
        renderScreen(twoRegionState().copy(isImporting = true))

        // the icon (and its label) is swapped for the spinner, so the action carries no description
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_maps_import_content_description))
            .assertDoesNotExist()
        // …and the control that replaced it is the one disabled control on the screen, sitting in
        // the top bar above the first content row
        val disabled =
            composeTestRule.onAllNodes(
                SemanticsMatcher("publishes Disabled") { it.config.contains(SemanticsProperties.Disabled) },
            )
        disabled.assertCountEquals(1)
        val actionBottom = disabled[0].getUnclippedBoundsInRoot().bottom
        val firstContentTop =
            composeTestRule
                .onNodeWithText(resText(R.string.offline_maps_total_storage))
                .getUnclippedBoundsInRoot()
                .top
        assertTrue(
            "the disabled control sits at bottom=$actionBottom while the first content row starts at " +
                "top=$firstContentTop; the import action in the top bar is the control that must be " +
                "inert while an import runs",
            actionBottom <= firstContentTop,
        )
    }

    @Test
    fun screen_notImporting_importActionEnabledWithItsIcon() {
        renderScreen(twoRegionState())

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_maps_import_content_description))
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun screen_importAction_launchesTheDocumentPickerAndImportsThePickedUri() {
        val recorded = renderScreen(twoRegionState())
        val picked = Uri.parse("content://downloads/public_downloads/42")

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_maps_import_content_description))
            .performClick()
        composeTestRule.waitForIdle()

        val request = shadowOf(hostActivity).peekNextStartedActivityForResult()
        assertNotNull("the enabled import action must hand a picker request to the host", request)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, request!!.intent.action)
        assertArrayEquals(
            arrayOf("application/octet-stream", "*/*"),
            request.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES),
        )

        shadowOf(hostActivity)
            .callOnActivityResult(request.requestCode, Activity.RESULT_OK, Intent().setData(picked))
        composeTestRule.waitForIdle()

        // the uri the picker answered with is the uri handed to the import, not some other one
        assertEquals(listOf(picked), recorded.imports)
    }

    @Test
    fun screen_importCancelled_launchesThePickerButImportsNothing() {
        val recorded = renderScreen(twoRegionState())

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_maps_import_content_description))
            .performClick()
        composeTestRule.waitForIdle()

        val request = shadowOf(hostActivity).peekNextStartedActivityForResult()
        assertNotNull(request)
        shadowOf(hostActivity)
            .callOnActivityResult(request!!.requestCode, Activity.RESULT_CANCELED, null)
        composeTestRule.waitForIdle()

        assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.intent.action)
        assertEquals(0, recorded.imports.size)
    }

    @Test
    fun screen_loadingState_rendersNeitherEmptyStateNorStorageSummary() {
        renderScreen(OfflineMapsState(regions = emptyList(), totalStorageBytes = 0L, isLoading = true))

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_empty_title)).assertDoesNotExist()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_total_storage)).assertDoesNotExist()
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_maps_download_new_region_content_description))
            .assertIsDisplayed()
    }

    @Test
    fun screen_emptyState_showsEmptyCopyAndKeepsDownloadFab() {
        renderScreen(OfflineMapsState(regions = emptyList(), isLoading = false))

        composeTestRule.onNodeWithText(resText(R.string.offline_maps_empty_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_maps_empty_hint)).assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_maps_download_new_region_content_description))
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun screen_errorMessage_shownInSnackbarThenClearedFromViewModel() {
        val error = UiMessage.Raw("The tile cache is out of disk space")
        // The snackbar's auto-dismiss is a `delay`; with the clock advancing the message would be
        // gone before it could be asserted, so the frame clock is pumped by hand (plan §2.1 note 5).
        composeTestRule.mainClock.autoAdvance = false
        val recorded = renderScreen(twoRegionState().copy(errorMessage = error), settle = false)
        repeat(5) { composeTestRule.mainClock.advanceTimeByFrame() }

        composeTestRule.onNodeWithText(error.text).assertExists()
        assertEquals(0, recorded.clearError)

        // past the Short (4s) auto-dismiss the screen must consume the message, or the next
        // recomposition would re-show a stale error
        composeTestRule.mainClock.advanceTimeBy(4_500L)
        repeat(5) { composeTestRule.mainClock.advanceTimeByFrame() }

        assertEquals(1, recorded.clearError)
        composeTestRule.onNodeWithText(error.text).assertDoesNotExist()
    }

    private val alphaRegion: OfflineMapRegion =
        createTestRegion(
            id = 1L,
            name = "Cascade Range",
            tileVersion = "20251103_000000_pt",
            isDefault = true,
            completedAt = null,
        )

    private val betaRegion: OfflineMapRegion =
        createTestRegion(
            id = 2L,
            name = "Deschutes Basin",
            tileVersion = "20260107_001001_pt",
            isDefault = false,
            completedAt = null,
        )

    private fun twoRegionState(totalStorageBytes: Long = 230L * 1024 * 1024L): OfflineMapsState =
        OfflineMapsState(
            regions = listOf(alphaRegion, betaRegion),
            totalStorageBytes = totalStorageBytes,
            isLoading = false,
        )

    private fun renderScreen(
        state: OfflineMapsState,
        onNavigateBack: () -> Unit = {},
        onNavigateToDownload: () -> Unit = {},
        onNavigateToUpdate: (Long) -> Unit = {},
        settle: Boolean = true,
    ): RecordedOfflineMapsActions {
        val recorded = RecordedOfflineMapsActions()
        composeTestRule.setContent {
            hostActivity = LocalContext.current as Activity
            MaterialTheme {
                OfflineMapsScreen(
                    onNavigateBack = onNavigateBack,
                    onNavigateToDownload = onNavigateToDownload,
                    onNavigateToUpdate = onNavigateToUpdate,
                    state = state,
                    onImportMbtilesFile = { recorded.imports += it },
                    onClearError = { recorded.clearError++ },
                    onClearImportSuccess = { recorded.clearImportSuccess++ },
                    onDeleteRegion = { recorded.deletes += it },
                    onCheckForUpdates = { recorded.updates += it },
                    onSetDefaultRegion = { recorded.setDefault.add(it) },
                    onClearDefaultRegion = { recorded.clearDefault++ },
                )
            }
        }
        if (settle) {
            composeTestRule.waitForIdle()
        }
        return recorded
    }

    /** Hoisted-seam action recorder (commit 1): the screen now takes callbacks, not a ViewModel. */
    class RecordedOfflineMapsActions {
        val deletes = mutableListOf<OfflineMapRegion>()
        val updates = mutableListOf<OfflineMapRegion>()
        val imports = mutableListOf<android.net.Uri>()
        val setDefault = mutableListOf<Long>()
        var clearDefault = 0
        var clearError = 0
        var clearImportSuccess = 0
    }

    // ========== Helper Functions ==========

    @Suppress("LongParameterList")
    private fun createTestRegion(
        id: Long = 1L,
        name: String = "Test Region",
        status: OfflineMapRegion.Status = OfflineMapRegion.Status.COMPLETE,
        // 15 MB
        sizeBytes: Long = 15 * 1024 * 1024L,
        radiusKm: Int = 10,
        minZoom: Int = 5,
        maxZoom: Int = 14,
        downloadProgress: Float = 1.0f,
        tileCount: Int = 500,
        errorMessage: String? = null,
        completedAt: Long? = System.currentTimeMillis(),
        tileVersion: String? = null,
        isDefault: Boolean = false,
    ): OfflineMapRegion =
        OfflineMapRegion(
            id = id,
            name = name,
            centerLatitude = 37.7749,
            centerLongitude = -122.4194,
            radiusKm = radiusKm,
            minZoom = minZoom,
            maxZoom = maxZoom,
            status = status,
            mbtilesPath = "/path/to/test.mbtiles",
            tileCount = tileCount,
            sizeBytes = sizeBytes,
            downloadProgress = downloadProgress,
            errorMessage = errorMessage,
            createdAt = System.currentTimeMillis(),
            completedAt = completedAt,
            source = OfflineMapRegion.Source.HTTP,
            tileVersion = tileVersion,
            isDefault = isDefault,
        )
}
