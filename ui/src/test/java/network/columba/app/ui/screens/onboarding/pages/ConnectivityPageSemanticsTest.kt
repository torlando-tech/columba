package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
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
 * Layer A for [ConnectivityPage] (`.scratch/ui-extraction-harness/plan-harness.md` §2):
 * the merged accessibility tree in the three key BLE-permission states — not yet
 * requested (no status line), granted ("Permissions granted"), and denied
 * ("Permissions denied", the error-styled branch; denial wins over a simultaneous
 * granted flag) — plus a selected-interface state so a checked [InterfaceCard]
 * row lands in a golden.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConnectivityPageSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun notYetRequested_matchesSemanticsSnapshot() {
        render()
        val tree = rootTree()
        assertSnapshot(
            name = "ConnectivityPage-notYetRequested",
            state = "nothing selected, permissions neither granted nor denied: no status line on the Bluetooth LE card, Back/Continue at the bottom",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "How will you connect?",
            "Bluetooth LE",
            "You can configure these later in Settings",
            "Back",
            "Continue",
        )
        assertTreeLacksContent(tree, "Permissions denied", "Permissions granted")
    }

    @Test
    fun selectedAndGranted_matchesSemanticsSnapshot() {
        render(
            selectedInterfaces = setOf(OnboardingInterfaceType.AUTO, OnboardingInterfaceType.BLE),
            blePermissionsGranted = true,
        )
        val tree = rootTree()
        assertSnapshot(
            name = "ConnectivityPage-selectedAndGranted",
            state = "WiFi + Bluetooth LE selected (checked rows), BLE permission granted: 'Permissions granted' status on the BLE card",
            tree = tree,
        )
        assertTreeHasContent(tree, "Permissions granted")
        assertTreeLacksContent(tree, "Permissions denied")
    }

    @Test
    fun denied_matchesSemanticsSnapshot() {
        // denial wins over granted (the when-branch order); the existing
        // edge-case interaction test pins the same precedence.
        render(blePermissionsGranted = true, blePermissionsDenied = true)
        val tree = rootTree()
        assertSnapshot(
            name = "ConnectivityPage-denied",
            state = "BLE permission denied while simultaneously granted: error-styled 'Permissions denied' wins, no granted line",
            tree = tree,
        )
        assertTreeHasContent(tree, "Permissions denied")
        assertTreeLacksContent(tree, "Permissions granted")
    }

    private fun render(
        selectedInterfaces: Set<OnboardingInterfaceType> = emptySet(),
        blePermissionsGranted: Boolean = false,
        blePermissionsDenied: Boolean = false,
    ) {
        composeRule.setContent {
            MaterialTheme {
                ConnectivityPage(
                    selectedInterfaces = selectedInterfaces,
                    onInterfaceToggle = {},
                    blePermissionsGranted = blePermissionsGranted,
                    blePermissionsDenied = blePermissionsDenied,
                    onBack = {},
                    onContinue = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the expected strings the state is supposed to expose, not just an
     * empty scaffold.
     */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
            present.isEmpty(),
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

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }
}
