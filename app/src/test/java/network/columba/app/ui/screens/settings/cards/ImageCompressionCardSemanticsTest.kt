package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.model.ImageCompressionPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.theme.ColumbaTheme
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
 * Layer A for [ImageCompressionCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over its whole seam — expansion, the selected
 * [ImageCompressionPreset], the optional detected preset, the slow-interface flag — for every state the
 * Settings screen can put it in (`SettingsScreen.kt:603-612` passes all five from `SettingsViewModel`).
 *
 * The card takes no ViewModel and reads no ambient capability (`ImageCompressionCard.kt:42-48`): every
 * rendered string is a parameter or a resource, so each golden is produced by pinning parameters and
 * nothing else. That is also why a full tree is the right instrument here: the interesting behaviour is
 * entirely in which strings the parameters select — the AUTO chip that renames itself to `Auto (Low)`
 * when a preset has been detected (`ImageCompressionCard.kt:104-115`), the description block that swaps
 * to the DETECTED preset's text while AUTO stays selected (`ImageCompressionCard.kt:121-135`), and the
 * `Max: <px>, <size>` line that only exists for a non-AUTO display preset
 * (`ImageCompressionCard.kt:150-159`). Those three are formatting decisions an extraction could silently
 * change, and none of them is visible in an "is the chip there" assertion.
 *
 * The trees are single-window (`onAllNodes(isRoot())[0]`), not
 * [snapshotAllWindows][network.columba.app.test.snapshotAllWindows]: the card hosts no dialog or sheet,
 * its warning is a row in its own body.
 *
 * Each tree is captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits
 * the frame (plan §2.1 item 4): the card itself does not scroll, but the frame is what makes a reviewer
 * and the recorded tree agree about where the card ends.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `app/src/test/resources/semantics/` instead of asserting. The build forwards the property
 * to the test JVM as `-DrecordTexts=true|false` and the value is read (`app/build.gradle.kts:439-444`), so
 * a compare run omits the flag or passes `-PrecordTexts=false` explicitly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImageCompressionCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun expandedCardOnLowPreset_matchesSemanticsSnapshot() {
        renderCard(selectedPreset = ImageCompressionPreset.LOW)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_imgcomp_title),
            resText(R.string.settings_imgcomp_description),
            resText(R.string.compression_preset_low),
            resText(R.string.compression_preset_medium),
            resText(R.string.compression_preset_high),
            resText(R.string.compression_preset_original),
            resText(R.string.compression_preset_auto),
            resText(R.string.compression_desc_low),
            maxLine("320", "32 KB"),
            resText(R.string.collapsible_card_collapse),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_expand),
            resText(R.string.compression_desc_medium),
            resText(R.string.compression_desc_auto),
            resText(R.string.settings_imgcomp_slow_warning),
            resText(R.string.settings_imgcomp_auto_label, resText(R.string.compression_preset_low)),
        )
        assertSnapshot(
            "ImageCompressionCard-expanded",
            "expanded card on LOW with no detection and no slow interface: description, five preset " +
                "chips with LOW selected, and LOW's description plus its max-dimension line",
            tree,
        )
    }

    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false, selectedPreset = ImageCompressionPreset.LOW)

        val tree = tree()
        assertTreeHasContent(tree, resText(R.string.settings_imgcomp_title), resText(R.string.collapsible_card_expand))
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_imgcomp_description),
            resText(R.string.compression_preset_low),
            resText(R.string.compression_preset_auto),
            maxLine("320", "32 KB"),
        )
        assertSnapshot(
            "ImageCompressionCard-collapsed",
            "collapsed card: header title and the expand chevron only, the animated body absent",
            tree,
        )
    }

    @Test
    fun autoPresetWithoutDetection_matchesSemanticsSnapshot() {
        renderCard(selectedPreset = ImageCompressionPreset.AUTO, detectedPreset = null)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.compression_preset_auto),
            resText(R.string.compression_desc_auto),
        )
        // The description block speaks for the DISPLAY preset, and here that is AUTO itself: no other
        // preset's text may appear, and no limit line — an extraction that fell back to AUTO's placeholder
        // fields (`ImageCompressionPreset.kt:68-75`) would print a limit the user has no way to expect.
        assertTreeLacksContent(
            tree,
            resText(R.string.compression_desc_low),
            resText(R.string.compression_desc_medium),
            resText(R.string.compression_desc_high),
            resText(R.string.compression_desc_original),
            "Max:",
        )
        assertSnapshot(
            "ImageCompressionCard-autoWithoutDetection",
            "AUTO selected with nothing detected yet: the plain Auto chip and AUTO's own description, " +
                "and no max-dimension line because AUTO has no concrete limit to show",
            tree,
        )
    }

    @Test
    fun autoPresetWithDetectedLow_matchesSemanticsSnapshot() {
        renderCard(selectedPreset = ImageCompressionPreset.AUTO, detectedPreset = ImageCompressionPreset.LOW)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_imgcomp_auto_label, resText(R.string.compression_preset_low)),
            resText(R.string.compression_desc_low),
            maxLine("320", "32 KB"),
        )
        // The plain word must not survive as a chip of its own beside the detected one.
        assertTreeLacksExactText(tree, resText(R.string.compression_preset_auto))
        assertTreeLacksContent(tree, resText(R.string.compression_desc_auto), resText(R.string.compression_desc_high))
        assertSnapshot(
            "ImageCompressionCard-autoWithDetectedLow",
            "AUTO selected with LOW detected: the Auto chip relabelled to the detection, and a " +
                "description block that speaks for LOW (text and limits) instead of for AUTO",
            tree,
        )
    }

    @Test
    fun originalPresetWithSlowInterface_matchesSemanticsSnapshot() {
        renderCard(
            selectedPreset = ImageCompressionPreset.ORIGINAL,
            detectedPreset = ImageCompressionPreset.LOW,
            hasSlowInterface = true,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.compression_preset_original),
            resText(R.string.compression_desc_original),
            maxLine("8192", "25 MB"),
            resText(R.string.settings_imgcomp_warning_cd),
            resText(R.string.settings_imgcomp_slow_warning),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.compression_desc_low),
            resText(R.string.settings_imgcomp_auto_label, resText(R.string.compression_preset_low)),
        )
        assertSnapshot(
            "ImageCompressionCard-originalWithSlowInterface",
            "ORIGINAL selected while a slow interface is enabled and LOW was detected: ORIGINAL's own " +
                "description and limits, and the error-surfaced warning row under them",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        isExpanded: Boolean = true,
        selectedPreset: ImageCompressionPreset = ImageCompressionPreset.LOW,
        detectedPreset: ImageCompressionPreset? = null,
        hasSlowInterface: Boolean = false,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    ImageCompressionCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        selectedPreset = selectedPreset,
                        detectedPreset = detectedPreset,
                        hasSlowInterface = hasSlowInterface,
                        onPresetChange = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The card's limit line: `settings_imgcomp_max_dim_prefix` is written with a trailing space inside
     * XML quotes and the card concatenates the size onto it, so the two halves are one semantics value.
     */
    private fun maxLine(
        dimensionPx: String,
        size: String,
    ): String = resText(R.string.settings_imgcomp_max_dim_prefix, dimensionPx) + size

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the [expected]
     * strings the state is supposed to expose, not just an empty scaffold.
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

    /**
     * Absence of a semantics node whose entire `Text` property is this string (`Text = '[Auto]'`).
     * [assertTreeLacksContent] reads the tree as one blob, which is right for a value nothing else
     * spells and wrong for a word that also occurs inside a longer, state-dependent label.
     */
    private fun assertTreeLacksExactText(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains("Text = '[$it]'") }
        assertTrue(
            "Semantics snapshot must not carry a node whose whole text is $present; the captured tree " +
                "was:\n$tree",
            present.isEmpty(),
        )
    }

    /**
     * Record-or-compare against `app/src/test/resources/semantics/<name>.txt`, header line included — the
     * `# <state>` line is part of the golden, so a re-record that changes the described state changes the
     * file byte-for-byte and shows up in review.
     */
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
        assertTrue(
            "Semantics snapshot '${file.path}' is ${file.length()} bytes: an empty golden compares " +
                "against nothing and passes vacuously. Delete the file and re-record.",
            file.length() > 0L,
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

    companion object {
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600
    }
}
