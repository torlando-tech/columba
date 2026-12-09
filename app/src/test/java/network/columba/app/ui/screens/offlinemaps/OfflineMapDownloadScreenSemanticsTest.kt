package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.AddressSearchResult
import network.columba.app.viewmodel.DownloadProgress
import network.columba.app.viewmodel.DownloadWizardStep
import network.columba.app.viewmodel.OfflineMapDownloadState
import network.columba.app.viewmodel.OfflineMapDownloadViewModel
import network.columba.app.viewmodel.RadiusOption
import network.columba.app.viewmodel.UiMessage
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
 * Layer A for [OfflineMapDownloadScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility tree of the real wizard
 * over the one seam the screen actually has — its ViewModel's [OfflineMapDownloadState] — for every
 * step the wizard can be in, plus the two windows it layers on top of a step (the cancel-download
 * confirmation and the location permission sheet).
 *
 * The state object is the production data class; the ViewModel is the seam the screen declares
 * (`viewModel: OfflineMapDownloadViewModel = hiltViewModel()`), so a strict mock supplies state and
 * nothing else is faked. Every golden therefore pins the step switch, the top-bar title and back
 * action, the HTTP-disabled banner's two placements, the address-result list, the summary rows and
 * the progress readout as the screen itself renders them.
 *
 * Trees come from [snapshotAllWindows] because the confirmation dialog and the permission sheet are
 * separate compose windows: a single-root interaction cannot see their titles, bodies or buttons,
 * and those labels are exactly what a `:ui` extraction could silently change.
 *
 * The dialog and the sheet are opened through the `OnClick` semantics action rather than a touch
 * injection: the golden window is tall (see [GOLDEN_WINDOW_HEIGHT_DP]) so that the scrolling step
 * columns compose their whole body, and injected touches only reach nodes inside the host viewport
 * (`.scratch/ui-extraction-harness/findings/robolectric-verticalscroll-scroll-execution.md`).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting. Compare runs
 * must omit the flag entirely (`app/build.gradle.kts` gates on `findProperty != null`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfflineMapDownloadScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun locationStepWithoutLocation_matchesSemanticsSnapshot() {
        render(OfflineMapDownloadState())

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_download_step_location),
            resText(R.string.offline_map_download_cd_back),
            resText(R.string.offline_map_download_location_subtitle),
            resText(R.string.offline_map_download_use_current_location),
            resText(R.string.offline_map_download_latitude),
            resText(R.string.offline_map_download_longitude),
            resText(R.string.offline_map_download_geohash_label),
            // Material 3 composes a field's placeholder only while the field has focus, so this
            // unfocused tree carries the geohash label and its helper text but not `e.g., dqcjq`.
            resText(R.string.offline_map_download_geohash_helper),
            resText(R.string.offline_map_download_search_label),
            resText(R.string.offline_map_download_next),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.offline_map_download_http_required_title),
            resText(R.string.offline_map_download_location_set, FORMAT_LAT, FORMAT_LON),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-locationStep",
            "step 1, no location yet, HTTP on and the geocoder up: coordinate, geohash and address entry, Next disabled",
            tree,
        )
    }

    @Test
    fun locationStepHttpDisabled_matchesSemanticsSnapshot() {
        render(OfflineMapDownloadState(httpEnabled = false))

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_download_http_required_title),
            resText(R.string.offline_map_download_http_required_body),
            resText(R.string.offline_map_download_enable),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-locationStepHttpDisabled",
            "step 1 with the HTTP map source disabled: the warning banner and its Enable action head the column",
            tree,
        )
    }

    @Test
    fun locationStepWithResultsAndSelectedLocation_matchesSemanticsSnapshot() {
        render(
            OfflineMapDownloadState(
                centerLatitude = CENTER_LAT,
                centerLongitude = CENTER_LON,
                addressQuery = ADDRESS_QUERY,
                addressSearchResults = SEARCH_RESULTS,
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_download_search_label),
            resText(R.string.offline_map_download_search_cd),
            FIRST_RESULT.displayName.resolveText(),
            SECOND_RESULT.displayName.resolveText(),
            resText(R.string.offline_map_download_location_set, FORMAT_LAT, FORMAT_LON),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-locationStepLocationSetWithResults",
            "step 1 with a geocoder query answered and a result already applied: result list plus the location-set card",
            tree,
        )
    }

    @Test
    fun radiusStep_matchesSemanticsSnapshot() {
        render(radiusState())

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_download_step_area),
            resText(R.string.offline_map_download_area_size_title),
            resText(R.string.offline_map_download_zoom_range_title),
            resText(R.string.offline_map_download_min_zoom, MIN_ZOOM),
            resText(R.string.offline_map_download_max_zoom, MAX_ZOOM),
            resText(R.string.offline_map_download_estimated_download_title),
            resPlural(R.plurals.offline_map_download_tiles, TILE_COUNT.toInt(), TILE_COUNT),
            "~" + ESTIMATED_SIZE,
            resText(R.string.offline_map_download_back),
            resText(R.string.offline_map_download_next),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-radiusStep",
            "step 2 with LARGE selected and zooms pinned off the defaults: five radius radios, two zoom sliders, estimate card",
            tree,
        )
    }

    @Test
    fun confirmStep_matchesSemanticsSnapshot() {
        render(confirmState())

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_download_step_confirm),
            resText(R.string.offline_map_download_name_title),
            resText(R.string.offline_map_download_region_name_label),
            REGION_NAME,
            resText(R.string.offline_map_download_summary_title),
            resText(R.string.offline_map_download_summary_location),
            resText(R.string.offline_map_download_summary_radius),
            resText(R.string.offline_map_download_summary_zoom_range),
            resText(R.string.offline_map_download_summary_tiles),
            resText(R.string.offline_map_download_summary_estimated_size),
            SUMMARY_COORDINATES,
            "~$ESTIMATED_SIZE",
            "$MIN_ZOOM - $MAX_ZOOM",
            "$TILE_COUNT",
            resText(R.string.offline_map_download_download_button),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-confirmStep",
            "step 3 with a name typed and HTTP on: name field, five summary rows, notice, enabled Download",
            tree,
        )
    }

    @Test
    fun downloadingStep_matchesSemanticsSnapshot() {
        render(downloadingState())

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_download_step_downloading),
            resText(R.string.offline_map_download_cd_cancel),
            resText(R.string.offline_map_download_status_downloading),
            "42%",
            resText(R.string.offline_map_download_resources_progress, COMPLETED_RESOURCES, REQUIRED_RESOURCES),
            resText(R.string.offline_map_download_cancel),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.offline_map_download_status_complete),
            resText(R.string.offline_map_download_status_error),
            resText(R.string.offline_map_download_preparing_download),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-downloadingStep",
            "step 4 mid-download at 42% (84 of 200 resources): status line, bar, percent, counter, Cancel",
            tree,
        )
    }

    @Test
    fun downloadingStepComplete_matchesSemanticsSnapshot() {
        render(
            OfflineMapDownloadState(
                step = DownloadWizardStep.DOWNLOADING,
                downloadProgress =
                    DownloadProgress(
                        progress = 1f,
                        completedResources = REQUIRED_RESOURCES,
                        requiredResources = REQUIRED_RESOURCES,
                        isComplete = true,
                    ),
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_download_status_complete),
            "100%",
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.offline_map_download_status_preparing),
            resText(R.string.offline_map_download_status_downloading),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-downloadingStepComplete",
            "step 4 finished: complete status at 100% with the Cancel action gone",
            tree,
        )
    }

    @Test
    fun cancelDownloadConfirmation_matchesSemanticsSnapshot() {
        render(downloadingState())

        composeRule
            .onNodeWithContentDescription(resText(R.string.offline_map_download_cd_cancel))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_download_cancel_dialog_title),
            resText(R.string.offline_map_download_cancel_dialog_message),
            resText(R.string.offline_map_download_cancel_dialog_confirm),
            resText(R.string.offline_map_download_cancel_dialog_continue),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-cancelDialog",
            "step 4 with the cancel action tapped: the confirmation dialog window over the download screen",
            tree,
        )
    }

    @Test
    fun locationPermissionSheet_matchesSemanticsSnapshot() {
        render(OfflineMapDownloadState(httpEnabled = false))

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_use_current_location), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.offline_map_location_title),
            resText(R.string.offline_map_location_rationale),
            resText(R.string.loc_perm_not_now),
        )
        assertSnapshot(
            "OfflineMapDownloadScreen-permissionSheet",
            "step 1 after tapping Use current location: the prominent-disclosure sheet with the download's own action label",
            tree,
        )
    }

    private fun render(state: OfflineMapDownloadState) {
        val viewModel = mockk<OfflineMapDownloadViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    OfflineMapDownloadScreen(
                        onNavigateBack = {},
                        onDownloadComplete = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun radiusState() =
        OfflineMapDownloadState(
            step = DownloadWizardStep.RADIUS,
            centerLatitude = CENTER_LAT,
            centerLongitude = CENTER_LON,
            radiusOption = RadiusOption.LARGE,
            minZoom = MIN_ZOOM,
            maxZoom = MAX_ZOOM,
            estimatedTileCount = TILE_COUNT,
            estimatedSizeBytes = ESTIMATED_SIZE_BYTES,
        )

    private fun confirmState() =
        radiusState().copy(
            step = DownloadWizardStep.CONFIRM,
            name = REGION_NAME,
        )

    private fun UiMessage.resolveText(): String = resolve(ApplicationProvider.getApplicationContext<Application>())

    private fun downloadingState() =
        OfflineMapDownloadState(
            step = DownloadWizardStep.DOWNLOADING,
            downloadProgress =
                DownloadProgress(
                    progress = PROGRESS,
                    completedResources = COMPLETED_RESOURCES,
                    requiredResources = REQUIRED_RESOURCES,
                ),
        )

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    private fun resPlural(
        id: Int,
        quantity: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources
            .getQuantityString(id, quantity, *args)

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
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    companion object {
        /** Tall enough that the whole step column composes, so a golden is not a viewport prefix. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        private const val CENTER_LAT = 45.5122
        private const val CENTER_LON = -122.6587

        /** `%.4f` of the center above, as the location-set card and the summary row format it. */
        private const val FORMAT_LAT = "45.5122"
        private const val FORMAT_LON = "-122.6587"
        private const val SUMMARY_COORDINATES = "$FORMAT_LAT, $FORMAT_LON"

        private const val ADDRESS_QUERY = "Portland"
        private const val REGION_NAME = "Portland Metro"

        private val FIRST_RESULT =
            AddressSearchResult(
                displayName = UiMessage.Raw("Portland, Oregon, United States"),
                latitude = CENTER_LAT,
                longitude = CENTER_LON,
            )
        private val SECOND_RESULT =
            AddressSearchResult(
                displayName = UiMessage.Raw("Portland, Victoria, Australia"),
                latitude = -38.3247,
                longitude = 141.6228,
            )
        private val SEARCH_RESULTS = listOf(FIRST_RESULT, SECOND_RESULT)

        private const val MIN_ZOOM = 1
        private const val MAX_ZOOM = 12
        private const val TILE_COUNT = 4321L
        private const val ESTIMATED_SIZE_BYTES = 25_000_000L
        private val ESTIMATED_SIZE = OfflineMapDownloadState(estimatedSizeBytes = ESTIMATED_SIZE_BYTES).getEstimatedSizeString()

        private const val PROGRESS = 0.42f
        private const val COMPLETED_RESOURCES = 84L
        private const val REQUIRED_RESOURCES = 200L
    }
}
