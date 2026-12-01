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
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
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
 * Tag on the node whose bounds define the window for [assertWithinWindow] — the
 * only way a node interaction can recognize the frame [withWindowHeightDp]
 * established. Tests must not reuse it for their own nodes.
 */
private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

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
 * Fails unless this node's bounds in the root intersect the visible window
 * bounds — the frame a real user would have.
 *
 * The window is the bounds of the nearest ancestor established by
 * [withWindowHeightDp], or the composition root when the screen is rendered at
 * full viewport. A primary action pushed off that frame by font scale or a
 * short landscape window fails here instead of in a manual checklist.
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

/** True for the node [withWindowHeightDp] uses as the window frame. */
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
