package network.columba.app.ui.screens

import android.app.Application
import network.columba.app.viewmodel.MapUiState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [MapScreen] (issue 181, closed via the
 * map-host seam): in a 640x320dp window the vertical budget roughly halves, so the
 * layers top-bar button and the three bottom-anchored map actions (the only route
 * to sharing and re-centering the map) must all still intersect the visible window.
 * The inert map host keeps MapLibre's absent native runtime out of the JVM while
 * the real screen lays out around it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class MapScreenLandscapeTest : MapScreenHarnessFixture() {
    @Test
    fun shortLandscape_keepsMapPrimaryActionsReachable() {
        renderMapScreen(
            MapUiState(isLoading = false, hasLocationPermission = true),
            permissionCardDismissed = true,
        )

        assertPrimaryActionsReachable()
    }
}
