package network.columba.app.test

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import org.junit.Assert.assertTrue

// Shared primitives for the UI extraction equivalence harness
// (`.scratch/ui-extraction-harness/plan-harness.md` §2).
//
// Characterization tests record a screen's semantics tree, its interaction
// contract, and its on-screen reachability. All three must be recorded under a
// reproducible rendering condition, otherwise a "passing" before/after diff only
// proves the test ran on the display it was written for. These helpers set that
// condition: an explicit font scale, an explicit short window, and an assertion
// that a node is actually inside it.
//
// Test-only: nothing here may be referenced from `app/src/main`.

/**
 * Width the [withWindowHeightDp] window uses, in dp — the landscape half of the
 * "short and wide" (~640x320dp) condition the plan pins.
 */
private const val HARNESS_WINDOW_WIDTH_DP = 640

/**
 * A phone-portrait window in dp: 411 is the viewport width a Pixel-class phone reports, which is where
 * text wraps and a chip row squeezes (issue 108 measured a label at 53.5dp→91dp between widths, issue
 * 120 a filter chip at 34.5dp wide) — neither is observable through the 640dp [HARNESS_WINDOW_WIDTH_DP].
 */
private const val PHONE_WINDOW_WIDTH_DP = 411

/** Nominal portrait height matching [PHONE_WINDOW_WIDTH_DP]; see [withPhoneWindow]. */
private const val PHONE_WINDOW_HEIGHT_DP = 891

/**
 * Slack for comparing two edges that were each converted from pixels independently: one pixel is 0.5dp
 * at xhdpi, so two edges computed by different paths from one unchanged rect can differ by that much.
 */
private val WINDOW_FIT_TOLERANCE_DP = 0.5.dp

/**
 * Tag on the node whose bounds define the window for [assertWithinWindow] — the only way a node
 * interaction can recognize the frame [withWindowHeightDp] or [withPhoneWindow] established. Tests must
 * not reuse it for their own nodes; a rig that has to measure the frame itself references this constant
 * instead of restating the string (the ~20 merged fixtures each restate it, issue 141).
 */
internal const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

/**
 * Renders [content] with every sp size resolved at [scale], regardless of the
 * host display's font scale.
 *
 * Both sources are overridden on purpose: components resolve `sp` through
 * [LocalDensity], while anything that reads `Configuration.fontScale` directly
 * (or copies it into its own sizing decision) would otherwise keep the host
 * value and disagree with the density inside a single composition.
 *
 * [scale] is handed to the framework unchanged, and the framework then applies
 * Android's non-linear font-scale table when turning sp into px: on this
 * Compose version `scale = 2f` renders at an effective ~1.7x. That is the curve
 * a real device uses at font scale 2, so characterize with ordering (larger
 * than the 1f rendering) rather than a linear multiple of the unscaled size.
 */
@Composable
fun WithFontScale(
    scale: Float,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    CompositionLocalProvider(
        LocalDensity provides Density(density = density.density, fontScale = scale),
        LocalConfiguration provides Configuration(configuration).apply { fontScale = scale },
        content = content,
    )
}

/**
 * The subtree rooted at this node as text — the recorded shape of a screen for
 * characterization tests. Volatile debug values are stripped: node ids
 * (`Node #17`), position (`at (x, y) px`) and size (`size: W x Hpx`) differ
 * between otherwise identical compositions, and a semantics value that is a live
 * object — a `LazyRow`'s clip shape, a Material `Switch`'s autofill data — carries
 * an identity hash that differs per JVM. What remains is structure, semantics
 * properties and text — stable across runs and diffable in review.
 */
fun SemanticsNodeInteraction.snapshotTree(): String = printToString().sanitizeSnapshot()

