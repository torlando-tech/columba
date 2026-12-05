package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.BlockLookupState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [CallDetailsRecord] (issue 071): at 2x font the detail
 * rows switch to their stacked layout, roughly doubling the body's height, so the three
 * actions sit far below a phone's fold. Nothing else in the harness renders this body
 * under an enlarged font, so a row that grew past its budget — or a stack layout that
 * stranded "Block peer" outside the window with no scroll that helps — would ship
 * unnoticed. `@GraphicsMode(NATIVE)` gives real text measurement; the legacy renderer
 * stubs glyph widths, so font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallDetailsRecordFontScaleTest : CallDetailsRecordReachabilityFixture() {
    @Test
    fun largeFont_keepsCallDetailsRecordReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        CallDetailsRecord(
                            record = record,
                            blockState = BlockLookupState.UNBLOCKED,
                            actionError = false,
                            runtimeBlockRecoveryRequired = false,
                            localIdentityMatches = true,
                            canStartCall = true,
                            recoveryPending = false,
                            isActiveAttempt = false,
                            onCallAgain = { _, _ -> },
                            onViewPeer = {},
                            onToggleBlocked = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable()
    }
}
