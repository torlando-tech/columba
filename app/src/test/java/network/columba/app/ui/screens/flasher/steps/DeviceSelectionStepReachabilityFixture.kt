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
import androidx.compose.ui.semantics.SemanticsActions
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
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
 * (otherwise the per-row checks below would pass without ever scrolling), and the final row must be
 * shown to end the content from the END of the scroll — the list is driven until its axis stops
 * moving, and the distance from that row's bottom edge to the foot of the list viewport is then
 * bounded, in dp measured there, by what this variant's window leaves under the deepest row
 * ([assertLastCandidateRestsAtTheScrollEnd]). A lazy list's `maxValue` is extrapolated from the items
 * it has measured, so that measured distance — not a remainder read off the axis at wherever the
 * reveal happened to stop — is what means something on this host. Injected swipes are not used at all
 * (see the finding `robolectric-verticalscroll-scroll-execution.md`).
 */
abstract class DeviceSelectionStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * How far this variant's window may separate the last candidate row's bottom edge from the foot of
     * the list viewport at the end of the scroll: what
     * [assertLastCandidateRestsAtTheScrollEnd] measures there on unmutated code, plus 8dp of slack. The
     * measurement is at or below zero, so this bound is slack and nothing else: the device list
     * publishes no `contentPadding` and carries no tail spacer, so the deepest candidate's own bottom
     * edge is the content's last pixel and lands on the foot, ± the px→dp rounding of two independently
     * computed edges — far below the 48dp one-step ceiling. Each variant declares its own number, the way
     * the merged settings-card fixtures do, so a change in one window stays that variant's measurement.
     */
    protected abstract val maxTailBelowLastRowDp: Dp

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
        val deepestName = requireNotNull(CANDIDATES.last().productName)
        assertLastCandidateRestsAtTheScrollEnd(
            node = composeRule.onNode(hasClickAction() and hasText(deepestName, substring = false)),
            label = deepestName,
        )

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
        val viewport = listViewport()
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
     * The last candidate's row ends the list's content, measured AT the end of the scroll instead of
     * from wherever `performScrollToNode` stopped, and bounded by [maxTailBelowLastRowDp] rather than
     * by one screenful (the shape this fixture had until the tail-bound sweep; sweep Group B, where a
     * hidden row of anything up to the viewport height — here, the whole list — passed).
     *
     * Why this host cannot use the two-term sum the settings-card fixtures use, `band.bottom −
     * control.bottom` plus the axis remainder `maxValue − value`: this host is a `LazyColumn`, and a
     * lazy list's `maxValue` is EXTRAPOLATED — it is predicted from the item heights measured so far,
     * so `maxValue − value` is an estimate of unmeasured content rather than a distance a layout
     * produced (the 115 lesson, `findings/offline-map-region-card-taller-than-short-landscape-band.md`).
     * Adding a measured dp term to that estimate bounds nothing soundly: the estimate's error is a
     * function of which items the reveal happened to compose, and it shrinks toward zero exactly when
     * the reveal clamps, which is the case the 130 datum shows is blind to a row of any size.
     *
     * The cheaper contract that is sound: drive the list to its end, where every item under the control
     * has been laid out and the axis has clamped, prove the axis reports that end, and measure what is
     * left — the distance from the control's bottom edge to the band foot. At the end of a scroll the
     * content's last pixel rests on the foot, so that distance is the content below the control. It is
     * bounded by one 48 dp flick, the distance the reveal advances per step, because below that size a
     * row is chrome the reveal walks over rather than content it has to find.
     */
    private fun assertLastCandidateRestsAtTheScrollEnd(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val (value, max) = driveListToEnd()
        val viewport = listViewport()
        val rowBottom = node.getUnclippedBoundsInRoot().bottom
        val belowRowDp = viewport.bottom - rowBottom
        assertTrue(
            "at the end of the scroll (axis $value of $max px) device row '$label' ends at y=" +
                "${rowBottom.value} while the list viewport ends at y=${viewport.bottom.value}: " +
                "${belowRowDp.value}dp of content lies below the deepest candidate, where at most " +
                "$maxTailBelowLastRowDp may separate it from the end of the list in this window — a row " +
                "of its own is what the old one-screenful bound let the list hide under the last device",
            belowRowDp <= maxTailBelowLastRowDp,
        )
    }

    /**
     * Flick the list to the end of its content and return its published axis as `(value, maxValue)` in
     * px. The end is recognised the only way compose-ui-test 1.11.2 allows — the axis refusing to move
     * (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`) — and the axis
     * is returned rather than ignored, because a tail claim measured before the scroll finished is no
     * tail claim at all.
     *
     * The sign of a `ScrollBy` delta is learned inside the loop instead of by the two-way probe the
     * settings-card fixtures use: this loop starts at the end of the last reveal, and a control already
     * at the end of its range answers a forward flick with `0` — which is also exactly what a wrong sign
     * looks like there, so a probe cannot tell the two apart from this position. A flick that moves the
     * axis the wrong way flips the working direction instead, and a loop that ends short of `maxValue`
     * fails on the gate below rather than reporting a mid-content position as the end.
     */
    private fun driveListToEnd(): Pair<Float, Float> {
        val list = composeRule.onNode(hasScrollAction())
        val stepPx = SCROLL_STEP_DP.value * density()
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS && stalled < STALLS_AT_SCROLL_END) {
            val axis = requireScrollAxis()
            if (axis.maxValue() - axis.value() <= AT_SCROLL_END_TOLERANCE_PX) {
                break
            }
            val before = axis.value()
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, advanceSign * stepPx) }
            composeRule.waitForIdle()
            steps++
            val after = scrollAxis()?.value() ?: before
            when {
                after > before -> stalled = 0
                after < before -> {
                    advanceSign = -advanceSign
                    stalled = 0
                }
                else -> stalled++
            }
        }
        val axis = requireScrollAxis()
        val max = axis.maxValue()
        assertTrue(
            "the device list's axis reads maxValue=$max at the end of the flick loop: with zero extent " +
                "the viewport foot is all empty band and a control-edge measurement against it reddens " +
                "correct code (130 datum), so this claim needs the positive scroll range " +
                "assertActionsReachable requires before scrolling",
            max > 0f,
        )
        val value = axis.value()
        assertTrue(
            "the flick loop stopped at $value of $max px instead of the end of the device list, so " +
                "'${CANDIDATES.size}' candidates were measured somewhere in the middle of the content: " +
                "a tail claim needs the scroll end",
            max - value <= AT_SCROLL_END_TOLERANCE_PX,
        )
        return value to max
    }

    /** The device list's published `VerticalScrollAxisRange`, or null when it publishes none. */
    private fun scrollAxis() =
        composeRule
            .onNode(hasScrollAction())
            .fetchSemanticsNode("device list viewport")
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)

    /** [scrollAxis] or a failure naming the missing property: both scroll loops need the axis to run at all. */
    private fun requireScrollAxis() =
        requireNotNull(scrollAxis()) {
            "the device list publishes no vertical scroll axis, so there is no scroll end to measure " +
                "this tail claim at"
        }

    /**
     * The viewport the list shows its rows in — the same box [assertFullyWithinViewport] holds every
     * row inside, so the tail measurement and the containment checks measure one rectangle.
     */
    private fun listViewport(): DpRect = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()

    /**
     * `+1` when a positive `ScrollBy` delta advances the list toward its end, `-1` when this version
     * reads the delta as the gesture instead. Flipped by [driveListToEnd] on the first flick that moves
     * the axis the wrong way, never assumed: a layer-C failure must mean "this layout strands a row",
     * never "compose-ui-test changed a sign convention".
     */
    private var advanceSign = -1f

    /** Screen density: the axis and the `ScrollBy` delta are px, the bounds helper returns dp. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources
            .displayMetrics
            .density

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

        /**
         * One flick of the reveal loop, in dp of the runner's density: the step the tail bound is
         * expressed in, so the bound's unit and the reveal's unit are the same number.
         */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on the flick loop: more than this list needs at any tested window size. */
        private const val MAX_SCROLL_STEPS = 60

        /** The flick loop stops once the axis has failed to move across this many flicks in a row. */
        private const val STALLS_AT_SCROLL_END = 2

        /**
         * A scroll counts as finished once the axis `value` is within this many px of its maximum: the
         * axis is pixel-quantised, so a fraction of a pixel is rounding rather than content nobody can
         * reach.
         */
        private const val AT_SCROLL_END_TOLERANCE_PX = 2f

        /** `ComposeUiHarness`'s reserved window-frame tag; see `harnessWindowBounds`. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
