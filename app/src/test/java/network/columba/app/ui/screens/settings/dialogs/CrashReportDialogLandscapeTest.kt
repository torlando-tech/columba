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
 * bites. The dialog is an M3 `AlertDialog`, sized to its content and capped at the display: measured here its
 * window is **560x320 dp — exactly the display height**, because its body wants more room than a 320 dp window
 * gives. The dialog does not scroll (`CrashReportDialog.kt:74-113` puts the body in a plain `Column`, and an
 * `AlertDialog` body publishes no scroll semantics action under the harness — finding
 * `crash-reporting-optin-alertdialog-body-not-scrollable-in-harness.md`), so what does not fit is not
 * scrollable: the `Column` measures the tail rows against no remaining space and they collapse to **zero height**
 * while keeping their semantics nodes. Measured on the unmodified dialog in this window: the title, the apology,
 * the exception and the crash message are laid out, the two decisions are laid out and pressable (40.0 dp tall,
 * `DpRect(left=283.5, top=252.0, right=382.0, bottom=292.0)`), and exactly two rows — the crash time and the
 * privacy notice that tells the user what the report will contain — measure `0x0`.
 *
 * That is a production defect, not a harness artefact: in a short landscape window the user consents to sending a
 * bug report without ever seeing what is in it. It is recorded in
 * `findings/alertdialog-crash-dialog-body-collapses-in-short-landscape.md` and deliberately **not** fixed here
 * (plan §0 rule 1). Plan §8 then decides what the characterization asserts: rather than quietly reducing the
 * claim to "whatever survives", this runner pins the collapse count — `expectedCollapsedRows = 2` — so the
 * harness states which rows are missing today and reddens if the count changes in either direction: if the
 * finding is fixed, this test goes red and points at the finding, and if a future layout change strands a third
 * row (the decisions among them), it goes red as a regression. The rows that *are* laid out keep every claim the
 * portrait runner makes of them: wholly inside the dialog's window, tall enough to read, and the paragraphs wide
 * enough to be paragraphs.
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
     * The crash time and the privacy notice: the two tail rows this window squeezes out of the dialog today, with
     * the count and the reason in the class KDoc and the finding it cites.
     */
    override val expectedCollapsedRows = 2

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
