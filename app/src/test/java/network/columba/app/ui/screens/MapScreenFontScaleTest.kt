package network.columba.app.ui.screens

import android.app.Application
import network.columba.app.test.WithFontScale
import network.columba.app.viewmodel.MapUiState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [MapScreen] (issue 181, closed via the map-host
 * seam): at 2x font in a phone-sized window the layers top-bar button and the three
 * bottom-anchored map actions must all sit inside the harness window — the FAB
 * stack is the only route to sharing and re-centering the map. `@GraphicsMode(NATIVE)`
 * gives real text measurement, so the 2x font actually changes layout (see
 * `ComposeUiHarnessSelfTest`). The inert map host keeps MapLibre's absent native
 * runtime out of the JVM while the real screen lays out around it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h947dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapScreenFontScaleTest : MapScreenHarnessFixture() {
    @Test
    fun largeFont_keepsMapPrimaryActionsReachable() {
        // 411x891dp window (a Pixel-class phone's frame) inside a `h947dp` qualifier —
        // Robolectric's fake system bars leave the viewport ~56dp shorter than the
        // qualifier states, so 947 is what makes the 891dp window real; the fixture
        // certifies the frame with assertHarnessWindowFitsViewport before any
        // containment claim.
        renderMapScreen(
            MapUiState(isLoading = false, hasLocationPermission = true),
            permissionCardDismissed = true,
            windowWidthDp = 411,
            windowHeightDp = 891,
        ) { content ->
            WithFontScale(2f) {
                content()
            }
        }

        assertPrimaryActionsReachable()
    }
}
