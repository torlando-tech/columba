package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, large font: [CrashReportDialog] at font scale 2 on a portrait phone display (issue 135).
 *
 * The dialog is an M3 `AlertDialog`, so this variant is where the dialog's window model costs something: the
 * prompt is sized to its content, and enlarging the type enlarges the window. Measured on this rig, the dialog's
 * window is **411x432 dp at font scale 1 and 411x750 dp at 2** — of an 891 dp display, i.e. 84% of the screen,
 * with 141 dp of slack. Every claim in the fixture's checks therefore has to hold at that size, not at the
 * reference size, and the tail check is what keeps a later row (or a longer stack trace line) from growing the
 * prompt past the display and collapsing its own decisions.
 *
 * Font scale reaches this dialog through the context resources, not through plan §2's `WithFontScale`: see
 * [CrashReportDialogReachabilityFixture.raiseFontScale] and finding
 * `withfontscale-does-not-reach-dialog-windows.md`. The enlarging actually happened is asserted before any
 * geometry claim, so a runner that silently rendered at normal size fails loudly instead of passing.
 *
 * Nothing here is seeded: the seam is the [CrashReport] parameter plus `onDismiss` / `onReportBug`, all three
 * supplied by `SettingsScreen` (`SettingsScreen.kt:778-782`), and plan §8's triage turns up no
 * `hiletViewModel()` in the body and no `LocalCapabilities` read.
 *
 * The dialog's own scroll behaviour is characterized by the fixture: the shared `ScrollableAlertDialog` helper
 * makes the body a height-capped `verticalScroll` container, so the fixture scrolls each body row into view
 * before measuring (no row may collapse). The landscape sibling — where this window shape genuinely cannot fit
 * the body — is `CrashReportDialogLandscapeTest`.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed, every text row lays out as a
 * degenerate few-pixel box, and neither the font-scale claim nor the geometry below would mean anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrashReportDialogFontScaleTest : CrashReportDialogReachabilityFixture() {
    override val windowWidthDp = 411.dp

    override val windowHeightDp = 891.dp

    /** Nothing collapses in this shape even at font scale 2: the window needs 750 of 891 dp. */
    override val expectedCollapsedRows = 0

    @Test
    fun largeFont_laysOutEveryRowAndBothDecisionsInsideTheDialogWindow() {
        raiseFontScale(2f)
        renderDialog()
        assertTypeActuallyEnlarged()
        assertBodyRowsAreLaidOut()
        assertDecisionsAreOperable()
    }

    @Test
    fun largeFont_keepsTheDecisionsAsTheLastRowOfTheDialog() {
        raiseFontScale(2f)
        renderDialog()
        assertTypeActuallyEnlarged()
        assertNothingLiesBelowTheDecisions()
    }

    /**
     * The plan §2 helper documented for this variant, characterized rather than used: a `LocalDensity` override
     * made at the `AlertDialog` call site does not reach the dialog's window, so wrapping the dialog in it
     * produces a normal-size prompt.
     *
     * This test exists so the limitation is measured instead of assumed. When a Compose or Robolectric change
     * makes the override propagate, this reddens, and the two tests above should then be re-recorded with
     * `WithFontScale` (finding `withfontscale-does-not-reach-dialog-windows.md` carries the measurements and what
     * to check).
     */
    @Test
    fun compositionLocalFontScale_aloneLeavesTheDialogAtItsNormalSize() {
        renderDialog { content -> WithFontScale(2f) { content() } }
        val measured = exceptionRowHeight()
        assertTrue(
            "the dialog's exception row measures ${measured.value}dp tall with plan §2's WithFontScale(2f) " +
                "wrapped around it, where this rig measures ${UNSCALED_EXCEPTION_ROW_HEIGHT_DP.value}dp without " +
                "any override: the CompositionLocal has begun reaching the dialog's own window, so the finding " +
                "about it is obsolete and this variant should enlarge through it again",
            measured < UNSCALED_EXCEPTION_ROW_HEIGHT_DP * 1.5f,
        )
    }

    /**
     * Non-vacuity of the font-scale variant: the same one-line exception row that measures 16.0 dp at font scale
     * 1 (measured identically in the landscape runner, where the width differs) must come out at least twice as
     * tall here. Without it, a font scale that failed to propagate would leave the whole suite characterizing a
     * normal-size dialog as if it were the enlarged one.
     */
    private fun assertTypeActuallyEnlarged() {
        val measured = exceptionRowHeight()
        assertTrue(
            "at the claimed font scale 2 the dialog's exception row measures ${measured.value}dp tall, under " +
                "${MIN_ENLARGED_EXCEPTION_ROW_HEIGHT_DP.value}dp: this variant claims to characterize the enlarged " +
                "dialog, and it is rendering it at the normal size instead — the fixture's raiseFontScale no " +
                "longer reaches the dialog window",
            measured >= MIN_ENLARGED_EXCEPTION_ROW_HEIGHT_DP,
        )
    }

    companion object {
        /** One line of the dialog's body type at font scale 1, measured in both runners. */
        val UNSCALED_EXCEPTION_ROW_HEIGHT_DP = 16.dp

        /** Twice that, i.e. proof the scale applied; measured 64.0 dp at font scale 2 (the row also wraps). */
        val MIN_ENLARGED_EXCEPTION_ROW_HEIGHT_DP = 32.dp
    }
}
