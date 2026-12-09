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
 * Layer A for [NetworkCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility tree
 * of the real card over its whole seam — the expansion flag, three value-less route callbacks and the
 * two-parameter shared-instance pair — in every shape the Settings screen can put it in.
 *
 * The card reads no ViewModel, no ambient capability and no navigation host
 * (`NetworkCard.kt:40-51`: everything it renders is a parameter or a string resource, and the only
 * derived value is `interfacesDisabled = isSharedInstance && sharedInstanceOnline` at `:51`), so plan §8
 * triage finds nothing to seed. That is also what makes the tree worth recording in full: a `:ui`
 * extraction could silently swap the shared-instance hint for the normal one, drop the third action, or
 * stop routing the chevron state, and each of those shows up here as tree drift.
 *
 * Four states are recorded, which is the whole state space of the seam: expanded and collapsed at the
 * default (non-shared) values, and the two shared-instance values. The last pair is the inertness proof
 * for the second parameter: `sharedInstanceOnline` reaches the tree only through `interfacesDisabled`
 * (`NetworkCard.kt:66-80,104`), so `NetworkCard-sharedInstanceOffline.txt` must be byte-identical to
 * `NetworkCard-expanded.txt` apart from its `# ` header — and it is recorded with `isSharedInstance =
 * true`, so the identity is the conjunction's doing rather than a consequence of never passing the flag.
 * (Same shape as issue 125's RMSP precedent.)
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog or sheet. Each is captured
 * inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits the frame and the
 * recorded tree is the card, not a viewport slice (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must omit the
 * flag entirely.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetworkCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun expandedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_network_title),
            resText(R.string.settings_network_status_description),
            resText(R.string.settings_network_interfaces_description),
            resText(R.string.settings_network_view_status),
            resText(R.string.settings_network_manage_interfaces),
            resText(R.string.settings_network_ble_connections),
            resText(R.string.collapsible_card_collapse),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_expand),
            resText(R.string.settings_network_interfaces_shared_hint),
        )
        assertSnapshot(
            "NetworkCard-expanded",
            "expanded card at the default non-shared values: header title and collapse chevron, the two " +
                "body descriptions, then the full-width 'View Network Status', 'Manage Interfaces' and " +
                "'BLE Connections' actions in that order",
            tree,
        )
    }

    /**
     * Collapsed is the card's default on first visit (`SettingsScreen.kt:364` falls back to `false`), so
     * this golden is the tree a user actually meets: the body lives inside the `AnimatedVisibility` that
     * `CollapsibleSettingsCard.kt:136-145` does not compose when hidden, which is why the three actions
     * are absent from the tree rather than merely off-screen.
     */
    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(tree, resText(R.string.settings_network_title), resText(R.string.collapsible_card_expand))
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_network_status_description),
            resText(R.string.settings_network_interfaces_description),
            resText(R.string.settings_network_view_status),
            resText(R.string.settings_network_manage_interfaces),
            resText(R.string.settings_network_ble_connections),
        )
        assertSnapshot(
            "NetworkCard-collapsed",
            "collapsed card at the default non-shared values: header title and the expand chevron only, " +
                "both descriptions and all three actions still uncomposed",
            tree,
        )
    }

    /**
     * The guarded state: `isSharedInstance && sharedInstanceOnline` disables interface management
     * (`NetworkCard.kt:51,104`) and swaps the interfaces description for the shared-instance hint
     * (`:66-72`). Both must show up in the tree; the other two actions are unaffected
     * (`:83-98,116-127`), which the retained labels pin.
     */
    @Test
    fun sharedInstanceOnlineCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, isSharedInstance = true, sharedInstanceOnline = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_network_title),
            resText(R.string.settings_network_status_description),
            resText(R.string.settings_network_interfaces_shared_hint),
            resText(R.string.settings_network_view_status),
            resText(R.string.settings_network_manage_interfaces),
            resText(R.string.settings_network_ble_connections),
        )
        assertTreeLacksContent(tree, resText(R.string.settings_network_interfaces_description))
        assertSnapshot(
            "NetworkCard-sharedInstanceOnline",
            "expanded card with isSharedInstance true and sharedInstanceOnline true: the second " +
                "description is the shared-instance hint instead of the configure-interfaces copy, while " +
                "all three action labels stay in the tree",
            tree,
        )
    }

    /**
     * The inertness half of the seam. Per `NetworkCard.kt:33-37,47`, `sharedInstanceOnline` only ever
     * matters through the conjunction at `:51`, so with the shared flag still `true` this state renders the
     * card exactly as the non-shared default does. The assertion below compares the recorded tree with
     * `NetworkCard-expanded.txt` on every byte except the header, so the claim is pinned rather than
     * narrated: an extraction that reads `sharedInstanceOnline` anywhere else — or a hint that leaks into
     * the non-disabled branch — drifts here.
     */
    @Test
    fun sharedInstanceOfflineCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, isSharedInstance = true, sharedInstanceOnline = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_network_title),
            resText(R.string.settings_network_interfaces_description),
            resText(R.string.settings_network_view_status),
            resText(R.string.settings_network_manage_interfaces),
            resText(R.string.settings_network_ble_connections),
        )
        assertTreeLacksContent(tree, resText(R.string.settings_network_interfaces_shared_hint))
        assertSnapshot(
            "NetworkCard-sharedInstanceOffline",
            "expanded card with isSharedInstance true and sharedInstanceOnline false (Columba fell back " +
                "to its own instance): the configure-interfaces copy is back and the tree is byte-identical " +
                "to NetworkCard-expanded.txt apart from this header",
            tree,
        )
        if (!recordRequested()) {
            assertBodiesIdentical("NetworkCard-expanded", tree)
        }
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        isExpanded: Boolean,
        isSharedInstance: Boolean = false,
        sharedInstanceOnline: Boolean = true,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    NetworkCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        onViewStatus = {},
                        onManageInterfaces = {},
                        onBleConnections = {},
                        isSharedInstance = isSharedInstance,
                        sharedInstanceOnline = sharedInstanceOnline,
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
     * Every line of [tree] except the `# <state>` header must match the body of golden [otherName]
     * byte-for-byte — the harness-level statement that two different argument sets render one tree.
     */
    private fun assertBodiesIdentical(
        otherName: String,
        tree: String,
    ) {
        val other = snapshotFile(otherName)
        assertTrue(
            "Golden '${other.path}' is missing, so the inertness comparison against it cannot run.",
            other.exists(),
        )
        assertEquals(
            "The state above renders a different tree than golden '$otherName', so the parameter it " +
                "differs on is not inert after all",
            stripHeader(other.readText(Charsets.UTF_8)).trim(),
            tree.trim(),
        )
    }

    /**
     * Record-or-compare against `app/src/test/resources/semantics/<name>.txt`, header line included —
     * the `# <state>` line is part of the golden, so a re-record that changes the described state changes
     * the file byte-for-byte and shows up in review.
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

    /** Drops the leading `# <state>` comment line, keeping the semantics body that follows. */
    private fun stripHeader(golden: String): String = golden.lines().dropWhile { it.startsWith("#") }.joinToString("\n")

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
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600
    }
}
