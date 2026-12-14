package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule

/**
 * Shared rig for the layer-C variants (harness plan §1/§4.6) of [IdentityQrCodeDialog].
 *
 * The dialog is a full-screen `Dialog` whose body is one scrolling `Column`
 * (`IdentityQrCodeDialogContent.kt:104-140`): display name, a fixed 280 dp QR image, the scan hint,
 * then the slot this issue owns — Share button, divider, and up to two `HashSection`s — followed by a
 * 32 dp `Spacer`. Everything below the app bar therefore lives behind one `verticalScroll`, and both
 * stress cases (font scale 2, short landscape) push that body past the viewport, so layer C here is
 * the scrolled contract: each control must be bringable *wholly* inside the region scrolled content
 * can rest in, and the deepest control must sit inside it at the end of the scroll with nothing left
 * below it.
 *
 * **Window.** `ComposeUiHarness.withWindowHeightDp` cannot be used: it establishes its frame around
 * the content it wraps, and this content is hosted in a window of its own (`Dialog`,
 * `usePlatformDefaultWidth = false`), outside the caller's layout tree. The rig therefore measures
 * the *dialog's own* window: the semantics root of the window that contains the display name, which
 * is also what [assertWithinWindow] walks to (`ComposeUiHarness.kt:297-306` follows
 * `SemanticsNode.parent` up to `isRoot`). [assertDialogWindowIsTheScreen] certifies that box before
 * any reachability claim, so the numbers below describe the screen the qualifier asked for and not a
 * taller window the dialog happened to get. The device shape comes from each runner's
 * `@Config(qualifiers = …)` (plan §2.1 item 3).
 *
 * **Band.** Containment is measured against the reachable band — the window narrowed to the body
 * `Column`'s own box, which starts below the app bar because the column carries the `Scaffold`'s
 * `paddingValues`. A row that slipped under the app bar still overlaps the window, so the window
 * alone cannot express "reachable" (`findings/assert-within-window-only-requires-overlap.md`; the
 * shared [assertWithinWindow] accepts any overlap and `ComposeUiHarness.kt` is Phase-0-owned, so the
 * strict four-edge version lives here, and both run).
 *
 * **Floors.** Because the body is a `Column` inside a scrolling column, a child squeezed out of the
 * remaining height still lies wholly inside the band, so every control also carries a measured size
 * floor (see [MIN_OPERABLE_HEIGHT_DP], [MIN_OPERABLE_WIDTH_DP] and the two text floors).
 *
 * **Tail.** The last-row claim is measured from the *control's* edge, never from the viewport foot,
 * and both of its terms are printed separately: the in-band distance from the deepest action's bottom
 * edge to the lowest rendered content node, and the distance still hidden under the viewport. The
 * scroll axis is branched on `maxValue > 0`, not on its presence — a `verticalScroll` column whose
 * content fits publishes the axis with zero extent (`WAVES.md` 130 audit datum,
 * `findings/tail-check-must-measure-from-control-edge-not-viewport.md`).
 *
 * **Scrolling** is the node's own `performScrollTo` plus the column's `ScrollBy` semantics action,
 * never injected swipes (`findings/robolectric-verticalscroll-scroll-execution.md`), with the delta
 * sign calibrated on the first step that moves the axis rather than assumed
 * (`findings/scrollby-delta-sign-at-scroll-start-looks-like-the-end.md`).
 *
 * The runners are `IdentityQrCodeDialogFontScaleTest` and `IdentityQrCodeDialogLandscapeTest` — one
 * class per file, so CI's filename-based shard discovery selects them (plan §0 rule 11).
 */
abstract class IdentityQrCodeDialogReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width the runner's device qualifier asks for; certified by [assertDialogWindowIsTheScreen]. */
    protected abstract val windowWidthDp: Dp

    /** Height the same qualifier asks for, before the status band the host subtracts. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the fullest dialog — both hashes present and a QR payload set, so the body is at its
     * tallest and every control exists — then certify its window. [wrapper] lets a runner re-wrap the
     * dialog (the font-scale variant does).
     */
    protected fun renderDialog(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        composeRule.setContent {
            ColumbaTheme {
                wrapper {
                    IdentityQrCodeDialog(
                        displayName = DISPLAY_NAME,
                        identityHash = IDENTITY_HASH,
                        destinationHash = DESTINATION_HASH,
                        qrCodeData = QR_PAYLOAD,
                        onDismiss = {},
                        onShareClick = {},
                    )
                }
            }
        }
        waitForQrBitmap()
        assertDialogWindowIsTheScreen()
    }

    /**
     * Publish [scale] as the font scale of the host window's `Resources` — the density source of every
     * window the activity opens after the call, the dialog's included.
     *
     * Robolectric exposes no font scale as a resource qualifier, and composition locals do not reach a
     * `Dialog` (see [assertDialogTextGrewAgainstUnscaledReference]), so this is the lever the font-scale
     * runner has; that same assertion is the proof that pulling it worked. Each test gets a fresh
     * activity and therefore fresh resources, so nothing has to be restored afterwards.
     */
    protected fun setHostWindowFontScale(scale: Float) {
        val resources = composeRule.activity.resources
        // Both doors, because which one a dialog window reads is not documented: the live
        // `Configuration` for a subtree that resolves `sp` from it, and `updateConfiguration` for the
        // display metrics whose `scaledDensity` the platform density of a new window is built from.
        resources.configuration.fontScale = scale
        val updated = Configuration(resources.configuration).apply { fontScale = scale }
        @Suppress("DEPRECATION")
        resources.updateConfiguration(updated, resources.displayMetrics)
    }

    /**
     * The dialog's own window, measured: it must be [windowWidthDp] wide — the qualifier's width is
     * not negotiable, since the wrapping of every label measured below depends on it — no taller than
     * [windowHeightDp], and not so much shorter that the frame being measured stopped being the screen
     * the qualifier asked for.
     */
    protected fun assertDialogWindowIsTheScreen(subject: String = DISPLAY_NAME) {
        val window = windowRect(subject)
        val measuredWidth = window.right - window.left
        val measuredHeight = window.bottom - window.top
        assertTrue(
            "the dialog window measured ${measuredWidth.value}x${measuredHeight.value}dp, which is not " +
                "${windowWidthDp.value}dp wide as this variant's qualifier asks: the containment numbers " +
                "below would describe a different screen",
            kotlin.math.abs(measuredWidth.value - windowWidthDp.value) <= CONTAINMENT_TOLERANCE_DP.value,
        )
        assertTrue(
            "the dialog window measured ${measuredHeight.value}dp tall, outside " +
                "${(windowHeightDp - MAX_WINDOW_INSET_SLACK_DP).value}..${windowHeightDp.value}dp for this " +
                "variant's ${windowWidthDp.value}x${windowHeightDp.value}dp qualifier: the reachability " +
                "claims below would be made against a window the user does not have",
            measuredHeight <= windowHeightDp && measuredHeight >= windowHeightDp - MAX_WINDOW_INSET_SLACK_DP,
        )
    }

    /**
     * The app bar's Close action at rest: the dialog's only dismissal control, painted outside the
     * scrolling body, so it must lie whole inside the window with no scroll driven at all.
     */
    protected fun assertCloseActionStaysInsideWindow() {
        val close =
            composeRule.onNode(
                hasClickAction() and
                    hasContentDescription(resText(R.string.identity_qr_close), substring = false),
            )
        assertFullyReachable(close, "'Close' app-bar action", inBand = false)
    }

    /**
     * The slot's Share button: the primary action of the dialog body, so it must be bringable wholly
     * into the reachable band and be operable in size, not merely overlap it.
     */
    protected fun assertShareActionReachable() {
        val share =
            composeRule.onNode(
                hasClickAction() and hasText(resText(R.string.identity_share_identity), substring = false),
            )
        assertReachable(share, "'Share Identity' button")
    }

    /**
     * Both hash copy actions, in tree order. They are the tail controls of the body: nothing clickable
     * sits below the second one, so they are what a growing body strands first.
     */
    protected fun assertCopyActionsReachable() {
        val copies =
            composeRule.onAllNodes(
                hasClickAction() and
                    hasContentDescription(resText(R.string.qr_composables_copy), substring = false),
            )
        copies.assertCountEquals(COPY_ACTION_COUNT)
        (0 until COPY_ACTION_COUNT).forEach { index ->
            assertReachable(copies[index], "copy action #$index")
        }
    }

    /**
     * The two hash rows themselves — the `Text` inside each `HashSection`'s surface — wholly inside the
     * band after being scrolled to. A hash is one unbroken 32/43-character token, so a row whose
     * allotted width collapsed would overflow the band rather than wrap, and four-edge containment on
     * unclipped bounds is what sees it. The rows are text, so they carry the text floors rather than
     * the control floors: a bodySmall line is 16 dp tall at 1x.
     */
    protected fun assertHashRowsReachable() {
        assertReachable(
            composeRule.onNode(hasText(IDENTITY_HASH, substring = false)),
            "identity hash row",
            heightFloor = MIN_TEXT_LINE_HEIGHT_DP,
            widthFloor = MIN_TEXT_LINE_WIDTH_DP,
        )
        assertReachable(
            composeRule.onNode(hasText(DESTINATION_HASH, substring = false)),
            "destination hash row",
            heightFloor = MIN_TEXT_LINE_HEIGHT_DP,
            widthFloor = MIN_TEXT_LINE_WIDTH_DP,
        )
    }

    /**
     * The body's deepest action inside the band at the end of the scroll, with nothing left under it.
     *
     * The action is found by geometry — the lowest clickable node in the dialog — so the claim survives
     * the slot growing a new tail. Only that node's own extent is required: `boundsInRoot` is clipped,
     * so a control the scroll has carried past the viewport measures an empty rect, which is the body
     * scrolling and not a collapsed layout, while a tail action with no extent would make every
     * containment below true of a node nobody can tap.
     *
     * The bound that follows is the control-edge form: the in-band distance from the action's own
     * bottom edge to the lowest rendered content node, plus the distance still hidden under the
     * viewport, printed as two separate terms because a large first term means the rig stopped short
     * while a large second term means content appeared below the tail. "Rendered content" is nodes that
     * publish text, an image description or an action ([rendersContent]); the layout boxes around them
     * are clipped to the viewport, so measuring them would make the term describe the viewport's foot
     * — the flaw `findings/tail-check-must-measure-from-control-edge-not-viewport.md` names.
     */
    protected fun assertDeepestActionIsTheTailAtTheEndOfTheScroll() {
        val column = requireSingleScrollColumn()
        scrollColumnToEnd(column)
        val nodes = dialogSubtree()
        val clickables = nodes.filter { it.config.contains(SemanticsActions.OnClick) }
        assertTrue(
            "the dialog composes no clickable node at all, so the tail claim would be vacuous",
            clickables.isNotEmpty(),
        )
        val deepest = clickables.reduce { a, b -> if (b.boundsInRoot.bottom > a.boundsInRoot.bottom) b else a }
        val deepestRect = deepest.boundsInRoot.toDpRect()
        assertTrue(
            "the dialog's deepest actionable node has no extent ($deepestRect), so it cannot be tapped " +
                "and the containment below would be a claim about a node the user cannot reach",
            deepestRect.bottom > deepestRect.top && deepestRect.right > deepestRect.left,
        )
        val band = reachableBand()
        assertTrue(
            "the deepest action of the dialog body ($deepestRect) is not wholly inside the reachable band " +
                "$band at the end of the scroll, so it cannot be operated whole in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            containedBy(band, deepestRect),
        )

        val lowestContent = nodes.filter(::rendersContent).maxOf { it.boundsInRoot.toDpRect().bottom }
        val hiddenBelow = hiddenBelowViewportDp(column)
        val inBandBelow = (lowestContent - deepestRect.bottom).coerceAtLeast(0.dp)
        assertTrue(
            "after scrolling the dialog body to its end, ${inBandBelow.value}dp of rendered content lies " +
                "below the deepest action ($deepestRect) inside the band and ${hiddenBelow.value}dp more " +
                "under the viewport (${axisDescription(column)}): something hides below the dialog's tail " +
                "row in this ${windowWidthDp.value}x${windowHeightDp.value}dp window",
            inBandBelow + hiddenBelow <= MAX_CONTENT_BELOW_TAIL_ACTION_DP,
        )
    }

    /**
     * Non-vacuity for the font-scale runner: the text whose containment the other tests measured really
     * is the enlarged text, and not a 1x layout that survived because Robolectric's legacy renderer
     * stubs `Paint.measureText` (plan §2.1 item 1) or because the scale never reached the dialog.
     *
     * The comparison is against the same `headlineMedium` line rendered inline in the host window at a
     * pinned 1x density. It cannot be a second dialog: a `Dialog`'s content is composed by an
     * `AndroidComposeView` belonging to the dialog's own window, and that view re-publishes the platform
     * locals — `LocalDensity` among them — from its window's `Resources`, so wrapping a `Dialog` in
     * `WithFontScale` leaves its content at the host size. Measured, not assumed: with
     * `WithFontScale(2f)` around this dialog the display-name line measured 36.0dp — exactly the
     * unscaled `headlineMedium` height — and this assertion failed with the two Share buttons identical
     * at 40.0dp. [setHostWindowFontScale] is what moves a dialog, and the assertion below is what shows
     * it moved.
     *
     * The ruler is a single `headlineMedium` line, so the claim is ordering on both axes — taller *and*
     * wider than the inline 1x line — never a multiple: the framework's font-scale table is non-linear
     * and `2f` renders at an effective ~1.7x (plan §2.1 item 2). Width belongs in the claim because the
     * two labels are different strings: enlarged text is wider, while wrapped text is only taller, and
     * [assertDialogWindowIsTheScreen] runs first so the dialog's frame is the qualified one.
     */
    protected fun assertDialogTextGrewAgainstUnscaledReference(
        scaled: @Composable (@Composable () -> Unit) -> Unit
    ) {
        composeRule.setContent {
            ColumbaTheme {
                unscaledReferenceLabel()
                dialogIn(SCALED_SUBJECT, scaled)
            }
        }
        waitForQrBitmap()
        assertDialogWindowIsTheScreen(SCALED_SUBJECT)
        val reference = textBoundsOf(UNSCALED_SUBJECT)
        val dialog = textBoundsOf(SCALED_SUBJECT)
        val referenceHeight = reference.bottom - reference.top
        val referenceWidth = reference.right - reference.left
        val dialogHeight = dialog.bottom - dialog.top
        val dialogWidth = dialog.right - dialog.left
        assertTrue(
            "the dialog's '$SCALED_SUBJECT' line measured ${dialogHeight.value}dp x ${dialogWidth.value}dp " +
                "while the same headlineMedium style rendered inline at a pinned 1x density measured " +
                "${referenceHeight.value}dp x ${referenceWidth.value}dp: the containment checks of this " +
                "runner would then be characterizing a 1x dialog, not the large-font one it claims to " +
                "measure",
            dialogHeight > referenceHeight && dialogWidth > referenceWidth,
        )
    }

    @Composable
    private fun dialogIn(
        displayName: String,
        wrapper: @Composable (@Composable () -> Unit) -> Unit,
    ) {
        wrapper {
            IdentityQrCodeDialog(
                displayName = displayName,
                identityHash = IDENTITY_HASH,
                destinationHash = DESTINATION_HASH,
                qrCodeData = QR_PAYLOAD,
                onDismiss = {},
                onShareClick = {},
            )
        }
    }

    /**
     * The display-name style of the body, at the host window's *un*scaled density: the ruler
     * [assertDialogTextGrewAgainstUnscaledReference] measures the dialog against. Pinning it works here
     * and only here, because this node is not dialog-hosted, so the composition local is honored.
     */
    @Composable
    private fun unscaledReferenceLabel() {
        val host = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = host.density, fontScale = 1f),
            content = {
                Text(
                    text = UNSCALED_SUBJECT,
                    style = MaterialTheme.typography.headlineMedium,
                )
            },
        )
    }

    // ---------------------------------------------------------------- machinery

    /**
     * Scroll the node into view when anything still lies below the viewport, then require it whole
     * inside the reachable band, whole inside the window, and large enough to operate. The shared
     * [assertWithinWindow] runs too: it is what the plan prescribes, and it measures the clipped bounds
     * that the containment checks deliberately skip.
     */
    private fun assertReachable(
        node: SemanticsNodeInteraction,
        label: String,
        heightFloor: Dp = MIN_OPERABLE_HEIGHT_DP,
        widthFloor: Dp? = MIN_OPERABLE_WIDTH_DP,
    ) {
        node.assertExists("the $label must be composed for reachability to mean anything")
        val column = requireSingleScrollColumn()
        if (hiddenBelowViewportDp(column) > 0.dp) {
            node.performScrollTo()
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, node)
        }
        assertFullyReachable(node, label, heightFloor = heightFloor, widthFloor = widthFloor)
    }

    private fun assertFullyReachable(
        node: SemanticsNodeInteraction,
        label: String,
        inBand: Boolean = true,
        heightFloor: Dp = MIN_OPERABLE_HEIGHT_DP,
        widthFloor: Dp? = MIN_OPERABLE_WIDTH_DP,
    ) {
        assertWithinWindow(node)
        if (inBand) {
            assertContained(node, reachableBand(), label, "reachable band")
        }
        assertContained(node, windowRect(), label, "dialog window")
        assertOperableExtent(node, label, heightFloor, widthFloor)
    }

    /**
     * Flick the body to its end, judged by the axis rather than by movement: while distance remains, a
     * step that fails to advance the axis means [advanceSign] points the wrong way for this Compose
     * version, so it is reversed and the same distance retried. Two steps that move nothing end the
     * loop, so a tail no scroll position can reach still fails on the containment that follows, with
     * the residual in the message.
     */
    private fun scrollColumnToEnd(column: SemanticsNodeInteraction) {
        val stepPx = SCROLL_STEP_DP.value * density()
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS && stalled < 2 && hiddenBelowViewportDp(column) > SCROLL_END_TOLERANCE_DP) {
            val before = scrollOffset() ?: 0f
            column.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, advanceSign * stepPx) }
            composeRule.waitForIdle()
            steps++
            if ((scrollOffset() ?: 0f) - before > 0f) {
                stalled = 0
            } else {
                if (hiddenBelowViewportDp(column) > SCROLL_END_TOLERANCE_DP) {
                    advanceSign = -advanceSign
                }
                stalled++
            }
        }
    }

    /** Close the distance `performScrollTo` leaves, in bounded steps, in the direction measured. */
    private fun scrollUntilInsideBand(
        column: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
    ) {
        val stepPx = SCROLL_STEP_DP.value * density()
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS) {
            val band = reachableBand()
            val bounds = node.getUnclippedBoundsInRoot()
            if (containedBy(band, bounds)) {
                return
            }
            val wanted = if (bounds.bottom > band.bottom) 1f else -1f
            val before = scrollOffset() ?: 0f
            column.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, wanted * advanceSign * stepPx) }
            composeRule.waitForIdle()
            steps++
            val moved = (scrollOffset() ?: 0f) - before
            when {
                moved == 0f -> stalled++
                (moved > 0f) != (wanted > 0f) -> advanceSign = -advanceSign
                else -> stalled = 0
            }
            if (stalled >= 2) {
                return
            }
        }
    }

    /** The band scrolled content can rest in: the dialog window narrowed to the body column's box. */
    private fun reachableBand(): DpRect {
        val window = windowRect()
        val scroller = requireSingleScrollColumn().getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    /**
     * Distance still under the viewport, in dp. Zero when the column publishes no axis at all, and
     * zero when it publishes one with zero extent: a `verticalScroll` column whose content fits keeps
     * the axis with `maxValue = 0`, so branching on presence rather than extent would call a card that
     * fits a scrolled one.
     */
    private fun hiddenBelowViewportDp(column: SemanticsNodeInteraction): Dp {
        val config = column.fetchSemanticsNode("dialog body scroll column").config
        if (!config.contains(AXIS_KEY)) {
            return 0.dp
        }
        val axis = config[AXIS_KEY]
        if (axis.maxValue() <= 0f) {
            return 0.dp
        }
        return ((axis.maxValue() - axis.value()) / density()).dp.coerceAtLeast(0.dp)
    }

    /** The axis spelled out, for the tail assertion's message. */
    private fun axisDescription(column: SemanticsNodeInteraction): String {
        val config = column.fetchSemanticsNode("dialog body scroll column").config
        if (!config.contains(AXIS_KEY)) {
            return "no scroll axis published"
        }
        val axis = config[AXIS_KEY]
        return "axis ${(axis.value() / density())}dp of ${(axis.maxValue() / density())}dp"
    }

    /** The column's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? {
        val config = requireSingleScrollColumn().fetchSemanticsNode("dialog body scroll column").config
        return if (config.contains(AXIS_KEY)) config[AXIS_KEY].value() else null
    }

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version
     * reads the delta as the gesture instead (whose positive direction moves content back). Calibrated
     * on the first step that moves the axis, so a layer-C failure means "this layout strands a
     * control", never "compose-ui-test changed a sign convention".
     */
    private var advanceSign = -1f

    private fun requireSingleScrollColumn(): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        val found = columns.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column in the dialog, found $found: the containment checks " +
                "below would not know which viewport to measure against",
            found == 1,
        )
        return columns[0]
    }

    /** Every semantics node of the window showing [DISPLAY_NAME]. */
    private fun dialogSubtree(): List<SemanticsNode> = dialogSubtreeOf(windowRootFor(DISPLAY_NAME))

    private fun dialogSubtreeOf(root: SemanticsNode): List<SemanticsNode> {
        val seen = mutableListOf(root)
        var index = 0
        while (index < seen.size) {
            seen += seen[index].children
            index++
        }
        return seen
    }

    /** The root of the window showing [subject] — the box that window occupies. */
    private fun windowRootFor(subject: String): SemanticsNode {
        val matches = composeRule.onAllNodes(hasText(subject, substring = false)).fetchSemanticsNodes()
        assertTrue(
            "expected exactly one node with the subject text '$subject', found ${matches.size}: the rig " +
                "could not tell which dialog window to measure",
            matches.size == 1,
        )
        var node = matches.first()
        while (!node.isRoot) {
            node = node.parent ?: break
        }
        assertTrue(
            "walking up from '$subject' never reached a window root, so the node is not hosted in one",
            node.isRoot,
        )
        return node
    }

    private fun windowRect(subject: String = DISPLAY_NAME): DpRect =
        windowRootFor(subject).boundsInRoot.toDpRect()

    /**
     * The unclipped box of the one node publishing exactly [text]. Located by published text rather than
     * by tree position, so the measurement survives anything else the body grew.
     */
    private fun textBoundsOf(text: String): DpRect {
        val node = composeRule.onNode(hasText(text, substring = false))
        node.assertExists("exactly one node should publish '$text' for the comparison to have a ruler")
        // `getUnclippedBoundsInRoot` already answers in dp, unlike `SemanticsNode.boundsInRoot`.
        return node.getUnclippedBoundsInRoot()
    }

    /**
     * Whether this node renders something a user reads, sees or taps. The boxes around such nodes — the
     * scrolling column, the `Scaffold`'s inner column — publish only layout or scroll semantics and are
     * clipped to the viewport, so counting them as content would report the viewport's own bottom edge
     * as the bottom of the dialog (the flaw
     * `findings/tail-check-must-measure-from-control-edge-not-viewport.md` names).
     */
    private fun rendersContent(node: SemanticsNode): Boolean =
        node.config.contains(SemanticsProperties.Text) ||
            node.config.contains(SemanticsProperties.ContentDescription) ||
            node.config.contains(SemanticsActions.OnClick)

    private fun assertContained(
        node: SemanticsNodeInteraction,
        container: DpRect,
        label: String,
        containerName: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' measures ${(bounds.bottom - bounds.top).value}dp tall and " +
                "${(bounds.right - bounds.left).value}dp wide at $bounds, which is not wholly inside the " +
                "$containerName $container: this action cannot be operated whole in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            containedBy(container, bounds),
        )
    }

    private fun containedBy(
        container: DpRect,
        bounds: DpRect,
    ): Boolean =
        bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
            bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
            bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
            bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP

    /**
     * The control's own extent on both axes. Containment alone is not enough: once the rows above have
     * consumed the band, the host `Column` measures the next child against the height left, which
     * leaves a control wholly inside the window with nothing left to press — and a label squeezed into
     * a column of glyphs is invisible to four-edge containment of any kind.
     */
    private fun assertOperableExtent(
        node: SemanticsNodeInteraction,
        label: String,
        heightFloor: Dp,
        widthFloor: Dp?,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $heightFloor there is nothing to press, even " +
                "though a squeezed box still lies wholly inside the window",
            height >= heightFloor,
        )
        if (widthFloor == null) {
            return
        }
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $widthFloor its label has been squeezed into a " +
                "column of glyphs, which four-edge containment cannot see",
            width >= widthFloor,
        )
    }

    /** The QR bitmap is generated off the Compose test clock, so wait for the loaded image node. */
    private fun waitForQrBitmap() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule
                .onAllNodes(
                    hasContentDescription(resText(R.string.qr_composables_qr_code), substring = false),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    /** Display density, for reading the pixel-valued axis and raw node bounds beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private fun Rect.toDpRect(): DpRect {
        val d = density()
        return DpRect(left.dpFromPx(d), top.dpFromPx(d), right.dpFromPx(d), bottom.dpFromPx(d))
    }

    private fun Float.dpFromPx(d: Float): Dp = (this / d).dp

    companion object {
        /** The fixed identity fixture of this issue; identical to the layer-A and layer-B files. */
        protected const val DISPLAY_NAME = "Alice"
        protected const val IDENTITY_HASH = "7f3a9c11d0e4b28a5c6d7e8f90123456"
        protected const val DESTINATION_HASH = "lxa5demo0lxdst0000000000000000000000000000"
        protected const val QR_PAYLOAD = "columba:identity:7f3a9c11d0e4b28a5c6d7e8f90123456"

        /** Distinct display names for the two-dialog non-vacuity check, so windows are tellable. */
        protected const val UNSCALED_SUBJECT = "Unscaled Subject"
        protected const val SCALED_SUBJECT = "Scaled Subject"

        /** The scroll axis the body column publishes (`VerticalScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * How much shorter than the qualifier's height the dialog window may measure and still be the
         * screen this variant claims: the host's status band is the only legitimate subtraction, and it
         * is 56 dp on the runner shape `w411dp-h891dp` reports for a composition root. A window 80 dp
         * shorter than asked for is a different screen, and the reachability numbers would describe it.
         */
        private val MAX_WINDOW_INSET_SLACK_DP = 80.dp

        /**
         * Below every control's natural height and far above the zero a control squeezed out of the
         * band's remaining height collapses to. Measured on this rig: the Close action and both copy
         * actions are 48 dp `IconButton`s, and the Share button is 40 dp at 1x and taller at 2x.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * The sideways floor, applied to the Share button and to both copy actions. A copy action is a
         * 48 dp icon button at the end of a `Row` whose hash text carries `weight(1f)`
         * (`QrCodeComposables.kt:273-291`) — the shape that squeezes its last child sideways, landing at
         * 34.5 dp in `findings/bottom-navigation-card-chip-row-squeezes-at-large-font.md`. Floored at
         * half the measured 48 dp, so a collapsed button still reddens without reddening a legitimate
         * translation.
         */
        private val MIN_OPERABLE_WIDTH_DP = 24.dp

        /**
         * The hash rows are text, not controls, so they carry their own pair: a bodySmall line measures
         * ~16 dp at 1x and ~27 dp at 2x on this rig, so the floor sits under one unscaled line and
         * still reddens a row a layout change collapsed to nothing.
         */
        private val MIN_TEXT_LINE_HEIGHT_DP = 8.dp

        /** Companion width floor for [MIN_TEXT_LINE_HEIGHT_DP]; see [assertHashRowsReachable]. */
        private val MIN_TEXT_LINE_WIDTH_DP = 24.dp

        /**
         * Rendered content the tail check tolerates below the deepest action at the end of the scroll:
         * the tail `HashSection`'s own 12 dp inner padding, which is all of the body's content that can
         * legitimately sit below its last control — the body's 24 dp padding and the `Spacer(32.dp)`
         * under the slot carry no semantics, so they are not nodes and are not counted here. Set well
         * below any real row: a row inserted under the tail adds its own height to this term.
         */
        private val MAX_CONTENT_BELOW_TAIL_ACTION_DP = 40.dp

        /** How many copy actions the fullest state composes (one per `HashSection`). */
        private const val COPY_ACTION_COUNT = 2

        /** Flick size for the scroll loops, in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on the scroll loops: several times more than this body needs at any tested window. */
        private const val MAX_SCROLL_STEPS = 160

        /** How far in dp the tail loop still treats the column as "not at its end". */
        private val SCROLL_END_TOLERANCE_DP = 1.dp
    }
}
