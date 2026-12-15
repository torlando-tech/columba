package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.repository.Announce
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.NewCallInputMode
import network.columba.app.ui.R as UiR
import network.columba.app.viewmodel.NewCallLookupState
import network.columba.app.viewmodel.NewCallViewModel

/**
 * Shared rig for the layer-C classes of [NewCallHashEntryScreen]: renders the screen inside
 * [WithFontScale] + [withWindowHeightDp] over a strictly-stubbed view model frozen on
 * [NewCallLookupState.Resolved] with an announce, which is the state with the most content
 * stacked under the submit action.
 */
internal class NewCallHashEntryScreenHarness(
    private val composeRule: ComposeContentTestRule,
) {
    private val lookupState = MutableStateFlow<NewCallLookupState>(NewCallLookupState.Idle)
    private val viewModel = mockk<NewCallViewModel>()
    val startCalls = mutableListOf<String>()

    init {
        every { viewModel.state } returns lookupState
        every { viewModel.submit(any(), any()) } just Runs
        every { viewModel.searchNetwork(any()) } just Runs
    }

    fun renderResolved(windowHeightDp: Int) {
        lookupState.value = NewCallLookupState.Resolved(TELEPHONY_HASH, ANNOUNCE)
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(2f) {
                    withWindowHeightDp(windowHeightDp) {
                        NewCallHashEntryScreen(
                            mode = NewCallInputMode.IDENTITY_HASH,
                            onBackClick = { },
                            onViewNodeDetails = { },
                            onStartCall = { startCalls += it },
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
    }

    fun release() {
        unmockkAll()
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

internal fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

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
