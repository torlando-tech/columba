package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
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
 * Layer A for [MapSourcesCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility
 * tree of the real card over every seam it reads.
 *
 * The card has exactly one seam — its parameters (`MapSourcesCard.kt:42-53`): `isExpanded`, `httpEnabled`,
 * `markerDeclutterEnabled`, `hasOfflineMaps` and the four callbacks. No ViewModel, no `LocalCapabilities`
 * read, no context or system-service lookup, so the parameter list is the whole world the tree can vary
 * over and these goldens can pin it completely. The map itself is not here: the MapLibre surface lives in
 * `MapScreen` (finding `map-screen-maplibre-native-unrenderable.md`, issue 082), so unlike that screen this
 * one renders headless.
 *
 * Which states are recorded, and why each one is a different tree:
 * - collapsed vs expanded — `CollapsibleSettingsCard` swaps the chevron label and drops the animated body;
 * - HTTP on vs off with and without offline maps — the four-way `showWarning` expression
 *   (`MapSourcesCard.kt:59`) picks between the error row, the offline note, and neither;
 * - declutter on vs off — the two switches must track their own parameters, which is the one place a
 *   parameter could be crossed and no text node would reveal it: the tree's `ToggleableState` values do.
 *
 * Every state also pins what must *not* be in the tree. Chief among them the RMSP toggle: `RMSP_FEATURE_ENABLED`
 * is `false` (`MapSourcesCard.kt:30`), so `rmspEnabled`, `rmspServerCount` and `onRmspEnabledChange` reach
 * no node at all and the plural `settings_map_rmsp_servers_available` is never resolved. That is the card's
 * largest latent behaviour (flipping one constant adds a third toggle, a second validation rule and a
 * plural line), and these goldens are what make an extraction of the card change it deliberately rather
 * than by accident — see the `findings/` note filed alongside this issue.
 *
 * Trees are captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole expanded card
 * fits the frame (plan §2.1 item 4): the recorded body is then the card, not a viewport slice.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `app/src/test/resources/semantics/`; compare runs must omit the flag entirely (plan §7.0,
 * vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MapSourcesCardSemanticsTest {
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
            resText(R.string.settings_map_title),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_map_description),
            resText(R.string.settings_map_sources),
            resText(R.string.settings_map_http_title),
            resText(R.string.settings_map_settings),
            resText(R.string.settings_map_declutter_title),
            TOGGLE_ON,
            TOGGLE_OFF,
        )
        assertSwitchStates(tree, on = 0, off = 0)
        assertRmspSeamsAbsent(tree)
        assertSnapshot(
            "MapSourcesCard-collapsed",
            "collapsed card with HTTP and marker declutter enabled: title and the expand chevron only, " +
                "the animated body and both switches absent",
            tree,
        )
    }

    @Test
    fun expandedCardWithHttpEnabled_matchesSemanticsSnapshot() {
        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_map_title),
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_map_description),
            resText(R.string.settings_map_sources),
            resText(R.string.settings_map_http_title),
            resText(R.string.settings_map_http_desc),
            resText(R.string.settings_map_settings),
            resText(R.string.settings_map_declutter_title),
            resText(R.string.settings_map_declutter_desc),
            TOGGLE_ON,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_expand),
            resText(R.string.settings_map_no_sources_warning),
            resText(R.string.settings_map_warning_cd),
            resText(R.string.settings_map_offline_available),
            TOGGLE_OFF,
        )
        assertSwitchStates(tree, on = 2, off = 0)
        assertRmspSeamsAbsent(tree)
        assertSnapshot(
            "MapSourcesCard-expanded",
            "expanded card with httpEnabled and markerDeclutterEnabled true, no offline maps: the " +
                "description, the Sources/Settings section labels, both toggle rows with their switches " +
                "on, and neither the warning row nor the offline note",
            tree,
        )
    }

    @Test
    fun expandedCardWithNoMapSource_matchesSemanticsSnapshot() {
        renderCard(httpEnabled = false, rmspEnabled = true, rmspServerCount = 3)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_map_no_sources_warning),
            resText(R.string.settings_map_warning_cd),
            resText(R.string.settings_map_http_title),
            TOGGLE_OFF,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_map_offline_available),
        )
        // HTTP off, marker declutter still on: one switch each way.
        assertSwitchStates(tree, on = 1, off = 1)
        assertRmspSeamsAbsent(tree)
        assertSnapshot(
            "MapSourcesCard-noMapSource",
            "expanded card with httpEnabled false, hasOfflineMaps false, and `rmspEnabled = true` with " +
                "`rmspServerCount = 3` (RMSP compiled out, so no source is left): the error-tinted warning " +
                "row with its Warning icon after the declutter toggle, the HTTP switch off while the " +
                "declutter switch stays on",
            tree,
        )
    }

    @Test
    fun expandedCardWithOfflineMaps_matchesSemanticsSnapshot() {
        renderCard(httpEnabled = false, hasOfflineMaps = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_map_offline_available),
            resText(R.string.settings_map_http_title),
            TOGGLE_OFF,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_map_no_sources_warning),
            resText(R.string.settings_map_warning_cd),
        )
        // HTTP off, marker declutter still on: one switch each way.
        assertSwitchStates(tree, on = 1, off = 1)
        assertRmspSeamsAbsent(tree)
        assertSnapshot(
            "MapSourcesCard-offlineMapsAvailable",
            "expanded card with httpEnabled false but hasOfflineMaps true: the primary-tinted offline " +
                "note in place of the warning row, which is the whole point of the hasOfflineMaps term " +
                "in the warning expression",
            tree,
        )
    }

    @Test
    fun expandedCardWithDeclutterDisabled_matchesSemanticsSnapshot() {
        renderCard(markerDeclutterEnabled = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_map_declutter_title),
            TOGGLE_ON,
            TOGGLE_OFF,
        )
        assertSwitchStates(tree, on = 1, off = 1)
        assertRmspSeamsAbsent(tree)
        assertSnapshot(
            "MapSourcesCard-declutterDisabled",
            "expanded card with httpEnabled true and markerDeclutterEnabled false: the two switches " +
                "carry opposite ToggleableState values, so each one is pinned to its own parameter " +
                "rather than to a shared flag",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Render the real card with every parameter spelled out — no defaults exercised, so a changed default
     * in `MapSourcesCard.kt` cannot quietly redefine what a golden characterizes.
     */
    private fun renderCard(
        isExpanded: Boolean = true,
        httpEnabled: Boolean = true,
        rmspEnabled: Boolean = false,
        markerDeclutterEnabled: Boolean = true,
        rmspServerCount: Int = 0,
        hasOfflineMaps: Boolean = false,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    MapSourcesCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        httpEnabled = httpEnabled,
                        onHttpEnabledChange = {},
                        rmspEnabled = rmspEnabled,
                        onRmspEnabledChange = {},
                        markerDeclutterEnabled = markerDeclutterEnabled,
                        onMarkerDeclutterEnabledChange = {},
                        rmspServerCount = rmspServerCount,
                        hasOfflineMaps = hasOfflineMaps,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The RMSP toggle and the strings behind it must be absent from every recorded state:
     * `RMSP_FEATURE_ENABLED` is `false`, so the block at `MapSourcesCard.kt:96-113` — and with it the
     * `canDisableRmsp` rule and the `settings_map_rmsp_servers_available` plural — composes nothing.
     * Every state here hands the two RMSP parameters their defaults except the no-source one, which passes
     * `rmspEnabled = true` with `rmspServerCount = 3`: the recorded absence is then the flag's doing, not a
     * consequence of the arguments. The plural's two forms are named because they are the strings the dead
     * block would resolve if the flag ever flipped.
     */
    private fun assertRmspSeamsAbsent(tree: String) {
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_map_rmsp_title),
            resText(R.string.settings_map_rmsp_desc),
            "1 server available",
            "2 servers available",
        )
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
     * How many switches the tree reports in each state, counted on the printer's `ToggleableState`
     * property. The card has two, each bound to its own parameter, so the counts are the only node-level
     * record of the binding — and a count, unlike a "contains", catches both a crossed wiring and a third
     * switch appearing where the RMSP block is compiled out today.
     */
    private fun assertSwitchStates(
        tree: String,
        on: Int,
        off: Int,
    ) {
        val actualOn = countOccurrences(tree, TOGGLE_ON)
        val actualOff = countOccurrences(tree, TOGGLE_OFF)
        assertTrue(
            "Expected $on switch(es) on and $off off, found $actualOn on and $actualOff off; the " +
                "captured tree was:\n$tree",
            actualOn == on && actualOff == off,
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
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /** The switch state as the semantics printer spells it — the only node-level record of which
         * parameter drove which toggle. */
        private const val TOGGLE_ON = "ToggleableState = 'On'"
        private const val TOGGLE_OFF = "ToggleableState = 'Off'"

        /** Tall enough that the whole expanded card fits the frame, so the tree is the card, not a slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600
    }
}
