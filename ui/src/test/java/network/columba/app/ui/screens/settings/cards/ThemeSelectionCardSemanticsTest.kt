package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.theme.AppTheme
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.ui.theme.CustomTheme
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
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
 * Layer A for [ThemeSelectionCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over its whole seam — the expansion flag, the selected
 * [AppTheme], the custom-theme list, the [ThemeMode] and the four callbacks
 * (`ThemeSelectionCard.kt:41-50`).
 *
 * Plan §8 triage first: the card body reads no `hiltViewModel()`, no `LocalCapabilities` and no
 * navigation host — every input is a parameter and every effect a callback, with the Settings screen
 * holding the state (`SettingsScreen.kt:593-602`) — so there is nothing to seed and each golden is
 * produced by pinning parameters alone.
 *
 * Both public composables in the file are characterized here: `ThemeSelectionCard` itself, and
 * `ThemeColorPreview` (`:155`), which the card always composes last. The preview's three swatches are
 * `Box(Modifier.background(...))` with no semantics of their own, so their colors are paint-only and
 * belong to no golden; what the preview contributes to the tree — the "Preview:" label and the
 * appearance line `ThemeMode.resolveDark` selects (`:196`) — is asserted in every expanded state.
 *
 * Recorded states, chosen because each one selects *content* rather than decoration:
 * `themeMode` chooses which of the three mode chips carries `Selected` and which appearance word the
 * preview line prints; `selectedTheme` chooses which chip carries `Selected` plus the check icon, and
 * which description string appears; `customThemes` being empty or not decides whether the whole custom
 * section is composed (`:117`); `isExpanded` decides whether the body exists at all.
 *
 * Selection is pinned as a *count* of `Selected = 'true'` nodes, and the chip population as a count of
 * every `Selected` property, on top of the byte-for-byte golden: a tree that had simply lost its chips
 * would still contain every label this file names, and a card that marked more than one chip per group
 * would otherwise only show up as a diff nobody reads.
 *
 * One trap these goldens work around: `settings_theme_custom_themes_button` and
 * `settings_theme_custom_themes_section` hold the *same* English text ("Custom Themes",
 * `strings.xml:2550` and `:2552`), so the custom section's presence or absence is not assertable by
 * text here — it is pinned by the chip population counted below, and by a node count in layer B.
 *
 * The preset count is written as the literal [PRESET_CHIP_COUNT] rather than read back from
 * `PresetTheme.entries`, so adding or dropping a built-in theme reddens these tests instead of being
 * absorbed into whatever the enum happens to hold.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog or sheet. Each is
 * captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card is in the frame
 * and the recorded tree is the card, not a viewport slice (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must
 * omit the flag entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeSelectionCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * The state a user who forced light appearance sees with the shipped default theme and no custom
     * themes yet: the Light mode chip and the Vibrant chip selected, eight built-in chips, no custom
     * section, and the preview line naming the light appearance.
     */
    @Test
    fun expandedLightModeWithDefaultPreset_matchesSemanticsSnapshot() {
        renderCard(
            isExpanded = true,
            selectedTheme = PresetTheme.VIBRANT,
            customThemes = emptyList(),
            themeMode = ThemeMode.LIGHT,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_theme_title),
            resText(R.string.settings_theme_custom_themes_button),
            resText(R.string.theme_selection_description),
            resText(R.string.theme_mode_title),
            resText(R.string.theme_mode_system),
            resText(R.string.theme_mode_light),
            resText(R.string.theme_mode_dark),
            resText(R.string.settings_theme_builtin_themes),
            resText(PresetTheme.EXPRESSIVE.displayNameRes),
            resText(PresetTheme.VIBRANT.descriptionRes),
            resText(R.string.settings_theme_preview_label),
            resText(R.string.settings_theme_light_mode),
        )
        assertTreeLacksContent(
            tree,
            // The custom *section* cannot be listed as absent here: its heading text is identical to
            // the header route button's label, which this state does have. The chip count below is the
            // claim that no custom section was composed.
            resText(R.string.settings_theme_dark_mode),
            resText(R.string.collapsible_card_expand),
            AURORA.displayName,
        )
        assertSelectedChipCount(tree, EXPECTED_SELECTED_CHIPS_IN_PRESET_STATES)
        assertChipCount(tree, 11) // 3 mode + 8 built-in, no custom section composed
        assertSnapshot(
            "ThemeSelectionCard-expandedLightPreset",
            "expanded card, forced light appearance, built-in Vibrant selected and no custom themes: " +
                "header title plus the 'Custom Themes' route button and the collapse chevron, then the " +
                "description, the 'Theme Mode' chips with 'Light' carrying Selected = 'true' and the " +
                "check icon, the eight built-in chips with Vibrant selected, Vibrant's description and " +
                "the preview row naming 'Light mode' — no custom section",
            tree,
        )
    }

    /**
     * A user-created theme selected, under forced dark appearance. This is the state that pins the
     * `is CustomTheme` arms of the label (`ThemeSelectionCard.kt:112`) and description (`:142`)
     * branches: the section header, the two custom chips, the custom theme's own description text, and
     * the dark appearance word. It also pins that selecting a custom theme leaves every built-in chip
     * unselected — `selected == option` compares against one value, so a card that matched on group
     * instead of identity would light up a preset here.
     */
    @Test
    fun expandedDarkModeWithCustomThemeSelected_matchesSemanticsSnapshot() {
        renderCard(
            isExpanded = true,
            selectedTheme = AURORA,
            customThemes = listOf(AURORA, SLATE),
            themeMode = ThemeMode.DARK,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_theme_title),
            resText(R.string.settings_theme_custom_themes_section),
            AURORA.displayName,
            SLATE.displayName,
            AURORA.description,
            resText(R.string.theme_mode_dark),
            resText(R.string.settings_theme_preview_label),
            resText(R.string.settings_theme_dark_mode),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_theme_light_mode),
            resText(R.string.collapsible_card_expand),
            resText(PresetTheme.VIBRANT.descriptionRes),
        )
        assertSelectedChipCount(tree, EXPECTED_SELECTED_CHIPS_IN_PRESET_STATES)
        assertChipCount(tree, 13) // 3 mode + 8 built-in + 2 custom
        assertSnapshot(
            "ThemeSelectionCard-expandedDarkCustomSelected",
            "expanded card, forced dark appearance, the custom theme 'Aurora' selected with 'Aurora' " +
                "and 'Slate' offered: the 'Dark' mode chip and the 'Aurora' chip carry " +
                "Selected = 'true', the custom section header and both custom chips sit below the " +
                "eight unselected built-in chips, the description is Aurora's own text, and the preview " +
                "row names 'Dark mode'",
            tree,
        )
    }

    /**
     * `ThemeMode.SYSTEM` — the shipped default — with custom themes present but a built-in selected.
     * Two things are pinned that no other state pins: that the third mode chip is the selected one, and
     * that the appearance line names exactly one appearance even though the caller handed no
     * appearance at all (the card resolves it through `isSystemInDarkTheme()`, `:150`, so this golden
     * records which one this rendering resolves to, and the count below says it never names both or
     * neither).
     */
    @Test
    fun expandedSystemModeWithCustomThemesAndPresetSelected_matchesSemanticsSnapshot() {
        renderCard(
            isExpanded = true,
            selectedTheme = PresetTheme.OCEAN,
            customThemes = listOf(AURORA),
            themeMode = ThemeMode.SYSTEM,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.theme_mode_system),
            resText(R.string.settings_theme_custom_themes_section),
            AURORA.displayName,
            resText(R.string.settings_theme_builtin_themes),
            resText(PresetTheme.OCEAN.descriptionRes),
            resText(R.string.settings_theme_preview_label),
        )
        assertTreeLacksContent(tree, AURORA.description, resText(R.string.collapsible_card_expand))
        assertSelectedChipCount(tree, EXPECTED_SELECTED_CHIPS_IN_PRESET_STATES)
        assertChipCount(tree, 12) // 3 mode + 8 built-in + 1 custom
        val namedAppearances =
            countOccurrences(tree, resText(R.string.settings_theme_light_mode)) +
                countOccurrences(tree, resText(R.string.settings_theme_dark_mode))
        assertTrue(
            "the system-appearance card must name exactly one appearance in its preview row, found " +
                "$namedAppearances in:\n$tree",
            namedAppearances == 1,
        )
        assertSnapshot(
            "ThemeSelectionCard-expandedSystemPresetWithCustomThemes",
            "expanded card in system appearance with one custom theme offered and the built-in Ocean " +
                "selected: the 'System' mode chip and the 'Ocean' chip carry Selected = 'true', the " +
                "custom section and the 'Aurora' chip are composed but unselected, Ocean's description " +
                "shows, and the preview row names the single appearance the system resolves to",
            tree,
        )
    }

    /**
     * Collapsed, the body lives in the `AnimatedVisibility` of `CollapsibleSettingsCard.kt:136-145`,
     * which composes nothing when hidden — so no chip, no description and no preview row appear at all,
     * while the header's "Custom Themes" route button does: it is `headerAction`
     * (`ThemeSelectionCard.kt:56-66`), outside the animated body. That asymmetry is the card's most
     * load-bearing structural fact, and the zero selected-chip count is what proves the chips really are
     * gone rather than merely off-screen: their `Selected` properties vanish with them.
     */
    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(
            isExpanded = false,
            selectedTheme = PresetTheme.VIBRANT,
            customThemes = listOf(AURORA),
            themeMode = ThemeMode.DARK,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_theme_title),
            resText(R.string.settings_theme_custom_themes_button),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.theme_selection_description),
            resText(R.string.theme_mode_title),
            resText(R.string.settings_theme_builtin_themes),
            // …and the custom section's heading is not listed either, for the same reason: its text is
            // the route button's label, which the collapsed header keeps.
            resText(R.string.settings_theme_preview_label),
            resText(R.string.collapsible_card_collapse),
            AURORA.displayName,
            SELECTED_MARKER,
        )
        assertSelectedChipCount(tree, 0)
        assertChipCount(tree, 0) // collapsed: the whole body, and with it every chip, is uncomposed
        assertSnapshot(
            "ThemeSelectionCard-collapsed",
            "collapsed card (custom themes offered, dark mode, Vibrant selected): only the header — " +
                "title, the 'Custom Themes' route button and the expand chevron — with description, " +
                "mode chips, built-in chips, custom section, description and preview row all " +
                "uncomposed, so the tree carries no Selected property at all",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        isExpanded: Boolean,
        selectedTheme: AppTheme,
        customThemes: List<AppTheme>,
        themeMode: ThemeMode,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    ThemeSelectionCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        selectedTheme = selectedTheme,
                        customThemes = customThemes,
                        themeMode = themeMode,
                        onThemeChange = {},
                        onThemeModeChange = {},
                        onNavigateToCustomThemes = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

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
     * How many chips the tree reports as selected. Written as a count rather than "the tree mentions
     * `Selected = 'true'`", because every expanded state here has exactly two — one mode chip and one
     * theme chip — and both the loss of the chips and an over-broad selection change that number.
     */
    private fun assertSelectedChipCount(
        tree: String,
        expected: Int,
    ) {
        val found = countOccurrences(tree, SELECTED_ON)
        assertEquals(
            "expected $expected chip(s) reporting $SELECTED_ON in the semantics tree " +
                "(one mode chip and one theme chip in an expanded card; the check icon's " +
                "'$SELECTED_MARKER' content description is counted separately)",
            expected,
            found,
        )
    }

    /**
     * How many chips the tree publishes at all — every node carrying a `Selected` property, true or
     * false. The population claim is what turns "the labels are in the tree" into "the chips are": a
     * card that rendered the same words as plain text, or that dropped a whole chip group, would still
     * satisfy the content checks above.
     */
    private fun assertChipCount(
        tree: String,
        expected: Int,
    ) {
        val found =
            countOccurrences(tree, SELECTED_ON) +
                countOccurrences(tree, "Selected = 'false'")
        assertEquals(
            "expected $expected chips (each publishing a `Selected` property) in the semantics tree, " +
                "found $found — an expanded card carries the mode chips, the $PRESET_CHIP_COUNT built-ins " +
                "and any custom chips; a collapsed one carries none",
            expected,
            found,
        )
    }

    private fun countOccurrences(
        haystack: String,
        needle: String,
    ): Int {
        var count = 0
        var index = haystack.indexOf(needle)
        while (index >= 0) {
            count++
            index = haystack.indexOf(needle, index + needle.length)
        }
        return count
    }

    /**
     * Record-or-compare against `app/src/test/resources/semantics/<name>.txt`, header line included —
     * the `# <state>` line is part of the golden, so a re-record that changes the described state
     * changes the file byte-for-byte and shows up in review.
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
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        /** How the framework prints a selected `FilterChip`; see [SELECTED_MARKER] for the check icon. */
        private const val SELECTED_ON = "Selected = 'true'"

        /** The `selected` content description `ThemeSelectionCard.kt:226` puts on the check icon. */
        private const val SELECTED_MARKER = "[Selected]"

        /** One mode chip plus one theme chip, in every expanded state recorded here. */
        private const val EXPECTED_SELECTED_CHIPS_IN_PRESET_STATES = 2

        /**
         * `PresetTheme.entries` as of this writing: Vibrant, Dynamic, Ocean, Forest, Sunset,
         * Monochrome, OLED Black, Expressive. Literal on purpose — read the count off the enum and a
         * preset could be dropped without a test noticing.
         */
        private const val PRESET_CHIP_COUNT = 8

        /**
         * Two user-created themes, with ids and text that appear nowhere in the app's resources, so a
         * tree line naming one cannot be confused with a built-in theme's label.
         */
        private val AURORA =
            CustomTheme(
                id = 41L,
                displayName = "Aurora Borealis",
                description = "Hand-picked green and violet from a night sky",
                lightColorScheme = lightColorScheme(),
                darkColorScheme = darkColorScheme(),
            )

        private val SLATE =
            CustomTheme(
                id = 42L,
                displayName = "Slate Grey",
                description = "Flat grey tones for e-ink displays",
                lightColorScheme = lightColorScheme(),
                darkColorScheme = darkColorScheme(),
            )
    }
}
