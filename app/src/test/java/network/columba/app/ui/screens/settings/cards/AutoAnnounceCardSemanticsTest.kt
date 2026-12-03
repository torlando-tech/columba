package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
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
 * Layer A for [AutoAnnounceCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility
 * tree of the real card over its plain-data seam — expansion, the enable switch, the interval presets,
 * the two announce timestamps, and the three manual-announce feedback states — for every state the
 * Settings screen can put it in.
 *
 * The card takes no ViewModel and reads no ambient capability (`AutoAnnounceCard.kt:50-63`): everything it
 * renders is a parameter plus one piece of local state (the custom-interval dialog), so each golden is
 * produced by pinning parameters and nothing else. That is also what makes the tree worth recording in
 * full: the interval plural row, the four preset chips with their `Selected` state, the custom chip's
 * `Custom (5h)` spelling, each status sentence and each switch's `ToggleableState` are exactly what a
 * `:ui` extraction could silently reformat, re-label or re-order.
 *
 * **Timestamps are pinned by offset, never by wall clock.** `AnnounceStatus` subtracts
 * `System.currentTimeMillis()` from both parameters (`AutoAnnounceCard.kt:188,218`), so the rendered
 * sentence depends on when the composition runs. Each golden state therefore hands the card an offset from
 * `now` measured at `setContent`, with 30 s of slack inside the printed minute bucket: the printed
 * `2h 30m` survives a whole 30 s of test runtime, and a run that took that long would fail loudly on its
 * own timeout rather than silently re-record a different sentence. `AutoAnnounceTestFixtures`' own
 * factories sit exactly on the bucket edges (30 min ago, 2 h from now), which is fine for the substring
 * assertions layer B makes and is why this class pins its own values.
 *
 * The two dialog trees are the one state where the card hosts another window: `AlertDialog` composes the
 * custom-interval form in a compose root of its own, so those two snapshots go through
 * [snapshotAllWindows][network.columba.app.test.snapshotAllWindows] and every other tree is single-window
 * (`onAllNodes(isRoot())[0]`). The chip is opened with the node's own `OnClick` semantics action rather
 * than `performClick()` because the golden frame is taller than the Robolectric host viewport, and
 * injected input outside that viewport no-ops (finding
 * `robolectric-verticalscroll-scroll-execution.md`).
 *
 * Each tree is captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits
 * the frame (plan §2.1 note 4); the frame's width is the helper's 640 dp, which no assertion here depends
 * on — the reachability contract belongs to layer C, where the width is a real phone's.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must omit the
 * flag entirely.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutoAnnounceCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_announce_title),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_announce_description),
            resPlural(R.plurals.settings_announce_interval, INTERVAL_PRESET),
            PRESET_LABELS[0],
            resText(R.string.settings_announce_now),
        )
        assertSnapshot(
            "AutoAnnounceCard-collapsed",
            "collapsed card: header title, its enable switch and the expand chevron only; description, " +
                "interval chips, status rows and the announce button are all inside the animated body",
            tree,
        )
    }

    @Test
    fun expandedDisabledCard_matchesSemanticsSnapshot() {
        renderCard(enabled = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_announce_title),
            resText(R.string.settings_announce_description),
            resText(R.string.collapsible_card_collapse),
        )
        assertTreeLacksContent(
            tree,
            resPlural(R.plurals.settings_announce_interval, INTERVAL_PRESET),
            PRESET_LABELS[0],
            resText(R.string.settings_announce_custom),
            resText(R.string.settings_announce_none),
            resText(R.string.settings_announce_now),
        )
        assertSnapshot(
            "AutoAnnounceCard-expandedDisabled",
            "expanded card with announce disabled: description only — the interval selector, the status " +
                "block and the manual-announce row are behind `if (enabled)`",
            tree,
        )
    }

    @Test
    fun expandedEnabledCard_matchesSemanticsSnapshot() {
        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_announce_title),
            resText(R.string.settings_announce_description),
            resPlural(R.plurals.settings_announce_interval, INTERVAL_PRESET),
            PRESET_LABELS[0],
            PRESET_LABELS[1],
            PRESET_LABELS[2],
            PRESET_LABELS[3],
            resText(R.string.settings_announce_custom),
            resText(R.string.settings_announce_last_hm, LAST_ANNOUNCE_HOURS, LAST_ANNOUNCE_MINUTES),
            resText(R.string.settings_announce_next_hm, NEXT_ANNOUNCE_HOURS, NEXT_ANNOUNCE_MINUTES),
            resText(R.string.settings_announce_now),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_announce_custom_value, INTERVAL_PRESET),
            resText(R.string.settings_announce_none),
            resText(R.string.settings_announce_sent),
            resText(R.string.settings_announce_announcing),
        )
        assertSnapshot(
            "AutoAnnounceCard-expandedEnabled",
            "expanded card with announce on at the 3 h preset: four preset chips plus the plain Custom " +
                "chip, last announce 2 h 30 m ago and next announce in 2 h 30 m, enabled Announce Now " +
                "button with its send icon",
            tree,
        )
    }

    @Test
    fun cardWithNonPresetInterval_matchesSemanticsSnapshot() {
        renderCard(intervalHours = INTERVAL_CUSTOM)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resPlural(R.plurals.settings_announce_interval, INTERVAL_CUSTOM),
            resText(R.string.settings_announce_custom_value, INTERVAL_CUSTOM),
        )
        assertTreeLacksContent(
            tree,
            "Text = '[${resText(R.string.settings_announce_custom)}]'",
        )
        assertSnapshot(
            "AutoAnnounceCard-customInterval",
            "expanded card on a 5 h interval that no preset covers: the interval line reads 5 hours and " +
                "the custom chip carries its value instead of the bare 'Custom' label",
            tree,
        )
    }

    @Test
    fun cardWithNoAnnounceHistory_matchesSemanticsSnapshot() {
        renderCard(lastAnnounceTime = null, nextAnnounceTime = null)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_announce_none),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_announce_last_now),
            "Next announce",
        )
        assertSnapshot(
            "AutoAnnounceCard-noAnnounceHistory",
            "expanded card with both timestamps null: 'No announces sent yet' and no next-announce row " +
                "at all, while the interval chips and the announce button stay",
            tree,
        )
    }

    @Test
    fun cardWithNextAnnounceDue_matchesSemanticsSnapshot() {
        renderCard(nextAnnounceTime = System.currentTimeMillis() - NEXT_ANNOUNCE_DUE_MS)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_announce_next_soon),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_announce_next_hm, NEXT_ANNOUNCE_HOURS, NEXT_ANNOUNCE_MINUTES),
        )
        assertSnapshot(
            "AutoAnnounceCard-nextAnnounceDue",
            "expanded card whose scheduled announce time has already passed: the countdown row collapses " +
                "to 'Next announce: soon'",
            tree,
        )
    }

    @Test
    fun cardWhileManualAnnouncing_matchesSemanticsSnapshot() {
        renderCard(isManualAnnouncing = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_announce_announcing),
        )
        assertTreeLacksExactText(
            tree,
            resText(R.string.settings_announce_now),
        )
        assertSnapshot(
            "AutoAnnounceCard-manualAnnounceInFlight",
            "expanded card with a manual announce in flight: the button's label is 'Announcing...' and " +
                "the button is disabled, and the send icon is gone",
            tree,
        )
    }

    @Test
    fun cardAfterSuccessfulManualAnnounce_matchesSemanticsSnapshot() {
        renderCard(showManualAnnounceSuccess = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_announce_sent),
            resText(R.string.settings_announce_success_cd),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.error_prefix, FAILURE),
            resText(R.string.settings_announce_error_cd),
        )
        assertSnapshot(
            "AutoAnnounceCard-manualAnnounceSuccess",
            "expanded card just after a manual announce succeeded: a success icon and 'Announce sent!' " +
                "below the button, which is enabled again",
            tree,
        )
    }

    @Test
    fun cardAfterFailedManualAnnounce_matchesSemanticsSnapshot() {
        renderCard(manualAnnounceError = FAILURE)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.error_prefix, FAILURE),
            resText(R.string.settings_announce_error_cd),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_announce_sent),
            resText(R.string.settings_announce_success_cd),
        )
        assertSnapshot(
            "AutoAnnounceCard-manualAnnounceError",
            "expanded card after a manual announce failed: an error icon and the prefixed reason " +
                "'Error: No interface available' below the button",
            tree,
        )
    }

    @Test
    fun customIntervalDialog_matchesSemanticsSnapshot() {
        renderCard()
        openCustomDialog()

        val windows = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            windows,
            resText(R.string.settings_announce_custom_dialog_title),
            resText(R.string.settings_announce_custom_prompt),
            resText(R.string.settings_announce_hours),
            resText(R.string.settings_announce_confirm),
            resText(R.string.settings_announce_cancel),
            // The field opens prefilled with the interval it was invoked from.
            INTERVAL_PRESET.toString(),
        )
        assertTreeLacksContent(
            windows,
            resText(R.string.settings_announce_invalid_range),
        )
        assertSnapshot(
            "AutoAnnounceCard-customIntervalDialog",
            "expanded card with the custom-interval dialog open from the 3 h preset: title, prompt, a " +
                "numeric field prefilled with 3, Confirm and Cancel, no range error",
            windows,
        )
    }

    @Test
    fun customIntervalDialogWithOutOfRangeValue_matchesSemanticsSnapshot() {
        renderCard()
        openCustomDialog()
        composeRule.onNode(hasSetTextAction()).performTextClearance()
        composeRule.onNode(hasSetTextAction()).performTextInput("$INTERVAL_ABOVE_RANGE")

        val windows = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            windows,
            resText(R.string.settings_announce_invalid_range),
            "$INTERVAL_ABOVE_RANGE",
        )
        assertSnapshot(
            "AutoAnnounceCard-customIntervalDialogOutOfRange",
            "custom-interval dialog with 13 typed into the hours field: the supporting line names the " +
                "1..12 range the confirm button gates on",
            windows,
        )
    }

    /** The card's own window; the card hosts no dialog or sheet in the states that use this. */
    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Open the custom-interval form through the chip's own `OnClick` action. `performClick()` would be
     * the honest gesture, but the golden frame is far taller than the host viewport and injected input
     * that lands outside it is silently dropped.
     */
    private fun openCustomDialog() {
        val label = resText(R.string.settings_announce_custom)
        val chips = composeRule.onAllNodes(hasClickAction() and hasText(label, substring = false))
        assertEquals("the enabled card must render exactly one Custom chip", 1, chips.fetchSemanticsNodes().size)
        chips[0].performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    private fun renderCard(
        isExpanded: Boolean = true,
        enabled: Boolean = true,
        intervalHours: Int = INTERVAL_PRESET,
        lastAnnounceTime: Long? = System.currentTimeMillis() - LAST_ANNOUNCE_OFFSET_MS,
        nextAnnounceTime: Long? = System.currentTimeMillis() + NEXT_ANNOUNCE_OFFSET_MS,
        isManualAnnouncing: Boolean = false,
        showManualAnnounceSuccess: Boolean = false,
        manualAnnounceError: String? = null,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    AutoAnnounceCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        enabled = enabled,
                        intervalHours = intervalHours,
                        lastAnnounceTime = lastAnnounceTime,
                        nextAnnounceTime = nextAnnounceTime,
                        isManualAnnouncing = isManualAnnouncing,
                        showManualAnnounceSuccess = showManualAnnounceSuccess,
                        manualAnnounceError = manualAnnounceError,
                        onToggle = {},
                        onIntervalChange = {},
                        onManualAnnounce = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    private fun resPlural(
        id: Int,
        quantity: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources
            .getQuantityString(id, quantity, *args)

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

    /** The negative half: a state that must not leak another branch's copy into the tree. */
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
     * Absence of a semantics node whose entire `Text` property is this string (`Text = '[Announce Now]'`).
     * [assertTreeLacksContent] reads the tree as one blob, which is right for a value nothing else spells
     * and wrong for `Announce Now`, the send icon's content description in the very state where the label
     * was replaced by `Announcing...`.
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
        /** The card's own preset set (`AutoAnnounceCard.kt:67`), spelled as the chips render it. */
        private val PRESET_LABELS = listOf("1h", "3h", "6h", "12h")

        /** A preset-covered interval. */
        private const val INTERVAL_PRESET = 3

        /** An interval no preset covers, so the custom chip takes its value form. */
        private const val INTERVAL_CUSTOM = 5

        /** Above the field's 1..12 gate, but still two digits so the length guard lets it in. */
        private const val INTERVAL_ABOVE_RANGE = 13

        /** A failure reason for the error-feedback state; never a resource. */
        private const val FAILURE = "No interface available"

        /**
         * A last announce 2 h 30 m ago, half a minute clear of the minute boundary the `…%3600000/60000`
         * arithmetic rounds on (`AutoAnnounceCard.kt:189-190`), so the printed `2h 30m` cannot flip during
         * a run.
         */
        private const val LAST_ANNOUNCE_OFFSET_MS = 2 * 60 * 60_000L + 30 * 60_000L + 30_000L
        private const val LAST_ANNOUNCE_HOURS = 2
        private const val LAST_ANNOUNCE_MINUTES = 30

        /** The same slack ahead of the next scheduled announce (`AutoAnnounceCard.kt:219-229`). */
        private const val NEXT_ANNOUNCE_OFFSET_MS = 2 * 60 * 60_000L + 30 * 60_000L + 30_000L
        private const val NEXT_ANNOUNCE_HOURS = 2
        private const val NEXT_ANNOUNCE_MINUTES = 30

        /** A schedule already in the past, i.e. the `timeUntilNext <= 0` branch. */
        private const val NEXT_ANNOUNCE_DUE_MS = 60_000L

        /** Tall enough that the whole card composes inside the frame, so the golden is not a prefix. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1400
    }
}
