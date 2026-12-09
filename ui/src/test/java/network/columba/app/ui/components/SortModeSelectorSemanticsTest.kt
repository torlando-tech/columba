package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.DiscoveredInterfacesSortMode
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) of the extraction-equivalence harness for
 * [SortModeSelector] — `plan-harness.md` §3.
 *
 * Pins the segmented Quality / Proximity control in two states: with user location
 * (both modes actionable) and without (the Proximity segment disabled). The two
 * goldens differ precisely on the Proximity segment's actionable semantics, so the
 * `hasUserLocation` guard is captured structurally, not just visually. The click →
 * callback contract is pinned in [SortModeSelectorTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SortModeSelectorSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun withLocation_rendersRecordedSemanticsTree() {
        composeTestRule.setContent {
            SortModeSelector(
                currentMode = DiscoveredInterfacesSortMode.AVAILABILITY_AND_QUALITY,
                hasUserLocation = true,
                onModeSelected = {},
            )
        }
        composeTestRule.waitForIdle()

        assertSnapshotMatches(
            name = "SortModeSelector",
            state =
                "SortModeSelector(currentMode=AVAILABILITY_AND_QUALITY, hasUserLocation=true): both " +
                    "'Quality' and 'Proximity' segments actionable",
            tree = composeTestRule.onRoot().snapshotTree(),
        )
    }

    @Test
    fun withoutLocation_rendersProximityDisabledSemanticsTree() {
        composeTestRule.setContent {
            SortModeSelector(
                currentMode = DiscoveredInterfacesSortMode.AVAILABILITY_AND_QUALITY,
                hasUserLocation = false,
                onModeSelected = {},
            )
        }
        composeTestRule.waitForIdle()

        assertSnapshotMatches(
            name = "SortModeSelectorNoLocation",
            state =
                "SortModeSelector(currentMode=AVAILABILITY_AND_QUALITY, hasUserLocation=false): the " +
                    "'Proximity' segment is disabled (no user location), so its actionable semantics " +
                    "differ from the with-location tree",
            tree = composeTestRule.onRoot().snapshotTree(),
        )
    }

    private fun assertSnapshotMatches(
        name: String,
        state: String,
        tree: String,
    ) {
        val dir = semanticsDir()
        dir.mkdirs()
        val file = File(dir, "$name.txt")
        val expected = "# State: $state\n\n$tree\n"
        if (!file.exists() || file.readText() == "") {
            file.writeText(expected)
            fail(
                "Recorded a new semantics snapshot for '$name' at ${file.path}. " +
                    "Review the recorded tree for the meaningful nodes (texts, content " +
                    "descriptions, states), commit it, and re-run to assert stability.",
            )
        }
        val golden = file.readText()
        if (golden != expected) {
            fail(
                "Semantics snapshot for '$name' no longer matches the committed golden.\n" +
                    "--- committed ---\n$golden\n--- this run ---\n$expected",
            )
        }
    }

    private fun semanticsDir(): File {
        val cwd = File(System.getProperty("user.dir"))
        val moduleRelative = File(cwd, "src/test/resources/semantics")
        val repoRelative = File(cwd, "app/src/test/resources/semantics")
        return when {
            moduleRelative.isDirectory -> moduleRelative
            repoRelative.isDirectory -> repoRelative
            else -> moduleRelative
        }
    }
}
