package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
 * Layer A for [FlashProgressStep] (`.scratch/ui-extraction-harness/plan-harness.md` §5): the merged
 * accessibility tree of the real step over the four states its parameters actually branch on — the
 * flashing branch at a mid-progress value (the percentage label, the determinate bar's published
 * range, the status line, the do-not-disconnect card and the cancel action), the manual-reset branch
 * (the only branch with a primary action), the provisioning branch (the only branch with no action at
 * all), and the cancel-confirmation dialog over the flashing branch.
 *
 * The progress value is pinned through the parameters, never through animation: each golden renders one
 * fresh composition at one `progress`, so the bar publishes that value immediately and the tree cannot
 * depend on when it was read. The dialog golden uses
 * [network.columba.app.test.snapshotAllWindows] because `AlertDialog` hosts its content in a
 * composition root of its own and `onRoot()` would refuse to resolve.
 *
 * Nothing here is a lazy list: the step is `Box(fillMaxSize, Center)` around plain non-scrolling
 * `Column`s (`FlashProgressStep.kt:91-133`), so every row is composed and lands in the tree even where
 * the viewport clips it. Each golden is nonetheless checked to contain the row that sits at the very
 * bottom of its branch, which is what proves the recorded tree is the whole branch and not a viewport
 * prefix (plan §2.1 note 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting. Compare runs must
 * omit the flag entirely (plan §7.0 vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class FlashProgressStepSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun flashingAtMidProgress_matchesSemanticsSnapshot() {
        render {
            FlashProgressStep(
                progress = 45,
                message = "Erasing application region",
                showCancelConfirmation = false,
                onShowCancelConfirmation = {},
                onHideCancelConfirmation = {},
                onCancelFlash = {},
            )
        }
        assertState(
            name = "FlashProgressStep-flashing",
            state = "Flashing branch, progress 45, status message set, no confirmation dialog",
            content =
                listOf(
                    "Flashing Firmware",
                    "45%",
                    "Erasing application region",
                    "Do not disconnect the device while flashing is in progress.",
                    // Bottom-most row of the branch: its presence proves the tree is not a prefix.
                    "Cancel",
                    // The determinate bar publishes the value it was given, not an animation frame.
                    "ProgressBarRangeInfo(current=0.45",
                ),
            forbidden = listOf("Reset Required", "Provisioning Device", "Cancel Flashing?"),
        )
    }

    @Test
    fun manualResetRequest_matchesSemanticsSnapshot() {
        render {
            FlashProgressStep(
                progress = 45,
                message = "Bootloader ready, waiting for the reset",
                showCancelConfirmation = false,
                onShowCancelConfirmation = {},
                onHideCancelConfirmation = {},
                onCancelFlash = {},
                needsManualReset = true,
            )
        }
        assertState(
            name = "FlashProgressStep-manualReset",
            state = "Manual-reset branch, progress 45 ignored, no confirmation dialog",
            content =
                listOf(
                    "Reset Required",
                    "Flashing complete!",
                    "Bootloader ready, waiting for the reset",
                    "Press the RESET (RST) button on your device, then tap the button below to continue with provisioning.",
                    // Bottom-most row: the branch's only primary action.
                    "I've Reset the Device",
                ),
            forbidden =
                listOf(
                    "Flashing Firmware",
                    "Provisioning Device",
                    // The determinate bar and the cancel affordance belong to the flashing branch.
                    "ProgressBarRangeInfo",
                    "Cancel",
                    "Do not disconnect",
                ),
        )
    }

    @Test
    fun provisioning_matchesSemanticsSnapshot() {
        render {
            FlashProgressStep(
                progress = 45,
                message = "Writing the identity keypair",
                showCancelConfirmation = false,
                onShowCancelConfirmation = {},
                onHideCancelConfirmation = {},
                onCancelFlash = {},
                isProvisioning = true,
            )
        }
        assertState(
            name = "FlashProgressStep-provisioning",
            state = "Provisioning branch, indeterminate bar, no confirmation dialog",
            content =
                listOf(
                    "Provisioning Device",
                    "Writing the identity keypair",
                    // Bottom-most row: the note card, which ends this branch (it has no action).
                    "Setting up device identity and firmware verification. This may take a moment.",
                ),
            forbidden = listOf("Flashing Firmware", "Reset Required", "I've Reset the Device", "Cancel"),
        )
    }

    @Test
    fun cancelConfirmationDialog_matchesSemanticsSnapshot() {
        render {
            FlashProgressStep(
                progress = 45,
                message = "Erasing application region",
                showCancelConfirmation = true,
                onShowCancelConfirmation = {},
                onHideCancelConfirmation = {},
                onCancelFlash = {},
            )
        }
        assertState(
            name = "FlashProgressStep-cancelDialog",
            state = "Cancel-confirmation dialog open over the flashing branch at progress 45",
            content =
                listOf(
                    "Cancel Flashing?",
                    "Interrupting the flash process may leave your device in an unusable state. You may need to use the bootloader to recover.",
                    "Cancel Flash",
                    "Continue Flashing",
                    // The step behind the dialog stays composed, progress bar and all.
                    "Flashing Firmware",
                    "ProgressBarRangeInfo(current=0.45",
                ),
            forbidden = listOf("Reset Required", "Provisioning Device"),
        )
    }

    private fun render(content: @Composable () -> Unit) {
        composeRule.setContent { MaterialTheme { content() } }
        composeRule.waitForIdle()
    }

    private fun assertState(
        name: String,
        state: String,
        content: List<String>,
        forbidden: List<String>,
    ) {
        val tree = composeRule.snapshotAllWindows()
        for (needle in content) {
            assertTrue("Semantics tree is missing '$needle':\n$tree", tree.contains(needle))
        }
        for (needle in forbidden) {
            assertTrue("Semantics tree must not contain '$needle':\n$tree", !tree.contains(needle))
        }
        assertSnapshot(name = name, state = state, tree = tree)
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
