package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.publishRootWindowInsets
import network.columba.app.test.readRootNavigationInset
import network.columba.app.test.snapshotAllWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [bottomBarClearance]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The helper renders nothing, so its accessibility tree is the tree of a canonical
 * consumer: the `LazyColumn` shape every tab screen passes the clearance to as bottom
 * `contentPadding`, recorded once per system-inset shape. Two things make that recorded
 * tree the right instrument:
 *
 *  - the consumer's row list and its padding slot must survive the `:ui` extraction
 *    byte for byte — the tab screens that use the helper keep the same source, so a
 *    layout change here is a change to how far their content scrolls clear of the bar, and
 *  - the host prints the resolved value as text, because a dp value is the helper's only
 *    observable output and the harness sanitizer strips node bounds, so nothing else in a
 *    semantics tree can carry it. The value line is what makes a change to the helper —
 *    dropping the inset term, or summing in dp instead of pixels — drift a golden
 *    instead of passing silently.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BottomBarClearanceSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun clearanceConsumer_withoutSystemNavigationInset_recordsTreeWithBarHeightOnly() {
        render(navigationBarsPx = 0)

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "BottomBarClearance-noSystemNavigationInset",
            state =
                "consumer list with contentPadding(bottom = bottomBarClearance()), no system " +
                    "navigation strip, density 3",
            tree = tree,
        )
        assertRowsAndValue(tree, "80.0.dp")
    }

    @Test
    fun clearanceConsumer_withSystemNavigationInset_recordsTreeWithInsetAdded() {
        render(navigationBarsPx = NAVIGATION_INSET_PX)

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "BottomBarClearance-navigationInset",
            state =
                "same consumer, ${NAVIGATION_INSET_PX}px system navigation strip, density 3 — " +
                    "the inset is summed with the bar in pixels",
            tree = tree,
        )
        // 80.dp (240px at density 3) + 135px = 375px = 125.dp. A helper that subtracted
        // one WindowInsets from another — the implementation behind the recurring
        // occlusion bug — resolves 80.0.dp here and drifts this golden.
        assertRowsAndValue(tree, "125.0.dp")
    }

    private fun assertRowsAndValue(
        tree: String,
        expectedValue: String,
    ) {
        for (row in ROWS) {
            assertTrue("consumer row missing from the recorded tree: $row\n$tree", tree.contains(row))
        }
        assertTrue(
            "the resolved clearance must be carried by the recorded tree as $expectedValue\n$tree",
            tree.contains("clearance=$expectedValue"),
        )
    }

    /**
     * Publishes the system navigation inset the test describes, then renders the
     * canonical consumer at a fixed density, so neither the JVM window's density nor its
     * default insets leak into the golden.
     */
    private fun render(navigationBarsPx: Int) {
        composeRule.activity.publishRootWindowInsets(navigationBarsPx = navigationBarsPx)
        assertEquals(
            "the inset published for this golden must be the one the window reports, or the " +
                "golden records the inset-free case under a name that claims otherwise",
            navigationBarsPx,
            composeRule.activity.readRootNavigationInset(),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(GOLDEN_DENSITY)) {
                ClearanceConsumerHost(ROWS)
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        /** A strip tall enough that dropping it cannot be mistaken for rounding. */
        const val NAVIGATION_INSET_PX = 135

        /** Fixed so the golden does not depend on the JVM window's density. */
        const val GOLDEN_DENSITY = 3f

        val ROWS = listOf("Row 0", "Row 1", "Row 2")
    }
}

/**
 * The consumer shape described in the class docs: a scrolling list whose bottom
 * `contentPadding` is the clearance, with the resolved number printed beside it.
 *
 * Test-only by construction — [bottomBarClearance] is `internal` to this package, and no
 * production file references anything here.
 */
@Composable
private fun ClearanceConsumerHost(rows: List<String>) {
    val clearance = bottomBarClearance()
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = clearance),
        ) {
            items(rows) { row ->
                Text(text = row)
            }
        }
        Text(text = "clearance=$clearance")
    }
}
