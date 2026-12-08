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
 * Layer A for [ShareColumbaCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility
 * tree of the real card over its whole seam — `isExpanded`, `onExpandedChange`, `onNavigateToApkSharing`
 * (`ShareColumbaCard.kt:21-25`) — as `SettingsScreen` drives it (`SettingsScreen.kt:617-621`: the expansion
 * flag comes from `state.cardExpansionStates[SHARE_COLUMBA]` and the action is the navigation lambda).
 *
 * **§8 triage.** `grep -n "hiltViewModel\|LocalCapabilities\|viewModel(\|LocalContext" ShareColumbaCard.kt`
 * matches nothing: the card renders from its three parameters plus three string resources, and the only
 * ambient value it touches is the theme. So no seeded `ViewModelStore` and no republished capability flag —
 * the gate ends before it starts, and all three layers construct the production composable directly.
 *
 * The seam is two-valued (`isExpanded` true/false; the two callbacks carry no argument and so cannot change
 * what is rendered), so the two goldens below are the whole state space rather than a sample of it. What is
 * worth pinning is not the size of that space but three properties an extraction could silently lose:
 *
 *  - **The title is a strict prefix of the action label.** `settings_share_columba_title` is "Share Columba"
 *    and `settings_share_columba_apk` is "Share Columba APK" (`strings.xml:2557,2559`), so any substring
 *    read of the tree passes the title claim on the button alone. The assertions therefore use whole-`Text`
 *    node matching ([assertTreeHasExactText] / [assertTreeLacksExactText]), which is also what makes the
 *    collapsed card's absence claims safe: "no Share Columba APK" cannot be satisfied by the title.
 *  - **Collapsed means uncomposed.** The body lives inside the `AnimatedVisibility` of
 *    `CollapsibleSettingsCard.kt:136-145`, which does not compose its content while hidden. So the
 *    description and the action are absent from the collapsed tree rather than merely outside the frame, and
 *    the golden records that: a `:ui` extraction that swapped the animation for `alpha` or a zero height
 *    keeps the labels in the semantics tree and drifts here.
 *  - **The button's icon is deliberately unnamed.** `ShareColumbaCard.kt:42-46` gives the share `Icon` a
 *    `contentDescription = null` because the label beside it already says what the button does.
 *    [assertContentDescriptions] pins the complete set of accessibility labels the card publishes, so
 *    labelling that icon — or losing the chevron's "Collapse"/"Expand" label — is a golden diff instead of
 *    an accessibility regression nobody notices.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`), not
 * [snapshotAllWindows][network.columba.app.test.snapshotAllWindows]: the card hosts no dialog, sheet or
 * popup — its whole surface is header, description and one button.
 *
 * Each tree is captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] (plan §2.1 item 4): the
 * card does not scroll, but a tall frame is what keeps the recorded tree the card rather than whatever the
 * host viewport happened to show.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite the
 * files under `app/src/test/resources/semantics/` instead of asserting; a compare run must omit the flag
 * entirely (`app/build.gradle.kts` gates recording on the property merely being present).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ShareColumbaCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * The state the user meets after opening the card: header chrome, the copy that explains what sharing
     * does, and the single full-width action that leaves the Settings screen for the APK-sharing flow.
     */
    @Test
    fun expandedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true)

        val tree = tree()
        assertTreeHasExactText(tree, title(), apkLabel())
        assertTreeHasContent(tree, description(), resText(R.string.collapsible_card_collapse))
        assertTreeLacksExactText(tree, resText(R.string.collapsible_card_expand))
        assertContentDescriptions(tree, resText(R.string.collapsible_card_collapse))
        assertSnapshot(
            "ShareColumbaCard-expanded",
            "expanded card: header icon, title and the 'Collapse' chevron, then the description paragraph " +
                "and the full-width 'Share Columba APK' action (whose own icon carries no content " +
                "description) as the card's last row",
            tree,
        )
    }

    /**
     * Collapsed is the card's default on first visit — `SettingsScreen.kt:618` falls back to `false` when
     * `cardExpansionStates` has no entry for `SHARE_COLUMBA` — so this golden is what a user first sees on
     * the Settings page, and the only thing that differs from the expanded tree is the chevron's label.
     */
    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasExactText(tree, title())
        assertTreeHasContent(tree, resText(R.string.collapsible_card_expand))
        assertTreeLacksExactText(tree, apkLabel())
        assertTreeLacksContent(tree, description(), resText(R.string.collapsible_card_collapse))
        assertContentDescriptions(tree, resText(R.string.collapsible_card_expand))
        assertSnapshot(
            "ShareColumbaCard-collapsed",
            "collapsed card: header icon, title and the 'Expand' chevron only; the description paragraph " +
                "and the 'Share Columba APK' action are uncomposed, not off-screen",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(isExpanded: Boolean) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    ShareColumbaCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        onNavigateToApkSharing = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun title(): String = resText(R.string.settings_share_columba_title)

    private fun apkLabel(): String = resText(R.string.settings_share_columba_apk)

    private fun description(): String = resText(R.string.settings_share_columba_description)

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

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
     * Presence of a semantics node whose entire `Text` property is one of [expected] (`Text = '[…]'`).
     * Required here rather than optional: [assertTreeHasContent] reads the tree as one blob, and this card's
     * title is a prefix of its action label, so the blob form would credit the title to the button.
     */
    private fun assertTreeHasExactText(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains("Text = '[$it]'") }
        assertTrue(
            "Semantics snapshot carries no node whose whole text is $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    /** Absence of any semantics node whose entire `Text` property is one of [forbidden]. */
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
     * The complete set of `ContentDescription` values the card publishes, in the order the tree prints them.
     * The card's own icon is labelled `null` by design (`ShareColumbaCard.kt:44`), so this list is exactly
     * the chevron's label — and comparing the whole set (rather than "contains Collapse") is what catches a
     * second, invented label for that icon as well as a lost one.
     */
    private fun assertContentDescriptions(
        tree: String,
        vararg expected: String,
    ) {
        val wanted = expected.toList()
        val found = CONTENT_DESCRIPTION.findAll(tree).map { it.groupValues[1] }.toList()
        assertTrue(
            "the card must publish exactly the accessibility labels $wanted, it published $found; the " +
                "captured tree was:\n$tree",
            wanted == found,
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

        /**
         * One printed accessibility label of the tree, unwrapped from the list brackets the semantics printer
         * puts around it (`ContentDescription = '[Collapse]'`). Quoted-pattern form on purpose: in a raw
         * string `[^']]` is a negated class plus a stray literal bracket, not "not-a-quote, repeated", and it
         * then matches nothing at all.
         */
        private val CONTENT_DESCRIPTION = Regex("ContentDescription = '\\[([^']*)]'")
    }
}
