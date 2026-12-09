package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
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
 * Layer A (harness plan §1) for [RNodeBatteryIndicator]: the merged accessibility
 * tree recorded as text so a later extraction of `ui/components` into `:ui` can be
 * shown to expose the same nodes unchanged — an MDI glyph `Text` selected by the
 * battery level plus the percentage label, sized/styled per the parameters.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RNodeBatteryIndicatorSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun typicalLevel_matchesSemanticsSnapshot() {
        composeRule.setContent {
            RNodeBatteryIndicator(percent = 82)
        }
        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "RNodeBatteryIndicator-typical",
            state = "percent = 82 (glyph 'battery-80' + label '82%', default 16.sp glyph and bodyMedium label)",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "82%")
    }

    @Test
    fun alertLevel_matchesSemanticsSnapshot() {
        composeRule.setContent {
            RNodeBatteryIndicator(percent = 10)
        }
        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "RNodeBatteryIndicator-low",
            state = "percent = 10 (glyph 'battery-alert' + label '10%')",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "10%")
    }

    private fun assertSnapshotHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }
}
