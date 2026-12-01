package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.util.LocationPermissionManager
import org.junit.Assert.assertEquals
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
            tree = composeRule.snapshotAllWindows(),
        )
    }

    /**
     * Compare [tree] against `app/src/test/resources/semantics/<name>.txt`.
     *
     * The first run writes the file and fails, so a snapshot can never pass
     * without having been read and committed; every later run compares
     * byte-for-byte, with identity hashes, node ids and bounds normalized
     * centrally by `ComposeUiHarness`.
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
}
