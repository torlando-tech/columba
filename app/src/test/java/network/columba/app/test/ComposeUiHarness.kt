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
 * between otherwise identical compositions, so leaving them in would make
 * saved goldens drift without any screen change. What remains is structure,
 * semantics properties and text — stable across runs and diffable in review.
 */
fun SemanticsNodeInteraction.snapshotTree(): String = printToString().sanitizeSnapshot()

private val NODE_HEADER = Regex("""^([ |`-]*Node)( #\d+)? at \([^()]*\)px""")

/**
 * Removes the per-run volatile fragments [printToString] emits. Only node
 * header lines are rewritten, and only the id + bounds part: any suffix after
 * the bounds (e.g. a `tag: '…'` field) is kept, and property lines
 * (`Text = '…'`, tags) are left byte-for-byte intact, so real content that
 * happens to look like a node id survives into the golden.
 */
private fun String.sanitizeSnapshot(): String =
    lines()
        .joinToString("\n") { line ->
            val header = NODE_HEADER.find(line)
            when {
                header == null -> line.trimEnd().trimEnd(',').trimEnd()
                else -> header.groupValues[1] + line.substring(header.range.last + 1)
            }
        }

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
