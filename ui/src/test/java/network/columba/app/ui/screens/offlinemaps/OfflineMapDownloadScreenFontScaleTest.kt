package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import network.columba.app.viewmodel.DownloadWizardStep
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [OfflineMapDownloadScreen] (issue 114): every wizard step at 2x
 * font in a real phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders
 * 640 dp and would measure the wrapping pressure away).
 *
 * This is the screen's worst case by construction: the location step's coordinate, address and
 * geohash fields all grow with the font, the radius step gains ~50 dp per enlarged radio row, and the
 * confirm step's summary rows wrap. Each enlarged step still has to keep its primary action
 * operable — `Next` outside the scrolling body in step 1, the scroll-to-`Download` path in step 3,
 * and `Cancel` inside a window it cannot scroll in step 4.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and
 * measures against a frame that [OfflineMapDownloadScreenReachabilityFixture] certifies equals the
 * composition root, i.e. 835 dp of the 891 dp screen height — the 56 dp difference is the status and
 * navigation bar band, which this test theme does not draw under.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and font scale has
 * no observable effect on layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineMapDownloadScreenFontScaleTest : OfflineMapDownloadScreenReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 835.dp

    @Test
    fun largeFont_locationStepKeepsNextAndLocationCardReachable() {
        renderStep(DownloadWizardStep.LOCATION) { content -> WithFontScale(2f) { content() } }

        assertLocationStepReachable()
    }

    @Test
    fun largeFont_radiusStepKeepsBackAndNextReachable() {
        renderStep(DownloadWizardStep.RADIUS) { content -> WithFontScale(2f) { content() } }

        assertRadiusStepReachable()
    }

    @Test
    fun largeFont_confirmStepKeepsDownloadReachable() {
        renderStep(DownloadWizardStep.CONFIRM) { content -> WithFontScale(2f) { content() } }

        assertConfirmStepReachable()
    }

    @Test
    fun largeFont_downloadingStepKeepsCancelInsideWindow() {
        renderStep(DownloadWizardStep.DOWNLOADING) { content -> WithFontScale(2f) { content() } }

        assertDownloadingStepContentWholeInWindow()
        assertDownloadingCancelWholeInWindow()
    }
}
