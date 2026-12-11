package network.columba.app.ui.screens

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (font scale 2) for the thread-sheet rows (`.scratch/ui-extraction-harness/plan-harness.md`
 * §1, issue 098).
 *
 * A thread row is a title, a secondary line, a timestamp and a badge in one 56dp-high line; at
 * Android's 2x curve (≈1.7x effective per plan §2.1(2)) every one of those lines grows, and the
 * sheet puts its whole thread list above two pinned section footers. So the contract here is not
 * "the text is bigger" — `@GraphicsMode(NATIVE)` is required only because the legacy Robolectric
 * renderer would otherwise stub glyph widths and hide the growth entirely — but that the row's
 * primary action (`⋮`) stays on-screen for the first row, and that the last row and the pinned
 * footer are still reachable once you scroll.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadSheetRowsFontScaleTest : ThreadSheetRowsReachabilityFixture() {
    @Test
    fun largeFontKeepsTheFirstRowActionReachable() {
        setRowStack(fontScale = 2f)

        assertFirstRowActionIsReachable()
    }

    @Test
    fun largeFontKeepsTheLastRowAndPinnedFooterReachable() {
        setRowStack(fontScale = 2f)

        assertLastRowAndFooterAreReachable()
    }
}
