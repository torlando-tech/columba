package network.columba.app.ui.screens

import android.app.Application
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [VoiceHistoryContent] (issue 102): at 2x font in a
 * phone-sized window the first call-history card must stay whole inside the window without
 * scrolling, and the deepest record must still scroll fully into it. Enlarged rows make the
 * list taller while the `BottomBarClearance.kt` padding that keeps the last card clear of the
 * NavigationBar overlay stays fixed, so a card stranded below the fold would ship unnoticed.
 * `@GraphicsMode(NATIVE)` gives real text measurement - the legacy renderer stubs glyph widths,
 * so font scale would have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceHistoryContentFontScaleTest : VoiceHistoryContentReachabilityFixture() {
    @Test
    fun largeFont_keepsEveryVoiceHistoryRecordReachable() {
        renderRecords(windowHeightDp = 800) { content -> WithFontScale(2f) { content() } }

        assertRecordsReachable()
    }
}
