package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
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
 * [PermissionDeniedCard] — `plan-harness.md` §3.
 *
 * Pins the accessibility tree of the card in both shapes `showSettingsButton`
 * can produce, so losing the recovery action (or adding it where the caller
 * suppressed it) during the `:ui` extraction fails as a snapshot diff. The
 * action's behaviour is pinned in [PermissionDeniedCardTest];
 * `PermissionTextGoldenTest` covers strings only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PermissionDeniedCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun withSettingsButton_rendersRecordedSemanticsTree() {
        composeRule.setContent {
            MaterialTheme {
                PermissionDeniedCard()
            }
        }
        composeRule.waitForIdle()

        assertSnapshotMatches(
            name = "PermissionDeniedCard",
            state =
                "PermissionDeniedCard() defaults: perm-denied title, default Bluetooth denied " +
                    "message, 'Open Settings' action visible",
            tree = composeTestRule.onRoot().snapshotTree(),
        )
    }

    @Test
    fun withoutSettingsButton_rendersRecordedSemanticsTree() {
        composeRule.setContent {
            MaterialTheme {
                PermissionDeniedCard(message = CUSTOM_MESSAGE, showSettingsButton = false)
            }
        }
        composeRule.waitForIdle()

        assertSnapshotMatches(
            name = "PermissionDeniedCard_withoutSettingsButton",
            state =
                "PermissionDeniedCard(message = custom, showSettingsButton = false): same title, " +
                    "custom message text, no 'Open Settings' action",
            tree = composeTestRule.onRoot().snapshotTree(),
        )
    }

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
                "card changed; re-record only when that change is intentional.",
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

    private companion object {
        const val CUSTOM_MESSAGE = "Location access was permanently denied."
    }
}
