package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.host.usb.UsbDeviceInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [DeviceSelectionStep] (issue 109).
 *
 * Everything except the header is a `LazyColumn`, so this step has two different reachability
 * contracts at once, and a realistic worst case to test them against: six connected candidates
 * (what a bench with a hub shows) plus the permission-denied banner, which is the one element that
 * steals vertical space from the list in exactly the situation where the user still has to pick a
 * device. The runners are `DeviceSelectionStepFontScaleTest` and
 * `DeviceSelectionStepLandscapeTest` — one class per file so CI's filename-based shard discovery
 * selects them.

 * Both variants pin the frame they are laid out in at *both* dimensions — 411x800 dp at 2x font
 * (a phone in portrait) and 640x320 dp (the same phone turned sideways) — because the shared
 * `withWindowHeightDp` helper fixes the width at 640 and would give the portrait variant more
 * horizontal room than any phone, which is exactly what hides font-scale stranding.
 *
 * The two contracts:
 *
 *  1. The refresh action sits in the header, outside the scrolling list. Its whole measured box
 *     must lie inside the harness window on all four edges, unscrolled (a user who cannot refresh
 *     cannot re-scan a hub), and it must stay clear of the list's top edge — the moment it lands
 *     inside the scrolling band it either overlaps the first row or scrolls away with it. Overlap
 *     is not enough here: an action half cut off by the top edge of a short landscape window is
 *     still "visible" and still satisfies an overlap test.
 *  2. Every device row, down to the last candidate in the list, must be bringable *whole* inside
 *     the list viewport. Measured with `getUnclippedBoundsInRoot` rather than the clipped
 *     `SemanticsNode.boundsInRoot`, because clipped bounds report an over-tall or half-cut row as
 *     exactly the band it happens to be visible in — so an action that cannot be operated whole
 *     would still satisfy a containment test on clipped bounds.
 *
 * Scrolling is pinned rather than waved at: the list's published scroll extent must be positive
 * (otherwise the per-row checks below would pass without ever scrolling), and after scrolling to
 * the final row its offset must sit within one viewport of the maximum, which is what proves the
 * last row is really the end of the content rather than something still below the fold. Injected
 * swipes are not used at all (see the finding
 * `robolectric-verticalscroll-scroll-execution.md`).
 */
