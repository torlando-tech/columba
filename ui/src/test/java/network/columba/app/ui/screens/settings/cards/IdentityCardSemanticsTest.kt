package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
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
 * Layer A for [IdentityCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility
 * tree of the real card over the whole of its seam.
 *
 * The card has no ViewModel, reads no ambient capability, touches no navigation host and no OS service
 * (`IdentityCard.kt:25-30`): its four parameters — `isExpanded`, `onExpandedChange`, `onViewIdentity`,
 * `onManageIdentities` — are the entire input, and the tree below therefore pins everything the card is
 * able to show. Both callbacks render nothing, so what the goldens can hold them to is the touch surface
 * that leads to them: the two body descriptions, the primary `View My Identity` button and the secondary
 * `Manage Identities` outlined button, and the chevron whose label flips with `isExpanded`. That split
 * matters for the `:ui` extraction because the two buttons are the only thing in the card a user can act
 * on, so the goldens pin which actions exist, in which order, under which label, and with which actions
 * attached.
 *
 * What this layer cannot pin, recorded here so the migration does not assume it: both actions print
 * identically apart from their text — the same `Role = 'Button'`, the same `CircleShape` (`CornerSize(size =
 * 50.0%)`) and the same `Actions` list — because neither a container fill nor a border reaches the
 * semantics tree. Swapping `Button` for `OutlinedButton` therefore passes every assertion here, and nothing
 * in the harness distinguishes the two styles; only the gated pixel goldens of plan §1 Phase 3 could, and
 * nobody is to add that dependency without approval.
 *
 * Two goldens, one per value of `isExpanded`, which is the card's only state: the collapsed tree pins
 * that the body is composed out entirely (an `AnimatedVisibility` body left in the tree while collapsed
 * is exactly the kind of silent change this layer exists to catch), and the expanded tree pins the body
 * row by row, in order, with the chevron reading `Collapse` instead of `Expand`.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog and no sheet. Each is
 * captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits the frame and
 * the recorded tree is the card rather than a viewport slice (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `app/src/test/resources/semantics/`; compare runs must omit the flag entirely (plan
 * §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityCardSemanticsTest {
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
            resText(R.string.settings_identity_title),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_identity_view_description),
            resText(R.string.settings_identity_manage_description),
            resText(R.string.settings_identity_view),
            resText(R.string.settings_identity_manage),
        )
        assertSnapshot(
            "IdentityCard-collapsed",
            "collapsed card: title row, the person icon's card and the Expand chevron, with the whole " +
                "body — both description paragraphs and both actions — composed out",
            tree,
        )
    }

    @Test
    fun expandedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_identity_title),
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_identity_view_description),
            resText(R.string.settings_identity_manage_description),
            resText(R.string.settings_identity_view),
            resText(R.string.settings_identity_manage),
        )
        assertTreeLacksContent(tree, resText(R.string.collapsible_card_expand))
        assertSnapshot(
            "IdentityCard-expanded",
            "expanded card: the two description paragraphs in source order, then the filled " +
                "`View My Identity` button and the outlined `Manage Identities` button, with the " +
                "chevron reading Collapse",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(isExpanded: Boolean) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    IdentityCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        onViewIdentity = {},
                        onManageIdentities = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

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

    /** Resolves `ui/src/test/resources/semantics/<name>.txt`, from the module or the repo root. */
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

    companion object {
        /** Tall enough that the whole expanded card fits the frame, so the tree is the card, not a slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1200
    }
}
