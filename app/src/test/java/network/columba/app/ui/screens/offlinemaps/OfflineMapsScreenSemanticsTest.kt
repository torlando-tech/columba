package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.repository.OfflineMapRegion
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.OfflineMapsState
import network.columba.app.viewmodel.OfflineMapsViewModel
import network.columba.app.viewmodel.UpdateCheckResult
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
 * Layer A for [OfflineMapsScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility tree of the real
 * management screen over its one seam — `viewModel.state`, plus the two navigation callbacks —
 * for every state the screen can be put in: populated, empty, loading, importing, and the two
 * confirmation dialogs a region card raises inside its own window.
 *
 * The screen renders nothing but `state.regions`, the storage total derived in
 * `OfflineMapsState.getTotalStorageString()`, `state.isImporting` (which swaps the top-bar import
 * icon for a spinner) and `state.updateCheckResults` (which picks one of five per-region update
 * branches). Each golden therefore pins one value of those, and nothing else: the ViewModel is a
 * strict `mockk` whose only stubbed member is `state`, so no production logic of the ViewModel is
 * involved and a screen that started reading some other input would fail here.
 *
 * Every region with a `tileVersion` renders its map-data date from the version string
 * (`OfflineMapsScreen.kt:406-418`); the `Downloaded <date>` fallback is rendered by
 * `SimpleDateFormat(…, Locale.getDefault())`, which is host-locale dependent, so the fixtures keep
 * `completedAt` unset wherever the version path is not taken. A golden that captured a locale
 * string would drift on the next runner.
 *
 * Trees come from [snapshotAllWindows] because both confirmations are separate compose windows: a
 * single-root interaction cannot see their titles, bodies or buttons, and those labels are exactly
 * what a `:ui` extraction could silently change. The dialogs are opened through
 * `performSemanticsAction(OnClick)` rather than a click, because the recorded tree is captured in a
 * 1600dp-tall frame (see [GOLDEN_WINDOW_HEIGHT_DP]) whose lower cards lie outside the host
 * viewport, where touch injection does not reach
 * (`.scratch/ui-extraction-harness/findings/robolectric-verticalscroll-scroll-execution.md`).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting — and omit
 * the flag entirely for the compare run that certifies them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfflineMapsScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun populatedRegionList_matchesSemanticsSnapshot() {
        renderScreen(POPULATED)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.map_offline_maps),
            resText(R.string.offline_maps_total_storage),
            POPULATED.getTotalStorageString(),
            resText(R.string.offline_maps_regions),
            POPULATED.regions.size.toString(),
            COMPLETE_REGION.name,
            // the default badge, the version-derived map-data line and the update branch
            resText(R.string.rnode_wizard_default),
            "Map data: 2025-11-03",
            resText(R.string.offline_maps_update_available),
            resText(R.string.offline_maps_update_now),
            resText(R.string.offline_map_remove_default),
            DOWNLOADING_REGION.name,
            resText(R.string.offline_maps_status_downloading),
            resText(R.string.offline_maps_download_progress, 40, DOWNLOADING_REGION.tileCount),
            ERROR_REGION.name,
            resText(R.string.iface_error),
            ERROR_MESSAGE,
            resText(R.string.offline_maps_radius_zoom, COMPLETE_REGION.radiusKm, COMPLETE_REGION.minZoom, COMPLETE_REGION.maxZoom),
            resText(R.string.offline_maps_import_content_description),
            resText(R.string.offline_maps_download_new_region_content_description),
            resText(R.string.delete),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.offline_maps_empty_title),
            resText(R.string.offline_maps_checking),
            resText(R.string.offline_maps_up_to_date),
            resText(R.string.offline_map_set_default),
            "Downloaded",
        )
        assertSnapshot(
            "OfflineMapsScreen-populated",
            "three regions (default+update-available, downloading at 40%, failed) under a 350 MB storage summary",
            tree,
        )
    }

    @Test
    fun noRegions_matchesSemanticsSnapshot() {
        renderScreen(EMPTY)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.map_offline_maps),
            resText(R.string.offline_maps_empty_title),
            resText(R.string.offline_maps_empty_subtitle),
            resText(R.string.offline_maps_empty_hint),
            resText(R.string.offline_maps_download_new_region_content_description),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.offline_maps_total_storage),
            COMPLETE_REGION.name,
            resText(R.string.delete),
        )
        assertSnapshot(
            "OfflineMapsScreen-empty",
            "no regions: empty-state title, subtitle and hint, chrome still present",
            tree,
        )
    }

    @Test
    fun firstLoad_matchesSemanticsSnapshot() {
        renderScreen(LOADING)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.map_offline_maps),
            resText(R.string.offline_maps_download_new_region_content_description),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.offline_maps_empty_title),
            resText(R.string.offline_maps_total_storage),
            COMPLETE_REGION.name,
        )
        assertSnapshot(
            "OfflineMapsScreen-loading",
            "isLoading: body replaced by the spinner, no empty state and no storage summary",
            tree,
        )
    }

    @Test
    fun importInProgress_matchesSemanticsSnapshot() {
        renderScreen(IMPORTING)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            COMPLETE_REGION.name,
            resText(R.string.offline_maps_download_new_region_content_description),
        )
        // the top-bar action is replaced by its own spinner while the copy runs
        assertTreeLacksContent(
            tree,
            resText(R.string.offline_maps_import_content_description),
        )
        assertSnapshot(
            "OfflineMapsScreen-importing",
            "isImporting: the import action shows a 24dp spinner instead of its icon, list still rendered",
            tree,
        )
    }

    @Test
    fun deleteConfirmation_matchesSemanticsSnapshot() {
        renderScreen(POPULATED)

        composeRule
            .onAllNodesWithContentDescription(resText(R.string.delete))[0]
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_maps_delete_title),
            resText(R.string.offline_maps_delete_confirm, COMPLETE_REGION.name, COMPLETE_REGION.getSizeString()),
            resText(R.string.cancel),
        )
        assertTreeLacksContent(tree, resText(R.string.offline_maps_update_title))
        assertSnapshot(
            "OfflineMapsScreen-deleteConfirmDialog",
            "delete confirmation for the first card: region name and size in the body, Delete and Cancel",
            tree,
        )
    }

    @Test
    fun updateConfirmation_matchesSemanticsSnapshot() {
        renderScreen(POPULATED)

        composeRule
            .onNodeWithText(resText(R.string.offline_maps_update_now), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_maps_update_title),
            resText(R.string.offline_maps_update_confirm, COMPLETE_REGION.name),
            resText(R.string.iface_cfg_update),
            resText(R.string.cancel),
        )
        assertTreeLacksContent(tree, resText(R.string.offline_maps_delete_title))
        assertSnapshot(
            "OfflineMapsScreen-updateConfirmDialog",
            "update confirmation opened from the update-available branch: names the region, Update and Cancel",
            tree,
        )
    }

    private fun renderScreen(state: OfflineMapsState) {
        val viewModel = mockk<OfflineMapsViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    OfflineMapsScreen(
                        onNavigateBack = {},
                        onNavigateToDownload = {},
                        onNavigateToUpdate = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the
     * [expected] strings this state is supposed to expose, not just an empty scaffold.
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

    /** The negative half: a state that must not leak another branch's copy into the tree. */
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
        assertTrue(
            "Semantics snapshot '${file.path}' is empty — an existing zero-byte file makes a " +
                "record-if-missing run compare against nothing; delete it and re-record.",
            file.length() > 0L,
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
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    companion object {
        private const val ERROR_MESSAGE = "Tile server timeout"

        /**
         * Tall enough that the whole list composes, so a golden is not just the viewport prefix
         * (plan §2.1 note 4); the width is the helper's 640dp, which no assertion here depends on.
         */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        private val BASE_REGION: OfflineMapRegion =
            OfflineMapRegion(
                id = 1L,
                name = "Cascade Range",
                centerLatitude = 44.0547,
                centerLongitude = -121.4589,
                radiusKm = 25,
                minZoom = 5,
                maxZoom = 13,
                status = OfflineMapRegion.Status.COMPLETE,
                mbtilesPath = null,
                tileCount = 4210,
                // 150 MB
                sizeBytes = 150L * 1024 * 1024L,
                downloadProgress = 1f,
                errorMessage = null,
                createdAt = 1730000000000L,
                completedAt = null,
                source = OfflineMapRegion.Source.HTTP,
                tileVersion = "20251103_000000_pt",
                maplibreRegionId = 11L,
                localStylePath = null,
                isDefault = true,
            )

        val COMPLETE_REGION: OfflineMapRegion = BASE_REGION

        val DOWNLOADING_REGION: OfflineMapRegion =
            BASE_REGION.copy(
                id = 2L,
                name = "Deschutes Basin",
                status = OfflineMapRegion.Status.DOWNLOADING,
                // 80 MB
                sizeBytes = 80L * 1024 * 1024L,
                downloadProgress = 0.4f,
                tileCount = 812,
                tileVersion = null,
                maplibreRegionId = 22L,
                isDefault = false,
            )

        val ERROR_REGION: OfflineMapRegion =
            BASE_REGION.copy(
                id = 3L,
                name = "Goose Lake Plain",
                status = OfflineMapRegion.Status.ERROR,
                // 120 MB
                sizeBytes = 120L * 1024 * 1024L,
                errorMessage = ERROR_MESSAGE,
                tileVersion = null,
                maplibreRegionId = 33L,
                isDefault = false,
            )

        val POPULATED: OfflineMapsState =
            OfflineMapsState(
                regions = listOf(COMPLETE_REGION, DOWNLOADING_REGION, ERROR_REGION),
                // 350 MB
                totalStorageBytes = 350L * 1024 * 1024L,
                isLoading = false,
                isDeleting = false,
                isImporting = false,
                importSuccessMessage = null,
                errorMessage = null,
                updateCheckResults =
                    mapOf(
                        COMPLETE_REGION.id to
                            UpdateCheckResult(
                                regionId = COMPLETE_REGION.id,
                                currentVersion = COMPLETE_REGION.tileVersion,
                                latestVersion = "20260107_001001_pt",
                                isChecking = false,
                            ),
                    ),
                latestTileVersion = null,
            )

        val EMPTY: OfflineMapsState = POPULATED.copy(regions = emptyList())

        val LOADING: OfflineMapsState =
            OfflineMapsState(
                regions = emptyList(),
                totalStorageBytes = 0L,
                isLoading = true,
            )

        val IMPORTING: OfflineMapsState = POPULATED.copy(isImporting = true)
    }
}
