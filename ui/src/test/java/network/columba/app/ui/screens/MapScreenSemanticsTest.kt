package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.ui.R
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.MapUiState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer A for [MapScreen] (issue 082, closed via the map-host seam): records the
 * accessibility tree of the real screen over an inert map host. Two states:
 * the first run without location permission (permission rationale sheet + hint
 * card over the FAB stack) and the permission-granted map surface.
 *
 * The map host itself contributes no semantics (inert [android.widget.FrameLayout]);
 * the goldens pin everything the screen layers above the map.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MapScreenSemanticsTest : MapScreenHarnessFixture() {
    @Test
    fun firstRunWithoutPermission_recordsHintCardSheetAndFabs() {
        renderMapScreen(MapUiState(isLoading = false))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "MapScreen-firstRunNoPermission",
            state = "MapScreen first run, location permission not granted: permission " +
                "rationale sheet, 'Location permission required' hint card with dismiss, " +
                "map layers top-bar button, offline-maps + my-location FABs and the " +
                "Share Location action over the (inert) map host",
            tree = tree,
        )
        composeRule.onNodeWithText(resText(R.string.map_location_permission_required)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(resText(R.string.map_layers)).assertIsDisplayed()
        // The ExtendedFAB label lives in an unmerged node under the open sheet's
        // overlay window; assert presence rather than display.
        composeRule.onNodeWithText(resText(R.string.map_share_location), useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun permissionGranted_recordsUnobstructedMapSurface() {
        renderMapScreen(MapUiState(isLoading = false, hasLocationPermission = true))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "MapScreen-permissionGranted",
            state = "MapScreen with location permission granted: no rationale sheet and " +
                "no hint card; map layers top-bar button, offline-maps + my-location " +
                "FABs and Share Location over the (inert) map host",
            tree = tree,
        )
        composeRule.onNodeWithText(resText(R.string.map_location_permission_required)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(resText(R.string.map_layers)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(resText(R.string.map_my_location)).assertIsDisplayed()
    }
}
