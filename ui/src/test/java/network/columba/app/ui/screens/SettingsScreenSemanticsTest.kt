package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.mockk.clearAllMocks
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.SettingsState
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [SettingsScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 094):
 * the merged accessibility tree of the real screen in the three shapes the screen itself switches on —
 *  - the ordinary settings list (every card collapsed, which is the state the list is opened in),
 *  - `isLoading` (a centred progress box; none of the cards exist yet),
 *  - the shared-instance banner plus the service-restart banner, which the screen inserts above the
 *    card list from state alone.
 *
 * Only collapsed shapes are recorded on purpose: the About card's body prints `BuildConfig` values
 * (git commit, build date), which change with every build, and each card body is characterized by its
 * own issue (116-134). What this file pins is the screen: chrome, the card set and their order, the
 * banner branch, and the loading branch.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `ui/src/test/resources/semantics/` instead of asserting against them
 * (omit the flag, or pass `-PrecordTexts=false`, to assert against what is already recorded).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @After
    fun clearHarnessMocks() {
        clearAllMocks()
    }

    @Test
    fun allCardsCollapsed_matchesSemanticsSnapshot() {
        SettingsScreenHarness(composeRule).show()
        val tree = rootTree()
        assertSnapshot(
            name = "SettingsScreen-allCardsCollapsed",
            state =
                "loaded with every settings card collapsed, no shared-instance banner, no restart " +
                    "banner; the card bodies (and with them the About card's build-dependent rows) " +
                    "are not composed",
            tree = tree,
        )
        assertTreeHasContent(tree, resText(R.string.settings_title), *CARD_TITLES.map { resText(it) }.toTypedArray())
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_network_view_status),
            resText(R.string.about_git_commit),
            resText(R.string.service_restart_banner),
            resText(R.string.settings_shared_header_connected),
        )
    }

    @Test
    fun loading_matchesSemanticsSnapshot() {
        SettingsScreenHarness(composeRule, SettingsState(isLoading = true)).show()
        val tree = rootTree()
        assertSnapshot(
            name = "SettingsScreen-loading",
            state =
                "isLoading: the Scaffold title only plus the indeterminate progress box; no card " +
                    "headers, no banner, no scrolling column",
            tree = tree,
        )
        assertTreeHasContent(tree, resText(R.string.settings_title))
        assertTreeLacksContent(tree, *CARD_TITLES.map { resText(it) }.toTypedArray())
    }

    @Test
    fun sharedInstanceAndRestartBanners_matchSemanticsSnapshot() {
        SettingsScreenHarness(
            composeRule,
            SettingsState(
                isLoading = false,
                isSharedInstance = true,
                sharedInstanceOnline = true,
                preferOwnInstance = true,
                isRestarting = true,
            ),
        ).show()
        val tree = rootTree()
        assertSnapshot(
            name = "SettingsScreen-sharedInstanceAndRestart",
            state =
                "loaded while using a shared instance that is online and while the service is " +
                    "restarting: the shared-instance banner (collapsed, connected wording) and the " +
                    "restart banner both sit above the card list, which itself is unchanged",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.settings_shared_header_connected),
            resText(R.string.service_restart_banner),
            resText(R.string.settings_network_title),
        )
        assertTreeLacksContent(tree, resText(R.string.settings_shared_header_own))
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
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
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional):\n" +
                differenceReport(recorded, contents),
            recorded.trim() == contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** First differing line pair, so a drift failure points at the node that moved. */
    private fun differenceReport(
        recorded: String,
        actual: String,
    ): String {
        val recordedLines = recorded.trim().lines()
        val actualLines = actual.trim().lines()
        val index =
            (0 until maxOf(recordedLines.size, actualLines.size))
                .firstOrNull { i -> recordedLines.getOrNull(i) != actualLines.getOrNull(i) }
                ?: return "<files equal after trim>"
        return "first difference at line ${index + 1}:\n" +
            "  recorded: ${recordedLines.getOrNull(index) ?: "<eof>"}\n" +
            "  actual:   ${actualLines.getOrNull(index) ?: "<eof>"}"
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        // Module-aware: this test lives in :ui, so its goldens live in :ui's test
        // resources; the bare-module spelling covers a test task whose working
        // dir is the module dir, the "ui/" spelling one whose dir is the repo root.
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(dir, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        /** Every card header the screen renders, in the order the screen lists them. */
        val CARD_TITLES =
            listOf(
                R.string.settings_network_title,
                R.string.settings_identity_title,
                R.string.settings_privacy_title,
                R.string.settings_notif_card_title,
                R.string.settings_voice_title,
                R.string.settings_announce_title,
                R.string.settings_location_title,
                R.string.settings_map_title,
                R.string.settings_delivery_title,
                R.string.settings_imgcomp_title,
                R.string.settings_bnav_title,
                R.string.settings_theme_title,
                R.string.settings_battery_title,
                R.string.settings_migration_title,
                R.string.settings_share_columba_title,
                R.string.firmware_flashers_title,
                R.string.settings_advanced_title,
                R.string.about_title,
            )
    }
}
