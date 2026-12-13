package network.columba.app.ui.screens.flasher.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.FlasherStep
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [FlasherStepIndicator].
 *
 * The golden pins the stepper's observable surface: five numbered circles `1..5`, five labels in
 * wizard order, connectors between adjacent circles — the row that every flasher screen puts above
 * its step content.
 *
 * **What this harness cannot pin, and why that is pinned here instead:** the completed / current /
 * future grammar of the wizard is expressed entirely in paint (three `animateColorAsState` colours
 * per circle, one per label, and a `fillMaxWidth(progress)` overlay that carries no semantics), so
 * the tree below is byte-identical whatever `currentStep` is. `stepGrammarIsInvisibleToSemantics`
 * records that fact as tested behaviour: adding a `semantics {}` marker for the current step — the
 * accessibility fix this component needs, see
 * `.scratch/ui-extraction-harness/findings/flasher-step-indicator-state-is-paint-only.md` — turns
 * that test red on purpose, so the change is made consciously and its new tree is recorded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h800dp")
class FlasherStepIndicatorSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun midWizardRecordsTheFiveStepRow() {
        val currentStep = mutableStateOf(FlasherStep.FLASH_PROGRESS)
        render(currentStep)

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "FlasherStepIndicator-flashProgress",
            state = "wizard on the flash-progress step: circles 1..5, labels Device/Detect/Firmware/Flash/Done",
            tree = tree,
        )
    }

    @Test
    fun stepGrammarIsInvisibleToSemantics() {
        val currentStep = mutableStateOf(FlasherStep.DEVICE_SELECTION)
        render(currentStep)
        val firstTree = composeRule.snapshotAllWindows()

        FlasherStep.entries.forEach { step ->
            currentStep.value = step
            // Let the 300 ms colour tweens finish; they are the only thing that differs between
            // these frames, and nothing about them reaches the semantics tree.
            composeRule.mainClock.advanceTimeBy(1000L)
            composeRule.waitForIdle()

            assertEquals(
                "The tree changed for ${step.name}. If the stepper now marks completed/current " +
                    "steps in semantics, re-record the golden in this class and update the " +
                    "findings note - the accessibility gap this test pins is closed:",
                firstTree,
                composeRule.snapshotAllWindows(),
            )
        }
    }

    private fun render(currentStep: MutableState<FlasherStep>) {
        composeRule.setContent {
            MaterialTheme {
                FlasherStepIndicator(currentStep = currentStep.value)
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
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics")
    }
}
