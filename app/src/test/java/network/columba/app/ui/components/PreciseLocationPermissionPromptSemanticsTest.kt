package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.util.LocationPermissionManager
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
 * Layer A (semantics snapshot) of the extraction-equivalence harness for
 * [PreciseLocationPermissionPrompt] — `plan-harness.md` §3.
 *
 * The prompt renders nothing itself: when its state gate opens it publishes a
 * [LocationPermissionBottomSheet] configured with the precise-location title,
 * rationale and action label. That configured sheet — the strings and structure
 * the prompt owns — is what this snapshot pins. The gate itself and every
 * callback are pinned in [PreciseLocationPermissionPromptTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class PreciseLocationPermissionPromptSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun sheetShown_rendersRecordedSemanticsTree() {
        composeRule.setContent {
            MaterialTheme {
                PreciseLocationPermissionPrompt(
                    locationSharingEnabled = true,
                    locationPrecisionRadius = LocationPermissionManager.PRECISE_PRECISION_RADIUS,
                    enabled = true,
                    dismissed = false,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertSnapshotMatches(
            name = "PreciseLocationPermissionPrompt",
            state =
                "PreciseLocationPermissionPrompt(locationSharingEnabled = true, radius = 0, " +
                    "enabled = true, dismissed = false) with ACCESS_FINE_LOCATION denied: the " +
                    "precise-location bottom sheet is open with the precise title, rationale, " +
                    "'Not Now' and 'Enable Precise Location'",
            tree = windowRootHosting(string(R.string.location_precise_title)).snapshotTree(),
        )
    }

    /**
     * The semantics root that hosts the sheet.
     *
     * Compose publishes one semantics root per window, so a sheet or dialog is a
     * root alongside the test activity's own content root and `onRoot()` is not
     * usable here. The root holding [text] is the sheet's, which stays correct
     * whichever window surfaces on top.
     */
    private fun windowRootHosting(text: String): SemanticsNodeInteraction {
        val roots = composeTestRule.onAllNodes(isRoot()).fetchSemanticsNodes()
        val index = roots.indexOfFirst { it.containsText(text) }
        assertTrue(
            "No semantics root renders '$text' (${roots.size} root(s) found); the sheet under " +
                "test is not in the tree.",
            index >= 0,
        )
        return composeTestRule.onAllNodes(isRoot())[index]
    }

    private fun SemanticsNode.containsText(text: String): Boolean =
        config.contains(SemanticsProperties.Text) &&
            config[SemanticsProperties.Text].any { value -> value.text.contains(text) } ||
            children.any { child -> child.containsText(text) }

    /**
     * Compare [tree] against `app/src/test/resources/semantics/<name>.txt`.
     *
     * The first run writes the file and fails, so a snapshot can never pass
     * without having been read and committed; every later run compares
     * byte-for-byte. Volatile node ids and bounds are already stripped by
     * [snapshotTree].
     */
    private fun assertSnapshotMatches(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# State: $state\n\n${tree.trimEnd()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered, Charsets.UTF_8)
            throw AssertionError(
                "Semantics snapshot '$name' recorded at ${file.path} — review the captured " +
                    "tree, commit it, then re-run to assert against it.",
            )
        }
        assertEquals(
            "Semantics tree drifted from snapshot '$name' — the accessibility shape of the " +
                "sheet changed; re-record only when that change is intentional.",
            file.readText(Charsets.UTF_8),
            rendered,
        )
    }

    /** `app/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "app/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private fun string(resId: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(resId)
}
