package network.columba.app.ui.screens.settings.dialogs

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
 * Layer C, font-scale variant for [CrashReportDialog] (issue 135): the post-crash prompt at the accessibility
 * font scale (`WithFontScale(2f)` — an effective ~1.7x through Android's non-linear font-scale table) inside a
 * real phone-portrait window (`w411dp-h891dp-xhdpi`; the certified box measures 411x[windowHeightDp], the
 * `h891dp` frame inside the status band this theme does not draw under).
 *
 * This dialog is the one the app shows *instead* of the settings screen after a crash, and it carries a
 * privacy notice the user is expected to read before choosing: at large type the apology, the exception row,
 * the crash message, the time and the redaction notice all grow, and the two decisions with them. Nothing in
 * the dialog scrolls under the harness (see the fixture's note on `AlertDialog` and
 * `findings/crash-reporting-optin-alertdialog-body-not-scrollable-in-harness.md`), so the whole content has to
 * fit — which makes this the layer-C case where "it renders" and "the user can reach the buttons" are furthest
 * apart, and the class that turns a stranded `Report Bug` into a build failure.
 *
 * Same rig and claims as the short-landscape variant, at 2x font: the fixture certifies the dialog's window
 * against the device qualifier first, then holds every row and both decisions to that box on four edges with
 * measured floors, and finally measures the dialog's tail from the actions' own edges.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and font
 * scale has no observable effect on layout; [largeFont_enlargesTheLayoutThisVariantClaimsToMeasure] measures
 * that the dialog really did grow, in the same window, instead of trusting the annotation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrashReportDialogFontScaleTest : CrashReportDialogReachabilityFixture() {
    override val windowWidthDp: Dp = 411.dp

    override val windowHeightDp: Dp = 835.dp

    @Test
    fun largeFont_everyRowAndBothDecisionsLieWholeInWindow() {
        renderDialog { content -> WithFontScale(2f) { content() } }

        assertEveryRowAndDecisionWholeInWindow()
    }

    @Test
    fun largeFont_nothingLiesBelowTheDecisions() {
        renderDialog { content -> WithFontScale(2f) { content() } }

        assertNothingLiesBelowTheDecisions()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertLayoutGrewUnder { content -> WithFontScale(2f) { content() } }
    }
}
