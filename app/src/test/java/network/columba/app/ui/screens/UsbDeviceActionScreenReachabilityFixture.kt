package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [UsbDeviceActionScreen] (issue 099).
 *
 * The screen is a top bar with a back action plus one `verticalScroll` column: a 72 dp USB icon,
 * the device identity, a one-line explanation, and up to four action cards. Everything under the
 * icon scrolls, so the contract is that the back action — the only way out, and the one control
 * outside the scroll — stays inside the window untouched, while every card, down to the last one
 * (`Disable Transport`), is bringable fully inside that window.
 *
 * Scrolling is pinned rather than waved at: the published scroll extent proves the column
 * actually overflows this window (otherwise the per-card checks below would pass without ever
 * scrolling), and each card is then scrolled to and required to land whole inside the viewport.
 * Injected swipes are not used at all — they do not move a `verticalScroll` column under
 * Robolectric, see the layer-C finding `robolectric-verticalscroll-scroll-execution.md`.
 *
 * The runners live in `UsbDeviceActionScreenFontScaleTest` / `UsbDeviceActionScreenLandscapeTest`
 * — one class per file so CI's filename-based test-shard discovery selects them.
 */
abstract class UsbDeviceActionScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun renderAt(
        windowHeightDp: Int,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(windowHeightDp) {
                    wrapper {
                        UsbDeviceActionScreen(
                            deviceName = DEVICE_NAME,
                            onNavigateBack = {},
                            onUpdatePyxis = {},
                            onFlashFirmware = {},
                            onConfigureRNode = {},
                            onConfigureTransport = {},
                            onDisableTransport = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    protected fun assertActionsReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))

        val pages = composeRule.onAllNodes(hasScrollAction())
        assertEquals(
            "expected exactly one scrolling column in the USB action screen",
            1,
            pages.fetchSemanticsNodes().size,
        )
        val page = pages[0]

        val scrollExtent =
            SCROLL_RANGE
                .find(page.snapshotTree())
                ?.groupValues
                ?.get(1)
                ?.toFloatOrNull()
        assertTrue(
            "the action column publishes no positive scroll range (got $scrollExtent), so the " +
                "per-card checks below would prove nothing about reachability",
            scrollExtent != null && scrollExtent > 0f,
        )

        for (id in ACTION_CARD_RESOURCES) {
            val title = resText(id)
            page.performScrollToNode(hasText(title, substring = false))
            assertFullyWithinViewport(composeRule.onNodeWithText(title, substring = false), title)
        }
    }

    /**
     * The node's full measured box, at its full measured size, wholly inside the scrolling
     * viewport — "the user can see and press this whole action".
     *
     * Measured with `getUnclippedBoundsInRoot`, not the clipped `SemanticsNode.boundsInRoot`:
     * clipped bounds report a card that overflows the viewport as exactly the band it is visible
     * in, so an action taller than the window — or one left half cut off at the bottom edge —
     * would satisfy a containment test on clipped bounds. Unclipped bounds make all three
     * failures (scrolled away, straddling the edge, too tall to fit) the same geometric
     * statement.
     *
     * The shared `assertWithinWindow` accepts any overlap, which is weaker still (finding
     * `assert-within-window-only-requires-overlap.md`); `ComposeUiHarness.kt` is Phase-0-owned
     * (§0.1), so the strict version lives here.
     *
     * [CONTAINMENT_TOLERANCE_DP] absorbs the px→dp rounding of two independently computed edges,
     * the same slack compose-ui-test's own bounds assertions use; it is a fraction of a pixel at
     * every density these tests run at, far below the size of anything being asserted.
     */
    private fun assertFullyWithinViewport(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val viewport =
            composeRule
                .onNode(hasScrollAction())
                .getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(viewport.bottom - viewport.top).value}dp scrolling viewport: at $bounds it is " +
                "not wholly inside $viewport, so this action cannot be operated whole at this " +
                "window size",
            bounds.left >= viewport.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= viewport.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= viewport.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= viewport.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /** A device label no other string on this screen contains or is contained by. */
        const val DEVICE_NAME = "USB Serial Device"

        /** Action-card strings in layout order; the last is the deepest content row. */
        private val ACTION_CARD_RESOURCES =
            listOf(
                R.string.iface_usb_flash_firmware,
                R.string.iface_usb_configure_rnode,
                R.string.iface_usb_configure_transport,
                R.string.iface_usb_disable_transport,
            )

        /** `VerticalScrollAxisRange = 'ScrollAxisRange(value=…, maxValue=…)'` from the tree. */
        private val SCROLL_RANGE =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.]+)""")

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp
    }
}
