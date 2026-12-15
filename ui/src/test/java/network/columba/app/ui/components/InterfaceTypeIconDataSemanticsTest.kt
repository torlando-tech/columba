package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import network.columba.app.data.model.InterfaceType
import network.columba.app.test.RegisterComponentActivityRule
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
 * Layer A (semantics snapshot) for [interfaceTypeIconData]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §3): pins the accessibility
 * shape the mapped icon+label pair publishes — the content description string
 * the announce cards and the Interface Management card rely on.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the file under `ui/src/test/resources/semantics/`
 * instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceTypeIconDataSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun autoInterfaceIcon_matchesSemanticsSnapshot() {
        renderIcon(InterfaceType.AUTO)
        assertSnapshotMatches("InterfaceTypeIconData", "WiFi")
    }

    private fun renderIcon(type: InterfaceType) {
        composeRule.setContent {
            MaterialTheme {
                val data = interfaceTypeIconData(type) ?: return@MaterialTheme
                Box {
                    Icon(
                        imageVector = data.imageVector,
                        contentDescription = data.contentDescription,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
    }

    private fun assertSnapshotMatches(
        name: String,
        expectedDescription: String,
    ) {
        val tree = composeRule.snapshotAllWindows()
        assertTrue(
            "the mapped icon's content description is not in the tree.\n$tree",
            tree.contains(expectedDescription),
        )
        val file = File(semanticsDir(), "$name.txt")
        val rendered = tree.trimEnd() + "\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '$name' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        assertEquals(
            "Semantics tree drifted from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            rendered.trim(),
        )
    }

    /** Same record switch as the other semantics tests: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** `ui/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics")
    }
}
