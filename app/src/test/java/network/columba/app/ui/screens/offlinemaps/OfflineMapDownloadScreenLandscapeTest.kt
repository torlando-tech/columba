package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.viewmodel.DownloadWizardStep
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [OfflineMapDownloadScreen] (issue 114): a phone turned
 * sideways leaves ~264 dp for the top bar plus a whole wizard step, which for this screen means a
 * viewport barely taller than the confirm step's name field or the radius step's zoom sliders.
 *
 * The actions that must survive it are the same ones the portrait variant pins, but reached
 * differently: in a window this short the scrolling body shows a fraction of its content, so
 * `Next`/`Download` are only reachable by scrolling and must still land whole inside the viewport.
 * The downloading step has no scroll container at all, and in a window this short its last child is
 * measured against zero remaining height: `Cancel` is therefore pinned in the 2x portrait variant and
 * left alone here, because asserting an unreachable exit would bless the bug — measured numbers and
 * the fix the extraction should carry are in
 * `.scratch/ui-extraction-harness/findings/offline-map-downloading-step-cancel-stranded-in-short-landscape.md`.
 *
 * Device shape is pinned through the `@Config` qualifier per the harness helper's Robolectric
 * caveat; the frame the assertions measure against is certified against the composition root by the
 * fixture, which is why the height below is the 272 dp that frame actually measures inside the
 * 320 dp qualifier (48 dp of status and navigation bar this theme does not draw under), not 320.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineMapDownloadScreenLandscapeTest : OfflineMapDownloadScreenReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_locationStepKeepsNextAndLocationCardReachable() {
        renderStep(DownloadWizardStep.LOCATION)

        assertLocationStepReachable()
    }

    @Test
    fun shortLandscape_radiusStepKeepsBackAndNextReachable() {
        renderStep(DownloadWizardStep.RADIUS)

        assertRadiusStepReachable()
    }

    @Test
    fun shortLandscape_confirmStepKeepsDownloadReachable() {
        renderStep(DownloadWizardStep.CONFIRM)

        assertConfirmStepReachable()
    }

    @Test
    fun shortLandscape_downloadingStepStaysUnscrollableWithItsReadoutWhole() {
        renderStep(DownloadWizardStep.DOWNLOADING)

        assertDownloadingStepContentWholeInWindow()
    }
}
