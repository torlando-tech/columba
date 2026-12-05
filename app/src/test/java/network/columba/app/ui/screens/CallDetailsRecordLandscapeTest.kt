package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.BlockLookupState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [CallDetailsRecord] (issue 071): a phone turned
 * sideways leaves ~320dp for a body whose header row alone is 48dp tall, so a detail row
 * that no longer collapses in width leaves an action unreachable with no scroll that
 * helps. Device shape is pinned via the `@Config` qualifier per the harness helper's
 * Robolectric caveat; the frame the assertions measure against is the same size,
 * established by the helper.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class CallDetailsRecordLandscapeTest : CallDetailsRecordReachabilityFixture() {
    @Test
    fun shortLandscape_keepsCallDetailsRecordReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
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
        composeRule.waitForIdle()
        assertActionsReachable()
    }
}
