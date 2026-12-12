package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (short landscape) of the UI extraction harness for [NomadNetHomeScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 090).
 *
 * A 640x320dp window halves the vertical budget the header, the Continue row and the saved
 * rows share. `@Config(qualifiers = "w640dp-h320dp")` makes the device report that short
 * screen and `withWindowHeightDp` pins the frame `assertWithinWindow` measures against, per
 * plan §2.1(3) — either alone would let a layout that only survives a tall viewport pass.
 *
 * Bottom-bar clearance is part of what this pins: the content padding reserves the app's
 * navigation bar, so a saved row that ends up behind it fails here rather than on a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NomadNetHomeScreenLandscapeTest : NomadNetHomeScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsAddressSubmitAndLastSavedRowReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(SHORT_WINDOW_DP) {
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

    private companion object {
        /** Matches the `h320dp` of the qualifier, so frame and device report one window. */
        const val SHORT_WINDOW_DP = 320
    }
}
