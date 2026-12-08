package network.columba.app.ui.screens

import android.app.Application
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.MapState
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
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapScreenFontScaleTest : MapScreenHarnessFixture() {
    @Test
    fun largeFont_keepsMapPrimaryActionsReachable() {
        renderMapScreen(
            MapState(isLoading = false, hasLocationPermission = true),
            permissionCardDismissed = true,
        ) { content ->
            withWindowHeightDp(800) {
                WithFontScale(2f) {
                    content()
                }
            }
        }

        assertPrimaryActionsReachable()
    }
}
