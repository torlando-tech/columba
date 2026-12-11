package network.columba.app.ui.screens

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (short landscape) for the thread-sheet rows (issue 098).
 *
 * A phone turned sideways leaves ~320dp for the whole sheet, and the thread list shares that with
 * the pinned Dormant/Archived rows under it. Device shape is pinned with the `@Config` qualifier
 * per the harness helper's Robolectric caveat; [withWindowHeightDp]-sized frames are established
 * by the shared fixture, so the assertions measure the same short window the device reports.
 * `@GraphicsMode(NATIVE)` keeps real text metrics in play, which is what makes a row's height —
 * and therefore what the fold hides — observable at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadSheetRowsLandscapeTest : ThreadSheetRowsReachabilityFixture() {
    @Test
    fun shortLandscapeKeepsTheFirstRowActionReachable() {
        setRowStack()

        assertFirstRowActionIsReachable()
    }

    @Test
    fun shortLandscapeKeepsTheLastRowAndPinnedFooterReachable() {
        setRowStack()

        assertLastRowAndFooterAreReachable()
    }
}