/**
 * The sanitized semantics tree of every window the rule shows, joined by blank
 * lines, so `ModalBottomSheet`, `Dialog` and `Popup` content can be characterized too.
 *
 * Those components host their content in a compose root of its own, so `onRoot()`
 * matches several nodes and refuses to resolve: a sheet screen cannot be snapshotted
 * through a single-root interaction at all, and the content worth pinning - the
 * sheet's own labels and actions - is exactly what lives in the extra window.
 *
 * The order of the blocks is neither creation nor z-order: popup hosting order is a
 * Compose implementation detail, and a golden that followed it would drift when the
 * framework changed. The per-window blocks are therefore sorted by their own
 * snapshot text, which makes the join a function of the trees alone. A test that
 * means one particular window should match a node inside it and use
 * [SemanticsNodeInteraction.snapshotTree] instead.
 *
 * Enumerating the windows is also the seam for behaviour that belongs to the window
 * rather than the composition - a scrim tap that fires `onDismiss`, the dim layer
 * behind a sheet - which no single-root interaction can reach.
 */
fun SemanticsNodeInteractionsProvider.snapshotAllWindows(): String {
    val roots = onAllNodes(isRoot())
    return (0 until roots.fetchSemanticsNodes().size)
        .map { index -> roots[index].snapshotTree() }
        .sorted()
        .joinToString("\n\n")
}

private val NODE_HEADER = Regex("""^([ |`-]*Node)( #\d+)? at \([^()]*\)px""")

/**
 * A JVM object identity, spelled the way `Object.toString()` spells it: a lower-case
 * package, a class name that starts upper-case, `@`, then the hash —
 * `Integer.toHexString` of an int, so lower-case and unpadded, never more than 8
 * digits. Requiring that shape, not just a dot, is what keeps stable strings out:
 * `user@deadbeef` and `alice.smith@deadbeef` both look like an identity at a glance
 * and neither is a class. Every object the printer emits carries its package, so
 * tightening costs nothing real. The lookahead refuses a match inside a longer hex
 * run.
 */
private val IDENTITY_HASH =
    Regex(
        """[a-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)*\.[A-Z][A-Za-z0-9_$]*@[0-9a-fA-F]{1,8}(?![0-9a-fA-F])""",
    )

/** Written in place of an identity hash, so two JVMs produce one golden. */
private const val IDENTITY_PLACEHOLDER = "@<id>"

private const val QUOTE = '\''

/** The field `printToString` records a `testTag` in (`Tag: '…'`); it locates nodes. */
private const val TAG_FIELD = "Tag: "

/**
 * Removes the per-run volatile fragments [printToString] emits. Node header lines
 * are rewritten only in their id + bounds part: any suffix after the bounds (e.g.
 * a `tag: '…'` field) is kept, and property lines (`Text = '…'`, tags) keep their
 * content, so real content that happens to look like a node id survives into the
 * golden. The remainder of every line then goes through [normalizeIdentityHashes].
 */
private fun String.sanitizeSnapshot(): String =
    lines()
        .joinToString("\n") { line ->
            val header = NODE_HEADER.find(line)
            val withoutHeader =
                if (header == null) line else header.groupValues[1] + line.substring(header.range.last + 1)
            withoutHeader
                .trimEnd()
                .trimEnd(',')
                .trimEnd()
                .normalizeIdentityHashes()
        }

/**
 * Replaces JVM object identity hashes with [IDENTITY_PLACEHOLDER]. Compose's debug
 * printer emits live objects verbatim — `Shape =
 * 'androidx.compose.foundation.HorizontalScrollableClipShape@4f44952c'` for any
 * `LazyRow`, `FillableData = '…AndroidFillableData@…'` for a Material `Switch` —
 * and that hash differs per JVM, so an unchanged screen would otherwise drift
 * against its golden on the next run.
 *
 * The scope is deliberately narrow, because rendered text may legitimately contain
 * an `@`: a token is rewritten only where it cannot be content — outside a quoted
 * value, or as the entire content of one in the exact `package.Class@hex` shape, and
 * never inside a `Tag:` field, whose value is how a harness test locates the node.
 * User text is printed as a bracketed list inside the quotes (`Text =
 * '[user@deadbeef]'`), so addresses, handles, on-screen debug strings and node
 * locators survive byte-for-byte, and a bare string value that merely happens to have
 * a dot and hex after the `@` (`alice.smith@deadbeef`) is not class-shaped either.
 */
