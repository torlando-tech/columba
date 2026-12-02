package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import network.columba.app.R
import network.columba.app.data.repository.Announce
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.NewCallInputMode
import network.columba.app.viewmodel.NewCallLookupState
import network.columba.app.viewmodel.NewCallViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C for [NewCallHashEntryScreen]: the busiest reachable state (a resolved
 * announce, so field + submit action + a four-row card) rendered at double font
 * scale and again on a short landscape screen, so "the submit action and the
 * card's Start call are still inside the window a real user has" is a build gate
 * instead of a manual checklist item.
 *
 * Both classes assert the same two things, from the two ends of the column:
 * the primary action (Derive & look up) passes `assertWithinWindow`, and the last
 * row of real content (Start call) is reachable — scrolled to, inside the window,
 * and still firing its callback, because an off-window press under Robolectric is
 * a silent no-op.
 *
 * `@GraphicsMode(NATIVE)` is required: Robolectric's legacy renderer stubs
 * `Paint.measureText`, so at legacy mode a font-scale change would report an
 * invariant layout and this gate could never go red. Scrolling is a swipe because
 * a `verticalScroll` column exposes no `ScrollToIndex` semantics action in this
 * Compose version — only the lazy containers do.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class NewCallHashEntryScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val harness = ScreenHarness(composeRule)

    @Test
    fun doubleFontScaleKeepsSubmitActionWithinWindow() {
        harness.renderResolved(windowHeightDp = 360)
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)))
    }

    @Test
    fun doubleFontScaleKeepsCardActionReachableByScrolling() {
        harness.renderResolved(windowHeightDp = 360)
        val startCall = composeRule.onNodeWithText(resText(R.string.new_call_start_call))
        swipeToTop()
        repeat(2) { swipeDown() }
        startCall.assertIsDisplayed()
        assertWithinWindow(startCall)
        startCall.performClick()
        assertEquals(listOf(TELEPHONY_HASH), harness.startCalls)
    }

    @After
    fun releaseMocks() {
        harness.release()
    }

    private fun swipeToTop() {
        composeRule.onNode(hasSetTextAction()).performTouchInput { swipeDown() }
        composeRule.waitForIdle()
    }

    private fun swipeDown() {
        composeRule.onNode(hasSetTextAction()).performTouchInput { swipeUp() }
        composeRule.waitForIdle()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h320dp", sdk = [34], application = Application::class)
class NewCallHashEntryScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val harness = ScreenHarness(composeRule)

    @Test
    fun shortLandscapeKeepsSubmitActionWithinWindow() {
        harness.renderResolved(windowHeightDp = 320)
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)))
    }

    @Test
    fun shortLandscapeKeepsCardActionReachableByScrolling() {
        harness.renderResolved(windowHeightDp = 320)
        val startCall = composeRule.onNodeWithText(resText(R.string.new_call_start_call))
        swipeToTop()
        repeat(3) { swipeUp() }
        startCall.assertIsDisplayed()
        assertWithinWindow(startCall)
        startCall.performClick()
        assertEquals(listOf(TELEPHONY_HASH), harness.startCalls)
    }

    @After
    fun releaseMocks() {
        harness.release()
    }

    private fun swipeToTop() {
        composeRule.onNode(hasSetTextAction()).performTouchInput { swipeDown() }
        composeRule.waitForIdle()
    }

    private fun swipeUp() {
        composeRule.onNode(hasSetTextAction()).performTouchInput { swipeUp() }
        composeRule.waitForIdle()
    }
}

/**
 * Renders [NewCallHashEntryScreen] inside [WithFontScale] + [withWindowHeightDp]
 * over a strictly-stubbed view model frozen on
 * [NewCallLookupState.Resolved] with an announce, which is the state with the
 * most content stacked under the submit action.
 */
private class ScreenHarness(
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

private const val TELEPHONY_HASH = "00aded1f2e3d4c5b6a79887766554433"

private val ANNOUNCE =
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

private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