abstract class DeviceSelectionStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun renderAt(
        windowWidthDp: Int,
        windowHeightDp: Int,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            MaterialTheme {
                windowFrame(windowWidthDp, windowHeightDp) {
                    wrapper {
                        DeviceSelectionStep(
                            devices = CANDIDATES,
                            selectedDevice = CANDIDATES.first(),
                            isRefreshing = false,
                            permissionPending = false,
                            permissionError = UiMessage.Text(R.string.flasher_usb_permission_denied),
                            onDeviceSelected = {},
                            onRefresh = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The window these variants are laid out in and measured against: exactly
     * `[windowWidthDp] x [windowHeightDp]`, forced through `requiredSize` and republished as
     * `LocalConfiguration` so size-branched code sees the same frame it is being tested against.
     *
     * `ComposeUiHarness.withWindowHeightDp` is deliberately not used: it pins the frame width to its
     * private `HARNESS_WINDOW_WIDTH_DP = 640`, the short-and-wide landscape shape. A portrait
     * font-scale variant rendered through it would get 56% more width than a phone, and the wrapping
     * pressure that makes a 2x-font device card too tall for the viewport would be measured away.
     * `ComposeUiHarness.kt` is Phase-0-owned (§0.1), so the frame is rebuilt here at both dimensions
     * and marked with the reserved window tag, which keeps the containment assertions below — and the
     * shared `assertWithinWindow` — measuring this one box.
     */
    @Composable
    private fun windowFrame(
        widthDp: Int,
        heightDp: Int,
        content: @Composable () -> Unit,
    ) {
        val windowConfiguration =
            Configuration(LocalConfiguration.current).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
            }
        Box(modifier = Modifier.requiredSize(widthDp.dp, heightDp.dp).testTag(HARNESS_WINDOW_TAG)) {
            CompositionLocalProvider(LocalConfiguration provides windowConfiguration, content = content)
        }
    }

    protected fun assertActionsReachable() {
        val refresh =
            composeRule.onNode(hasClickAction() and hasContentDescription(resText(R.string.flasher_cd_refresh_devices)))
        assertFullyWithinWindow(refresh, "refresh action (unscrolled)")

        val pages = composeRule.onAllNodes(hasScrollAction())
        assertEquals(
            "expected exactly one scrolling column in the device-selection step",
            1,
            pages.fetchSemanticsNodes().size,
        )
        val page = pages[0]
        val viewport = page.getUnclippedBoundsInRoot()

        assertTrue(
            "the refresh action at ${refresh.getUnclippedBoundsInRoot()} is not clear of the device " +
                "list whose viewport starts at ${viewport.top}: the pinned header action must sit " +
                "outside the scrolling band, or it overlaps the first device row",
            refresh.getUnclippedBoundsInRoot().bottom <= viewport.top + CONTAINMENT_TOLERANCE_DP,
        )

        val scrollExtent =
            SCROLL_RANGE
                .find(page.snapshotTree())
                ?.groupValues
                ?.get(1)
                ?.toFloatOrNull()
        assertTrue(
            "the device list publishes no positive scroll range (got $scrollExtent) for " +
                "${CANDIDATES.size} candidates in this window, so the per-row checks below would " +
                "prove nothing about reachability",
            scrollExtent != null && scrollExtent > 0f,
        )

        for (candidate in CANDIDATES) {
            val name = requireNotNull(candidate.productName)
            page.performScrollToNode(hasText(name, substring = false))
            assertFullyWithinViewport(
                node = composeRule.onNode(hasClickAction() and hasText(name, substring = false)),
                label = name,
            )
        }
        // The final iteration above is the deepest content row; reaching it must mean reaching the
        // end of the list, not merely the end of the fixture's list.
        assertScrolledToEndOfDeviceList()

        // Scrolling rows in and out must not have moved the pinned action.
        assertFullyWithinWindow(refresh, "refresh action (after scrolling the list)")
    }

    /**
     * The node's full measured box, wholly inside the harness window on all four edges — the same
     * strict geometry the device rows are held to below.
     */
    private fun assertFullyWithinWindow(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val window = harnessWindowBounds()
        assertTrue(
            "'$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(window.bottom - window.top).value}dp window: at $bounds it is not wholly inside " +
                "$window, so this pinned action is clipped by a window edge at this size and " +
                "cannot be operated whole",
            bounds.left >= window.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= window.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= window.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= window.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * Bounds of the [windowFrame] established above — the only window these variants measure
     * against. It marks that frame with a reserved tag whose constant is private in
     * `ComposeUiHarness.kt` — a Phase-0-owned file (§0.1) this task may not edit — so the reserved
     * value is repeated here. If the two ever drift, the lookup fails with "Expected exactly 1 node
     * with tag …" instead of silently measuring against something else.
     */
    private fun harnessWindowBounds(): DpRect = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()

    /**
     * The row's full measured box, at its full measured size, wholly inside the list viewport —
     * "the user can see and press this whole device card". The shared harness assertion accepts
     * any overlap, which is weaker still (finding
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
        val viewport = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        assertTrue(
            "device row '$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(viewport.bottom - viewport.top).value}dp list viewport: at $bounds it is not " +
                "wholly inside $viewport, so this device cannot be selected whole at this window " +
                "size",
            bounds.left >= viewport.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= viewport.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= viewport.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= viewport.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * Offset and maximum are reported in pixels, so they are compared with the viewport's pixel
     * height, not with a dp edge. It is a one-screenful bound, not a pixel claim:
     * `performScrollToNode` stops as soon as the target is visible.
     */
    private fun assertScrolledToEndOfDeviceList() {
        val node = composeRule.onNode(hasScrollAction()).fetchSemanticsNode("device list viewport")
        val range = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
        val offset = range?.value()
        val max = range?.maxValue()
        val viewportHeight = node.boundsInRoot.height
        assertTrue(
            "after scrolling to the last candidate the device list reports offset=$offset of " +
                "max=$max with a ${viewportHeight}px viewport: the last row must sit within one " +
                "screenful of the end of the list, otherwise the containment checks above did not " +
                "look at the deepest row",
            max != null && max > 0f && offset != null && max - offset <= viewportHeight,
        )
    }

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /**
         * A bench with a hub: six candidates in list order, the last of which is the deepest
         * content row. Product names are distinct and none contains another, so each row is
         * addressable by its exact name.
         */
        private fun candidate(
            deviceId: Int,
            productName: String,
            manufacturerName: String?,
            vendorId: Int,
            productId: Int,
        ) = UsbDeviceInfo(
            deviceId = deviceId,
            vendorId = vendorId,
            productId = productId,
            deviceName = "/dev/ttyUSB${deviceId - 20}",
            manufacturerName = manufacturerName,
            productName = productName,
            serialNumber = "SN-$deviceId",
            driverType = "CP210x",
        )

        private val CANDIDATES =
            listOf(
                candidate(21, "LilyGO T-Beam Supreme", "LilyGO", 0x239F, 0x6F02),
                candidate(22, "Heltec Wireless Bridge V3", "Heltec Automation", 0x10C4, 0xEA60),
                candidate(23, "RAK4631 Discovery Kit", "RAK Wireless", 0x1915, 0x520E),
                candidate(24, "ESP32-S3 DevKitC-1", "Espressif", 0x303A, 0x1001),
                candidate(25, "Seeed T1000-A Tracker", "Seeed Studio", 0x2886, 0x8001),
                candidate(26, "USB Serial Adapter", null, 0x1A86, 0x7523),
            )

        /** `VerticalScrollAxisRange = 'ScrollAxisRange(value=…, maxValue=…)'` from the tree. */
        private val SCROLL_RANGE =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.]+)""")

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** `ComposeUiHarness`'s reserved window-frame tag; see `harnessWindowBounds`. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