private fun String.normalizeIdentityHashes(): String {
    if (!IDENTITY_HASH.containsMatchIn(this)) return this
    val out = StringBuilder(length)
    var cursor = 0
    while (cursor < length) {
        val open = indexOf(QUOTE, cursor)
        if (open < 0) {
            out.appendRewrittenOutsideQuotes(this, cursor, length)
            cursor = length
        } else {
            out.appendRewrittenOutsideQuotes(this, cursor, open)
            // Values print to end-of-line, so the closing quote is the LAST one:
            // a greedy close stops apostrophes inside rendered text (`[owner's …]`)
            // from slicing the value open and letting its tail be rewritten as
            // outside-quotes content.
            val close = lastIndexOf(QUOTE)
            if (close <= open) {
                out.append(this, open, length)
                cursor = length
            } else {
                val quoted = substring(open + 1, close)
                val rewrite = !isTagValue(open) && IDENTITY_HASH.matches(quoted)
                out.append(QUOTE)
                out.append(if (rewrite) quoted.withoutIdentityHash() else quoted)
                out.append(QUOTE)
                cursor = close + 1
            }
        }
    }
    return out.toString()
}

/** True when the quote at [open] opens a `Tag:` value, which must stay verbatim. */
private fun String.isTagValue(open: Int): Boolean = open >= TAG_FIELD.length && startsWith(TAG_FIELD, open - TAG_FIELD.length)

/** Appends `source[from, to)`, which lies outside any quoted value. */
private fun StringBuilder.appendRewrittenOutsideQuotes(
    source: String,
    from: Int,
    to: Int,
) {
    append(IDENTITY_HASH.replace(source.substring(from, to)) { match -> match.value.withoutIdentityHash() })
}

/** Keeps the class name, replaces the hash with [IDENTITY_PLACEHOLDER]. */
private fun String.withoutIdentityHash(): String = substringBeforeLast('@') + IDENTITY_PLACEHOLDER

/**
 * Renders [content] inside a fixed short window of [HARNESS_WINDOW_WIDTH_DP] x
 * [dp] dp, so content that overflows a small screen actually overflows the
 * window rather than the tall test viewport.
 *
 * Prefer [withPhoneWindow] with [assertHarnessWindowFitsViewport] for new characterization work (issue
 * 141): the 640dp width is wider than any phone, so the wrapping and sideways-squeeze failures layer C
 * exists to catch are invisible through it, and nothing here notices when the frame it draws is taller
 * than the viewport — the window issue 110 recorded measured y=-28..863 in an 835dp viewport. Merged
 * tests recorded their numbers through this frame, so it stays exactly as it is.
 *
 * The window is a layout frame, not a real display: [assertWithinWindow]
 * measures against the frame's bounds. [LocalConfiguration] is republished with
 * matching `screenWidthDp`/`screenHeightDp` so screens that branch on window
 * size see the same short window they are being tested against.
 *
 * Robolectric caveat: a JUnit rule cannot resize the host activity's window
 * from inside the composition, and setting real window bounds through
 * Robolectric's shadows is not reliable on 4.16.1 (the Compose test rule's
 * activity is re-launched per test and its metrics are recomputed from the
 * resource qualifiers). Classes that additionally need the *device* to report a
 * short screen — for example the landscape characterization classes — pin that
 * with `@Config(qualifiers = "w640dp-h320dp")` at the class level; use this
 * helper for the per-test condition and the qualifier for the device shape.
 */
