package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for `ServerSelectionStep.kt` (issue 138): the same rig at a
 * `w640dp-h320dp` qualifier, whose certified window measures `DpRect(0, 0, 640, 272)` (320 less the 48 dp of
 * status and navigation band this theme does not draw under). At 1x font — this variant's stress is the
 * window, not the text size — the 64 dp `TopAppBar`, the ~72 dp `WizardBottomBar` and the step's own 16 dp
 * padding leave the list a band measured at **20 dp**, because the step keeps its title and description
 * **outside** the scrolling list (`ServerSelectionStep.kt:50-66`) and neither shrinks.
 *
 * That makes whole-row containment unsatisfiable here for any list, so this runner does not assert it:
 * asserting a geometry the app cannot deliver would either red the build on correct code or, worse, be written
 * to a number that quietly pins the defect. What is asserted instead is the claim that still binds — every
 * primary action keeps a pressable slice of the band and stays whole against the window's other edges — and
 * the measurements that say why are printed in the failure text and recorded in
 * `.scratch/ui-extraction-harness/findings/server-selection-step-header-outside-list-strands-rows-in-short-windows.md`.
 *
 * The second test is the tail contract in the form this window can carry. Measuring it as a distance needs the
 * list pinned at the end of its content, which a 20 dp band over ~690 dp of rows never is, and while the tail
 * is uncomposed the list's published scroll extent is an extrapolation rather than a length (the fixture's
 * `assertTailOfShortBandStaysPressable` KDoc carries the measured numbers). So this runner pins the two things
 * the strip does show: revealing the last row leaves that row as the only pressable control in it, and the
 * strip is still deep enough to press. The distance form of the same claim, floor and ceiling included, is
 * [ServerSelectionStepFontScaleTest]'s, where the band can pin the list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ServerSelectionStepLandscapeTest : ServerSelectionStepReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp

    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_everyPrimaryActionKeepsAPressableSliceOfTheBand() {
        renderForReachability()

        assertLastServerRowIsOffscreenAtRest()
        assertEveryPrimaryActionKeepsAnOperableTapTarget()
    }

    @Test
    fun shortLandscape_revealingTheLastRowLeavesOnlyThatRowPressableInTheBand() {
        renderForReachability()

        assertTailOfShortBandStaysPressable()
    }
}
