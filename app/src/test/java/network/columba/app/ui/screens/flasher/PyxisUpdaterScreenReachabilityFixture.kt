package network.columba.app.ui.screens.flasher

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.rns.host.usb.UsbDeviceInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.PyxisUpdaterUiState
import network.columba.app.viewmodel.PyxisUpdaterViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [PyxisUpdaterScreen] (issue 105).
 *
 * The screen is a top bar with the back action plus one `verticalScroll` column: the package card
 * (name, version, size, target, picker button), the trust-warning card, the USB device card
 * (refresh action, one row per device), optionally the in-flight progress card, then the flash
 * button and the footer line. Everything under the top bar scrolls, so the contract is that the
 * back action — the only control outside the scroll, and the one the screen deliberately disables
 * during a flash — stays inside the window, while every control down to the footer row is bringable
 * wholly inside it.
 *
 * The rendered state is the one a user actually flashes from: a validated package, one enumerated
 * device (selected), picker relabelled to `Choose another package`, flash button enabled.
 *
 * Scrolling is pinned rather than waved at: the published scroll extent proves the column actually
 * overflows this window (otherwise the per-control checks below would pass without ever scrolling),
 * and each control is then scrolled to and required to land whole inside the viewport. Injected
 * swipes are not used at all — they do not move a `verticalScroll` column under Robolectric; see
 * the layer-C finding `robolectric-verticalscroll-scroll-execution.md`.
 *
 * The runners live in `PyxisUpdaterScreenFontScaleTest` / `PyxisUpdaterScreenLandscapeTest` — one
 * class per file so CI's filename-based test-shard discovery selects them.
 */
abstract class PyxisUpdaterScreenReachabilityFixture {
    private var lastRenderedState = PyxisUpdaterUiState()

    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun renderAt(
        windowHeightDp: Int,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        val viewModel = mockk<PyxisUpdaterViewModel>()
        lastRenderedState = READY_STATE
        every { viewModel.canFlash() } returns true
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(windowHeightDp) {
                    wrapper {
                        PyxisUpdaterScreen(
                            onNavigateBack = {},
                            state = lastRenderedState,
                    actions = viewModel,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    protected fun assertActionsReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.pyxis_update_back)))

        val columns = composeRule.onAllNodes(hasScrollAction())
        assertEquals(
            "expected exactly one scrolling column in the updater screen",
            1,
            columns.fetchSemanticsNodes().size,
        )
        val column = columns[0]

        val scrollExtent =
            SCROLL_RANGE
                .find(column.snapshotTree())
                ?.groupValues
                ?.get(1)
                ?.toFloatOrNull()
        assertTrue(
            "the updater column publishes no positive scroll range (got $scrollExtent), so the " +
                "per-control checks below would prove nothing about reachability",
            scrollExtent != null && scrollExtent > 0f,
        )

        for ((label, matcher) in reachableTargets()) {
            column.performScrollToNode(matcher)
            assertFullyWithinViewport(composeRule.onNode(matcher), label)
        }
    }

    /**
     * Controls in layout order, down to the last content row (the footer line under the flash
     * button). A control missing from this list silently drops out of the layer-C contract, so the
     * list is the screen's full actionable set: picker, refresh, device row, flash, footer.
     */
    private fun reachableTargets(): List<Pair<String, SemanticsMatcher>> {
        val picker = resText(R.string.pyxis_update_package_choose_another)
        val refresh = resText(R.string.pyxis_update_usb_refresh)
        val device = requireNotNull(TDECK.productName)
        val flash = resText(R.string.pyxis_update_flash_usb)
        val footer = resText(R.string.pyxis_update_usb_description)
        return listOf(
            picker to hasText(picker, substring = false),
            refresh to hasContentDescription(refresh),
            device to hasText(device, substring = true),
            flash to hasText(flash, substring = false),
            footer to hasText(footer, substring = false),
        )
    }

    /**
     * The node's full measured box, at its full measured size, wholly inside the scrolling
     * viewport — "the user can see and press this whole control".
     *
     * Measured with `getUnclippedBoundsInRoot`, not the clipped `SemanticsNode.boundsInRoot`:
     * clipped bounds report a control that overflows the viewport as exactly the band it is visible
     * in, so a control taller than the window — or one left half cut off at the bottom edge — would
     * satisfy a containment test on clipped bounds. Unclipped bounds make all three failures
     * (scrolled away, straddling the edge, too tall to fit) the same geometric statement.
     *
     * The shared `assertWithinWindow` accepts any overlap, which is weaker still (finding
     * `assert-within-window-only-requires-overlap.md`); `ComposeUiHarness.kt` is Phase-0-owned
     * (§0.1), so the strict version lives here.
     *
     * [CONTAINMENT_TOLERANCE_DP] absorbs the px→dp rounding of two independently computed edges,
     * the same slack compose-ui-test's own bounds assertions use.
     */
    private fun assertFullyWithinViewport(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val viewport =
            composeRule
                .onAllNodes(hasScrollAction())[0]
                .getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(viewport.bottom - viewport.top).value}dp scrolling viewport: at $bounds it is " +
                "not wholly inside $viewport, so this control cannot be operated whole at this " +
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
        private val TDECK =
            UsbDeviceInfo(
                deviceId = 7,
                vendorId = 0x1A86,
                productId = 0x7523,
                deviceName = "/dev/bus/usb/001/002",
                manufacturerName = "WCH",
                productName = "OTG-Serial-Adapter",
                serialNumber = "2007111810",
                driverType = "CH340",
            )

        /** The flashing-ready state: validated package, one selected device, flash button live. */
        private val READY_STATE =
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK),
                selectedDevice = TDECK,
                packageName = "pyxis-1.2.0.pyxis.zip",
                packageVersion = "1.2.0",
                firmwareSize = 1_572_864,
            )

        /** `VerticalScrollAxisRange = 'ScrollAxisRange(value=…, maxValue=…)'` from the tree. */
        private val SCROLL_RANGE =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.]+)""")

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp
    }
}