@Composable
fun withWindowHeightDp(
    dp: Int,
    content: @Composable () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val windowSize = DpSize(HARNESS_WINDOW_WIDTH_DP.dp, dp.dp)
    val windowConfiguration =
        Configuration(configuration).apply {
            screenWidthDp = HARNESS_WINDOW_WIDTH_DP
            screenHeightDp = dp
        }
    Box(modifier = Modifier.requiredSize(windowSize).testTag(HARNESS_WINDOW_TAG)) {
        CompositionLocalProvider(
            LocalConfiguration provides windowConfiguration,
            content = content,
        )
    }
}

/**
 * Renders [content] inside a fixed [widthDp] x [heightDp] dp window — the frame a phone presents — so
 * content that does not fit overflows the window a user has instead of the tall test viewport.
 *
 * Three parts, all of them load-bearing, and each of the ~20 merged rigs that grew a local copy of
 * this frame converged on the same three (issue 141):
 *
 *  - `requiredSize`, never `size`: the frame must measure [widthDp] x [heightDp] whatever the host
 *    viewport hands out, or the containment assertions measure the host's screen.
 *  - a matching [LocalConfiguration] (`screenWidthDp`/`screenHeightDp`), so a screen that branches on
 *    window size branches as it would on that phone, not on the test host.
 *  - the reserved [HARNESS_WINDOW_TAG], so [assertWithinWindow] and `onNodeWithTag` resolve THIS frame
 *    rather than the composition root.
 *
 * Then call [assertHarnessWindowFitsViewport] on the rule, after `setContent`/`waitForIdle`, to certify
 * the frame before anything is claimed about what sits inside it.
 *
 * The frame is a layout frame, not a resized display — the same Robolectric caveat as
 * [withWindowHeightDp]: the device shape comes from the class' `@Config(qualifiers = ...)`, this helper
 * supplies the window. `requiredSize` escapes that viewport rather than being clipped by it, so the
 * viewport must be at least as tall as the window: Robolectric's fake system bars leave the viewport
 * ~56dp shorter than the `h…dp` qualifier states (a class qualified `w411dp-h891dp` measures
 * 411x835dp), so qualify the class with more height than the window asks for, or size the window to the
 * viewport. [assertHarnessWindowFitsViewport] reports which one it found.
 */
@Composable
fun withPhoneWindow(
    widthDp: Int = PHONE_WINDOW_WIDTH_DP,
    heightDp: Int = PHONE_WINDOW_HEIGHT_DP,
    content: @Composable () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val windowConfiguration =
        Configuration(configuration).apply {
            screenWidthDp = widthDp
            screenHeightDp = heightDp
        }
    Box(modifier = Modifier.requiredSize(widthDp.dp, heightDp.dp).testTag(HARNESS_WINDOW_TAG)) {
        CompositionLocalProvider(
            LocalConfiguration provides windowConfiguration,
            content = content,
        )
    }
}

/**
 * Fails unless the harness window this provider shows measures exactly [widthDp] x [heightDp] dp and
 * lies wholly inside the composition root — the viewport the rule actually renders — within
 * [WINDOW_FIT_TOLERANCE_DP].
 *
 * Both window helpers draw the frame with `requiredSize`, which escapes the viewport instead of being
 * cut off by it, and Compose centers the excess: the 891dp frame issue 110 recorded in an 835dp
 * viewport landed at y=-28..863, so a strip of the window above the top of the screen counted as inside
 * it, and every [assertWithinWindow] against that frame passed for content nobody can reach. A frame the
 * parent coerced to a different size is the quieter version of the same bug — the test states one
 * window and measures another.
 *
 * What this does not claim is about the content: a layout that has squeezed its rows to 0.0dp (issue
 * 112) certifies here just as a healthy one does, because the check reads the frame node and the root,
 * never the content extent — which is also why it works for a screen that fits its band and therefore
 * publishes no scroll axis.
 *
 * With a second window open (a sheet or dialog hosts its own compose root) the root match is ambiguous
 * and this fails rather than guessing: certify the host window before opening another.
 */
