package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [TcpClientWizardScreen] (issue 139): a real phone-portrait window
 * (411 dp wide — the wizard's bottom bar is a `SpaceBetween` row of step dots and one button, and the
 * step's paragraphs wrap, so the width a 640 dp frame would measure away is exactly the pressure here)
 * with every sp resolved at 2x.
 *
 * The three claims are the shell's own, and each is stated in
 * [TcpClientWizardScreenReachabilityFixture]: the chrome the shell places stays wholly inside the
 * window and pressable; the pinned primary action keeps its own bottom edge within the bar's padding
 * of the window's foot (a bar lifted off the foot still overlaps the window, which is why
 * `assertWithinWindow` and containment are not enough); and the region between the top bar and the bar
 * both bounds the step and can still bring the step's last row whole inside it.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed
 * and font scale has no observable effect on layout. [largeFont_enlargesTheStepHeaderThisVariantClaimsToMeasure]
 * measures that the header really did grow — in the same window, with the unscaled copy stacked above
 * it — rather than trusting the annotation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TcpClientWizardScreenFontScaleTest : TcpClientWizardScreenReachabilityFixture() {
    override val windowWidthDp: Dp = 411.dp
    override val windowHeightDp: Dp = 835.dp

    // Measured: the step's scrolling column keeps 264.5..733.5 dp of region even with every sp at 2x, so
    // this variant holds itself to the strict claim — a whole row inside the region, never the middle.
    override val regionShowsLastRowWhole: Boolean = true

    @Test
    fun largeFont_keepsWizardChromeWholeInsideTheWindow() {
        renderWizard { content -> WithFontScale(2f) { content() } }

        assertWizardChromeReachableAndUnsquizzed()
        assertPrimaryActionPinnedToTheWindowFoot()
    }

    @Test
    fun largeFont_stepRegionStaysBetweenTheChromeAndItsLastRowIsReachable() {
        renderWizard { content -> WithFontScale(2f) { content() } }

        assertStepRegionAndItsLastRowReachable()
    }

    @Test
    fun largeFont_enlargesTheStepHeaderThisVariantClaimsToMeasure() {
        assertFontScaleEnlargesTheWizardChrome()
    }
}
