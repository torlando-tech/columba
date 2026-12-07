package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short landscape: [CrashReportDialog] on a 640x320 dp window (issue 135).
 *
 * A crash prompt has to survive being seen in landscape, and this is the shape where the fixture's window model
 * bites. The dialog renders through `ScrollableAlertDialog`: its text slot is a height-capped `verticalScroll`
 * container, so the body content that would not fit the 640x320 window is reachable by scrolling instead of
 * collapsing to zero height. Measured on this rig, the dialog's window is **640x320 dp — exactly the display
 * height**, and every body row is scrolled into view by the fixture before any measurement, leaving the
 * decisions — `Report Bug` and `Dismiss` — laid out and pressable (40.0 dp tall).
 *
 * The rows that are laid out keep every claim the portrait runner makes of them: wholly inside the dialog's
 * window, tall enough to read, and the wrapping paragraphs wide enough to read.
 *
 * Nothing here is seeded: the seam is the `CrashReport` parameter plus `onDismiss` / `onReportBug`, all three
 * supplied by `SettingsScreen` (`SettingsScreen.kt:778-782`); plan §8's triage finds no `hiletViewModel()` in the
 * body and no `LocalCapabilities` read. The enlarged-font sibling is `CrashReportDialogFontScaleTest`, whose
 * window fits the whole body at font scale 2, so the two runners together cover the shape range.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and the rows above would be
 * degenerate few-pixel boxes rather than the measurements recorded here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrashReportDialogLandscapeTest : CrashReportDialogReachabilityFixture() {
    override val windowWidthDp = 640.dp

    override val windowHeightDp = 320.dp

    /**
     * Nothing: the body is scrollable, so no row may collapse to zero height in this window either. If one
     * ever does, this check reddens and points at the dialog's text-slot scrolling.
     */
    override val expectedCollapsedRows = 0

    @Test
    fun shortWindow_laysOutWhatItFitsAndKeepsBothDecisionsInsideTheDialogWindow() {
        renderDialog()
        assertBodyRowsAreLaidOut()
        assertDecisionsAreOperable()
    }

    @Test
    fun shortWindow_keepsTheDecisionsAsTheLastRowOfTheDialog() {
        renderDialog()
        assertNothingLiesBelowTheDecisions()
    }
}
