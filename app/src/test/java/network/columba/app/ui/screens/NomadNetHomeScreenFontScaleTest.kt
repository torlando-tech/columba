package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (font scale 2) of the UI extraction harness for [NomadNetHomeScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 090).
 *
 * NomadNet pages are dense monospace text and this tab is where a user chooses one, so the
 * address field is the screen's primary action; at Android's 2x curve (≈1.7x effective per
 * plan §2.1(2)) the header grows and the saved rows grow with it. `@GraphicsMode(NATIVE)` is
 * required for that to be observable at all: the legacy Robolectric renderer stubs glyph
 * widths, so text would stay the size it is at 1x.
 *
 * The window here is the composition root — the frame a phone gives the tab content — and the
 * last saved row must additionally come to rest above the app's bottom navigation bar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NomadNetHomeScreenFontScaleTest : NomadNetHomeScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsAddressSubmitAndLastSavedRowReachable() {
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(2f) {
                    NavHostOwnerInset {
                        NomadNetHomeScreen(
                            lastPageNodeHash = NODE_CONTINUE,
                            lastPagePath = "/page/forum/thread.mu",
                            onOpenPage = { _, _, _ -> },
                            onContinuePage = { _, _ -> },
                            onOpenConversation = {},
                            viewModel = stubViewModel(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertReachability()
        assertClearOfBottomBar()
    }
}
