package network.columba.app.test

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Self-test for the harness primitives in [ComposeUiHarness] that every
 * equivalence characterization test is built on (plan-harness §2, §7.1).
 *
 * The point of this file is that those primitives must be able to go red.
 * [fontScaleEnlargesRenderedBounds] is the mutation-sensitive assertion: if
 * [WithFontScale] stops applying its `scale` argument, the two recorded bounds
 * become identical and that test fails. A helper nobody can break is not a
 * harness.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeUiHarnessSelfTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    /**
     * The mutation-sensitive assertion. Two renderings of the same content — one
     * at font scale 1f, one at 2f — compared inside a single composition:
     *
     *  - an `sp`-sized box pins the mechanism itself, that sp resolves through
     *    [androidx.compose.ui.unit.Density.fontScale];
     *  - a text node proves the effect reaches real text layout.
     *
     * Make [WithFontScale] ignore `scale` and both pairs collapse to identical
     * rects, so every assertion below goes red.
     *
     * The glyph half needs [GraphicsMode.Mode.NATIVE]: under Robolectric's legacy
     * text renderer `Paint.measureText` is stubbed — "hello" measures 5x35 at any
     * font size — so font scale has no observable effect on text there. Phase 1
     * screen tests assert real layout and need the same annotation.
     */
    @Test
    fun fontScaleEnlargesRenderedBounds() {
        composeTestRule.setContent {
            Box {
                WithFontScale(1f) { SpSizedBox(SCALE_ONE_TAG, FONT_SIZE_SP) }
                WithFontScale(2f) { SpSizedBox(SCALE_TWO_TAG, FONT_SIZE_SP) }
                WithFontScale(1f) {
                    Text(TEXT, modifier = Modifier.testTag(TEXT_ONE_TAG), fontSize = FONT_SIZE_SP.sp)
                }
                WithFontScale(2f) {
                    Text(TEXT, modifier = Modifier.testTag(TEXT_TWO_TAG), fontSize = FONT_SIZE_SP.sp)
                }
            }
        }

        val boxOne = composeTestRule.onNodeWithTag(SCALE_ONE_TAG).fetchSemanticsNode("sp box at 1f").boundsInRoot
        val boxTwo = composeTestRule.onNodeWithTag(SCALE_TWO_TAG).fetchSemanticsNode("sp box at 2f").boundsInRoot
        // Ordering, never a linear multiple: sp resolves through the platform's
        // non-linear font-scale table, so fontScale 2f is an effective ~1.7x on
        // this Compose version — the same curve a real device applies.
        assertTrue("an sp-sized box must render wider at 2f (1f=$boxOne, 2f=$boxTwo)", boxTwo.width > boxOne.width)
        assertTrue("an sp-sized box must render taller at 2f (1f=$boxOne, 2f=$boxTwo)", boxTwo.height > boxOne.height)

        val textOne = composeTestRule.onNodeWithTag(TEXT_ONE_TAG).fetchSemanticsNode("text at 1f").boundsInRoot
        val textTwo = composeTestRule.onNodeWithTag(TEXT_TWO_TAG).fetchSemanticsNode("text at 2f").boundsInRoot
        assertTrue("text must render wider at font scale 2f (1f=$textOne, 2f=$textTwo)", textTwo.width > textOne.width)
        assertTrue(
            "text must render taller at font scale 2f (1f=$textOne, 2f=$textTwo)",
            textTwo.height > textOne.height,
        )
    }

    @Test
    fun largeFontScale_recordsTreeAndKeepsActionOnScreen() {
        composeTestRule.setContent {
            WithFontScale(2f) {
                Box(Modifier.fillMaxSize()) {
                    Text(TEXT, modifier = Modifier.align(Alignment.Center), fontSize = FONT_SIZE_SP.sp)
                }
            }
        }

        assertWithinWindow(composeTestRule.onNodeWithText(TEXT))

        val tree = composeTestRule.onNodeWithText(TEXT).snapshotTree()
        assertTrue("snapshot tree should carry the rendered text, was:\n$tree", tree.contains(TEXT))
    }

    @Test
    fun windowHeight_framesAndAssertsReachability() {
        composeTestRule.setContent {
            withWindowHeightDp(SHORT_WINDOW_DP) {
                // A frame taller than the window: requiredSize centers the
                // overflow, so the centered child is the on-window sample and
                // the bottom-anchored one lands past the window's bottom edge
                // with a non-zero area.
                Box(Modifier.requiredSize(width = WINDOW_WIDTH_DP.dp, height = OVERFLOW_HEIGHT_DP.dp)) {
                    Text("inside", modifier = Modifier.align(Alignment.Center).testTag(INSIDE_TAG))
                    Text("below", modifier = Modifier.align(Alignment.BottomStart).testTag(BELOW_TAG))
                }
            }
        }

        assertWithinWindow(composeTestRule.onNodeWithTag(INSIDE_TAG))

        val below =
            assertThrows(AssertionError::class.java) {
                assertWithinWindow(composeTestRule.onNodeWithTag(BELOW_TAG))
            }
        assertTrue(
            "failure should name the window it missed, was: ${below.message}",
            below.message?.contains("window bounds") == true,
        )
    }

    @Test
    fun helpers_exposeOverriddenConfiguration() {
        var seenFontScale = 0f
        var seenWidthDp = 0
        var seenHeightDp = 0
        composeTestRule.setContent {
            WithFontScale(2f) {
                withWindowHeightDp(SHORT_WINDOW_DP) {
                    val config = LocalConfiguration.current
                    SideEffect {
                        seenFontScale = config.fontScale
                        seenWidthDp = config.screenWidthDp
                        seenHeightDp = config.screenHeightDp
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(2f, seenFontScale)
        assertEquals(WINDOW_WIDTH_DP, seenWidthDp)
        assertEquals(SHORT_WINDOW_DP, seenHeightDp)
    }

    @Test
    fun equivalentLayouts_produceIdenticalSnapshots() {
        val useColumn = mutableStateOf(false)
        composeTestRule.setContent {
            if (useColumn.value) {
                Column {
                    Text("alpha", Modifier.testTag("harness-eq-tag"))
                    Text("Node #7 beta")
                }
            } else {
                Row {
                    Text("alpha", Modifier.testTag("harness-eq-tag"))
                    Text("Node #7 beta")
                }
            }
        }
        val rowSnapshot = composeTestRule.onRoot().snapshotTree()

        composeTestRule.runOnUiThread { useColumn.value = true }
        composeTestRule.waitForIdle()
        val columnSnapshot = composeTestRule.onRoot().snapshotTree()

        // Row and Column differ only in pixel bounds; if the sanitizer missed
        // any per-run value (ids, positions, sizes) these are not equal.
        assertEquals(rowSnapshot, columnSnapshot)
        assertTrue(
            "snapshot must carry text content, was:\n$rowSnapshot",
            rowSnapshot.contains("alpha") && rowSnapshot.contains("beta"),
        )
        // A node header rewrite must never eat real text: content that looks
        // like a debug node id survives byte-for-byte on its property line.
        assertTrue(
            "snapshot must preserve text that resembles a node id, was:\n$rowSnapshot",
            rowSnapshot.contains("Text = '[Node #7 beta]'"),
        )
        // Tags must survive sanitization too — they are how harness tests
        // locate nodes, and a dropped tag would hide a real screen change.
        assertTrue(
            "snapshot must preserve the test tag, was:\n$rowSnapshot",
            rowSnapshot.contains("harness-eq-tag"),
        )
        assertTrue("snapshot must not carry node ids, was:\n$rowSnapshot", "Node #" !in rowSnapshot.replace("Text = '[Node #7 beta]'", ""))
    }

    /**
     * Identity hashes are the last per-run value a snapshot can carry: a `LazyRow`
     * prints its live clip shape (`Shape = '…ClipShape@4f44952c'`) and a Material
     * `Switch` prints its autofill `FillableData`, so two JVMs disagree about one
     * unchanged screen unless that token is rewritten.
     *
     * The load-bearing assertions are the three middle ones — a real hash in the raw
     * print, none in the snapshot, the `@<id>` stand-in in its place with the
     * property's key, class name and quotes intact. The two-rendering equality alone
     * would pass even with a no-op normalizer, because within one JVM those shape
     * objects share an identity; it is here to catch a normalizer that rewrites
     * something per-composition instead.
     */
    @Test
    fun lazyRowIdentityHash_isNormalizedOutOfTheSnapshot() {
        val rebuildKey = mutableStateOf(0)
        composeTestRule.setContent {
            key(rebuildKey.value) {
                LazyRow(modifier = Modifier.testTag(SCROLL_TAG)) { item { Text(TEXT) } }
            }
        }
        val raw = composeTestRule.onRoot().printToString()
        val snapshot = composeTestRule.onRoot().snapshotTree()

        composeTestRule.runOnUiThread { rebuildKey.value = 1 }
        composeTestRule.waitForIdle()
        val rebuilt = composeTestRule.onRoot().snapshotTree()

        val hash = RAW_IDENTITY.find(raw)
        assertTrue("expected a live object with an identity hash in the printed tree:\n$raw", hash != null)
        assertTrue(
            "identity hash ${hash?.value} must not reach the snapshot:\n$snapshot",
            RAW_IDENTITY.find(snapshot) == null,
        )
        assertTrue("the snapshot must record ${IDENTITY_MARKER} instead:\n$snapshot", snapshot.contains(IDENTITY_MARKER))
        assertTrue(
            "the rewritten property must keep its key, class name and quotes:\n$snapshot",
            REWRITTEN_PROPERTY.containsMatchIn(snapshot),
        )
        assertEquals("rebuilding the same screen must not change the snapshot", snapshot, rebuilt)
    }

    /**
     * The other half of the contract: normalization must not eat content. Rendered
     * text is printed as a bracketed list inside the quotes, so an address, a
     * handle, or a screen that literally displays a debug string stays in the golden
     * byte-for-byte, and a `testTag` stays verbatim because that value is how a test
     * finds the node. A blanket `@…` rewrite — the tempting shortcut — would erase
     * text and turn `Tag: 'com.example.locator@1a2b3c4d'` into a locator that
     * matches nothing.
     */
    @Test
    fun textContainingAt_survivesNormalizationVerbatim() {
        composeTestRule.setContent {
            Column {
                Text("user@host")
                Text("user@deadbeef")
                Text("com.example.Cls@1a2b3c4d")
                Text("owner's com.example.Cls@deadbeef")
                Text(TEXT, modifier = Modifier.testTag("com.example.locator@1a2b3c4d"))
                Text(TEXT, modifier = Modifier.testTag("node@a1b2c3d"))
                Text(TEXT, modifier = Modifier.semantics { set(HARNESS_RAW_KEY, "peer@deadbeef") })
                Text(
                    TEXT,
                    modifier = Modifier.semantics { set(HARNESS_DOTTED_KEY, "alice.smith@deadbeef") },
                )
            }
        }
        val snapshot = composeTestRule.onRoot().snapshotTree()

        assertTrue("an address must survive verbatim:\n$snapshot", snapshot.contains("Text = '[user@host]'"))
        assertTrue(
            "hex-looking handle text must survive verbatim:\n$snapshot",
            snapshot.contains("Text = '[user@deadbeef]'"),
        )
        assertTrue(
            "text that is itself shaped like an identity hash must survive verbatim:\n$snapshot",
            snapshot.contains("Text = '[com.example.Cls@1a2b3c4d]'"),
        )
        assertTrue(
            "a rendered value containing an apostrophe before a class-shaped token " +
                "must survive byte-for-byte (the quote parser must not close on " +
                "the apostrophe):\n$snapshot",
            snapshot.contains("Text = '[owner's com.example.Cls@deadbeef]'"),
        )
        assertTrue(
            "a testTag shaped like an object identity must stay verbatim:\n$snapshot",
            snapshot.contains("Tag: 'com.example.locator@1a2b3c4d'"),
        )
        assertTrue(
            "a testTag that is merely an @handle must stay verbatim:\n$snapshot",
            snapshot.contains("Tag: 'node@a1b2c3d'"),
        )
        assertTrue(
            "a custom semantics string that is not an object must survive verbatim:\n$snapshot",
            snapshot.contains("peer@deadbeef"),
        )
        assertTrue(
            "a dotted handle that is not a class name must survive verbatim:\n$snapshot",
            snapshot.contains("alice.smith@deadbeef"),
        )
    }

    /**
     * `ModalBottomSheet` hosts its content in a compose root of its own, which is what
     * makes `onRoot()` - and therefore [snapshotTree] - unusable on exactly the sheet
     * and dialog screens this harness exists for, and [snapshotAllWindows] exists to
     * fix. The helper has to be able to go red: the first assertion pins the
     * ambiguous-root failure it replaces, the rest that every window's own label - the
     * content worth characterizing - comes back, and in text order rather than the
     * order the windows were opened. Two sheets are opened on purpose: with one, the
     * text order and the creation order coincide, so nothing could tell whether the
     * helper ordered the join at all.
     */
    @Test
    @OptIn(ExperimentalMaterial3Api::class)
    fun bottomSheetContent_isReachableOnlyThroughAllWindows() {
        composeTestRule.setContent {
            Column {
                Text(TRIGGER_TEXT)
                ModalBottomSheet(
                    onDismissRequest = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    Text(FIRST_WINDOW_SHEET_TEXT)
                }
                ModalBottomSheet(
                    onDismissRequest = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    Text(SECOND_WINDOW_SHEET_TEXT)
                }
            }
        }
        assertThrows(
            "a second window must make the single-root snapshot ambiguous",
            AssertionError::class.java,
        ) { composeTestRule.onRoot().snapshotTree() }

        val all = composeTestRule.snapshotAllWindows()

        assertTrue("screen content missing:\n$all", all.contains("Text = '[$TRIGGER_TEXT]'"))
        assertTrue(
            "sheet opened first missing:\n$all",
            all.contains("Text = '[$FIRST_WINDOW_SHEET_TEXT]'"),
        )
        assertTrue(
            "sheet opened second missing:\n$all",
            all.contains("Text = '[$SECOND_WINDOW_SHEET_TEXT]'"),
        )
        val blocks = all.split("\n\n")
        assertTrue("expected one block per window:\n$all", blocks.size > 2)
        val openedSecond = blocks.indexOfFirst { block -> block.contains(SECOND_WINDOW_SHEET_TEXT) }
        val openedFirst = blocks.indexOfFirst { block -> block.contains(FIRST_WINDOW_SHEET_TEXT) }
        assertTrue(
            "window creation order leaked into the join: the second window landed at " +
                "$openedSecond, the first at $openedFirst:\n$all",
            openedSecond in 0 until openedFirst,
        )
        assertEquals(
            "blocks must be joined in the documented text order:\n$all",
            blocks.sorted(),
            blocks,
        )
        assertEquals(
            "two calls on one unchanged composition must agree",
            all,
            composeTestRule.snapshotAllWindows(),
        )
    }

    /** The other half: with one window, the join must add nothing to a snapshot. */
    @Test
    fun singleWindow_isUnchangedByTheAllWindowsJoin() {
        composeTestRule.setContent { Text(TEXT) }

        assertEquals(
            "one window must produce exactly the single-root snapshot",
            composeTestRule.onRoot().snapshotTree(),
            composeTestRule.snapshotAllWindows(),
        )
    }

    companion object {
        private const val TEXT = "hello"
        private const val TEXT_ONE_TAG = "harness-text-one"
        private const val TEXT_TWO_TAG = "harness-text-two"
        private val HARNESS_RAW_KEY = SemanticsPropertyKey<String>("HarnessRawValue")
        private val HARNESS_DOTTED_KEY = SemanticsPropertyKey<String>("HarnessDottedValue")

        // Chosen so the two sheets sort the opposite way round to how they are created
        // (the "Zzz" sheet is opened first): that is what lets the ordering assertions
        // fail when [snapshotAllWindows] stops sorting. Renaming either string can
        // silently un-bind them.
        private const val TRIGGER_TEXT = "Screen label behind the sheets"
        private const val FIRST_WINDOW_SHEET_TEXT = "Zzz sheet opened first"
        private const val SECOND_WINDOW_SHEET_TEXT = "Aaa sheet opened second"
        private const val FONT_SIZE_SP = 20
        private const val SCALE_ONE_TAG = "harness-scale-one"
        private const val SCALE_TWO_TAG = "harness-scale-two"
        private const val INSIDE_TAG = "harness-inside-window"
        private const val BELOW_TAG = "harness-below-window"
        private const val SHORT_WINDOW_DP = 320
        private const val WINDOW_WIDTH_DP = 640
        private const val OVERFLOW_HEIGHT_DP = 600
        private const val SCROLL_TAG = "harness-lazy-row"
        private const val IDENTITY_MARKER = "@<id>"
        private val RAW_IDENTITY = Regex("""@[0-9a-fA-F]{1,8}(?![0-9a-fA-F])""")
        private val REWRITTEN_PROPERTY = Regex("""\w+ = '[^']*\Q$IDENTITY_MARKER\E'""")
    }
}

/** A box sized in sp, so its rendered bounds track the font scale in effect. */
@Composable
private fun SpSizedBox(
    tag: String,
    sizeSp: Int,
) {
    val size = with(LocalDensity.current) { sizeSp.sp.toDp() }
    Box(modifier = Modifier.size(size).testTag(tag))
}
