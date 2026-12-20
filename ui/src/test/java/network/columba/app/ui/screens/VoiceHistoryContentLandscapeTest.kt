package network.columba.app.ui.screens

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [VoiceHistoryContent] (issue 102): a phone turned
 * sideways leaves ~320dp for the day-grouped list plus its bottom-bar clearance, so a single
 * row that grows past the remaining height would leave its card unopenable with no scroll that
 * helps. Device shape is pinned via the `@Config` qualifier per the harness helper's Robolectric
 * caveat; the frame the containment assertions measure against is the same size, established by
 * the fixture's window helper.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class VoiceHistoryContentLandscapeTest : VoiceHistoryContentReachabilityFixture() {
    @Test
    fun shortLandscape_keepsEveryVoiceHistoryRecordReachable() {
        renderRecords(windowHeightDp = 320)

        assertRecordsReachable()
    }
}