fun SemanticsNodeInteractionsProvider.assertHarnessWindowFitsViewport(
    widthDp: Int,
    heightDp: Int,
) {
    val frame = onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
    val viewport = onNode(isRoot()).getUnclippedBoundsInRoot()
    val measuredWidth = frame.right - frame.left
    val measuredHeight = frame.bottom - frame.top
    assertTrue(
        "the harness window measures ${measuredWidth.value}x${measuredHeight.value}dp, not the " +
            "${widthDp}x$heightDp this test states (viewport $viewport): every containment assertion " +
            "built on the frame would be measuring a different window than the one claimed.",
        dpNear(measuredWidth, widthDp.dp) && dpNear(measuredHeight, heightDp.dp),
    )
    val fits =
        frame.left >= viewport.left - WINDOW_FIT_TOLERANCE_DP &&
            frame.top >= viewport.top - WINDOW_FIT_TOLERANCE_DP &&
            frame.right <= viewport.right + WINDOW_FIT_TOLERANCE_DP &&
            frame.bottom <= viewport.bottom + WINDOW_FIT_TOLERANCE_DP
    assertTrue(
        "the harness window $frame is not inside the ${(viewport.right - viewport.left).value}x" +
            "${(viewport.bottom - viewport.top).value}dp viewport $viewport: `requiredSize` drew it past " +
            "the screen the rule shows and Compose centered the excess, so content off the top of the " +
            "screen still counts as inside the window. Size the window to the viewport or qualify the " +
            "class taller than the window asks for.",
        fits,
    )
}

/** Two independently computed edges of the same rect, agreeing within [WINDOW_FIT_TOLERANCE_DP]. */
private fun dpNear(
    actual: Dp,
    expected: Dp,
): Boolean = abs((actual - expected).value) <= WINDOW_FIT_TOLERANCE_DP.value

/**
 * Fails unless this node's bounds in the root intersect the visible window
 * bounds — the frame a real user would have.
 *
 * The window is the bounds of the nearest ancestor established by [withPhoneWindow] or
 * [withWindowHeightDp] — certify that frame with [assertHarnessWindowFitsViewport] before trusting it,
 * because an oversized frame hangs off the viewport and this only asks for overlap — or the composition
 * root when the screen is rendered at full viewport. A primary action pushed off that frame by font
 * scale or a short landscape window fails here instead of in a manual checklist.
 *
 * Note what this pins: overflow *beyond the window*. Content that is inside the
 * window but scrolled out of a viewport is a different contract, asserted with
 * `assertIsDisplayed()` on the node's own scroll container.
 */
fun assertWithinWindow(node: SemanticsNodeInteraction): SemanticsNodeInteraction {
    val target = node.fetchSemanticsNode("assertWithinWindow target")
    val lineage = target.lineageToRoot()
    val windowNode = lineage.firstOrNull { it.isHarnessWindow() } ?: lineage.last()
    val window = windowNode.boundsInRoot
    val bounds = target.boundsInRoot
    val frame = if (windowNode === target) "node bounds" else "window bounds"
    assertTrue(
        "Node at $bounds is not within the $frame $window; " +
            "the element is outside the window the user would see.",
        bounds.overlaps(window),
    )
    return node
}

/** True for the frame node [withPhoneWindow] or [withWindowHeightDp] establishes as the window. */
private fun SemanticsNode.isHarnessWindow(): Boolean =
    config.contains(SemanticsProperties.TestTag) &&
        config[SemanticsProperties.TestTag] == HARNESS_WINDOW_TAG

/** This node plus every semantics ancestor, nearest first. */
private fun SemanticsNode.lineageToRoot(): List<SemanticsNode> {
    val lineage = mutableListOf(this)
    var current = this
    while (!current.isRoot) {
        current = current.parent ?: break
        lineage += current
    }
    return lineage
}
