package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.repository.Announce
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.NewCallInputMode
import network.columba.app.viewmodel.NewCallLookupState

/**
 * Shared rig for the layer-C classes of [NewCallHashEntryScreen]: renders the screen inside
 * [WithFontScale] + [withWindowHeightDp] over a strictly-stubbed view model frozen on
 * [NewCallLookupState.Resolved] with an announce, which is the state with the most content
 * stacked under the submit action.
 */
internal class NewCallHashEntryScreenHarness(
    private val composeRule: ComposeContentTestRule,
) {
    val startCalls = mutableListOf<String>()

    fun release() {
        startCalls.clear()
    }

    fun renderResolved(windowHeightDp: Int) {
        val lookupState = NewCallLookupState.Resolved(TELEPHONY_HASH, ANNOUNCE)
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(2f) {
                    withWindowHeightDp(windowHeightDp) {
                        NewCallHashEntryScreen(
                            mode = NewCallInputMode.IDENTITY_HASH,
                            lookupState = lookupState,
                            onBackClick = { },
                            onViewNodeDetails = { },
                            onStartCall = { startCalls += it },
                            onSubmit = { },
                            onSearchNetwork = { },
                        )
                    }
                }
            }
        }
    }
}

internal const val TELEPHONY_HASH = "00aded1f2e3d4c5b6a79887766554433"

internal val ANNOUNCE =
    Announce(
        destinationHash = TELEPHONY_HASH,
        peerName = "Relay Alpha",
        publicKey = ByteArray(16),
        appData = null,
        hops = 2,
        lastSeenTimestamp = 1_700_000_000_000L,
        nodeType = "node",
        aspect = "lxst.telephony",
    )

internal fun resText(
    id: Int,
    vararg args: Any,
): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

/**
 * Drag gestures for the reachability classes. A `verticalScroll` column exposes no
 * `ScrollToIndex` semantics action in this Compose version, so reaching the bottom of
 * the column means injecting a swipe on a node that is definitely composed.
 */
internal fun ComposeContentTestRule.dragToTop() {
    onNode(hasSetTextAction()).performTouchInput { swipeDown() }
    waitForIdle()
}

internal fun ComposeContentTestRule.dragTowardBottom() {
    onNode(hasSetTextAction()).performTouchInput { swipeUp() }
    waitForIdle()
}
