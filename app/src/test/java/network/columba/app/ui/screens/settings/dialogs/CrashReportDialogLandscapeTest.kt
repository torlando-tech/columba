package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [CrashReportDialog] (issue 135): a phone turned sideways gives a
 * `w640dp-h320dp-xhdpi` qualifier, and the fixture certifies that both the app window and the dialog's own
 * window measure 640x[windowHeightDp] inside it — the 320 dp frame minus the system bands. The crash prompt
 * is not a scrolling surface under the harness, so at [windowHeightDp] dp of window the dialog's five body
 * rows plus two decisions either fit whole or they do not: there is no scroll position that can rescue them,
 * which is exactly why this runner exists next to the font-scale one.
 *
 * Same rig and same claims as the 2x-font variant: certify the window, hold every row and both decisions
 * inside it on all four edges with measured floors, then measure the tail from the actions' own bottom edges
 * so content that appeared *under* the decisions cannot hide behind a passing containment check.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size — the 2x case is
 * [CrashReportDialogFontScaleTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrashReportDialogLandscapeTest : CrashReportDialogReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp

    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_everyRowAndBothDecisionsLieWholeInWindow() {
        renderDialog()

        assertEveryRowAndDecisionWholeInWindow()
    }

    @Test
    fun shortLandscape_nothingLiesBelowTheDecisions() {
        renderDialog()

        assertNothingLiesBelowTheDecisions()
    }
}
