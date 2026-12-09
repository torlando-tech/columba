package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.components.LocalCapabilities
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
 * Layer A for [AdvancedCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility
 * tree of the real card over its plain-data seam — expansion, the two `LocalCapabilities` performance
 * flags, the five toggle states, the two pending-restart flags and `isRestarting` — for every state the
 * Settings screen can put it in.
 *
 * The card takes no ViewModel (`AdvancedCard.kt:71-92`): everything it renders is a parameter or the
 * ambient capabilities, so each golden is produced by pinning those and nothing else. That is also what
 * makes the tree worth recording in full: the section labels, the `Filter Options` affordance, the
 * `(pending)` restart row and each switch's `ToggleableState` are exactly what a `:ui` extraction could
 * silently reformat, re-order or gate away.
 *
 * Two gates decide what is in the tree at all, and both are characterized rather than assumed:
 * `LocalCapabilities.current.performance.shareInstanceHosting` / `.announceIngressFilter`
 * (`AdvancedCard.kt:93-94,135,215`) — the local's default is `BackendCapabilities.UNKNOWN`, i.e. both
 * sections hidden, which is why the capable states republish it explicitly and
 * [AdvancedCard-withoutBackendCapabilities] does not — and `BuildConfig.CRASH_REPORTING_AVAILABLE`, a
 * *build* gate: the task these tests run in (`testNoSentryKotlinBackendDebug`) has it false, so the
 * Crash Reports switch is not composed here and every golden says so. Characterizing the other flavour's
 * row would need a second test task, which is out of scope for this harness; what is pinned is that a
 * build without Sentry shows no crash toggle.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`), not
 * [snapshotAllWindows][network.columba.app.test.snapshotAllWindows]: the card hosts no dialog or sheet.
 * Each tree is captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits
 * the frame (plan §2.1 note 4); the frame's width is the helper's 640 dp, which no assertion here
 * depends on — the reachability contract belongs to layer C, where the width is a real phone's.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must
 * omit the flag entirely.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AdvancedCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun expandedCapableCard_matchesSemanticsSnapshot() {
        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_advanced_title),
            resText(R.string.settings_advanced_transport_title),
            resText(R.string.settings_advanced_transport_description),
            resText(R.string.settings_advanced_share_title),
            resText(R.string.settings_advanced_share_description),
            resText(R.string.settings_advanced_filter_title),
            resText(R.string.settings_advanced_filter_description),
            resText(R.string.settings_advanced_filter_options),
            resText(R.string.settings_threads_title),
            resText(R.string.settings_threads_description),
            resText(R.string.settings_advanced_autostart_title),
            resText(R.string.settings_advanced_autostart_description),
            resText(R.string.collapsible_card_collapse),
            TAG_TRANSPORT,
            TAG_ANNOUNCE_FILTER,
            TAG_THREADS,
            TAG_AUTO_START,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_expand),
            resText(R.string.settings_advanced_restart_pending),
            resText(R.string.settings_advanced_restarting),
            resText(R.string.crash_reporting_title),
        )
        assertSnapshot(
            "AdvancedCard-expanded",
            "expanded card on a backend that supports shared-instance hosting and the announce filter: " +
                "transport node on, share instance hosting on, filter announces on with its Filter " +
                "Options button, threads off, start-on-boot on, nothing pending",
            tree,
        )
    }

    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_advanced_title),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_advanced_transport_title),
            resText(R.string.settings_advanced_share_title),
            resText(R.string.settings_threads_title),
            resText(R.string.settings_advanced_filter_options),
            TAG_TRANSPORT,
            TAG_THREADS,
        )
        assertSnapshot(
            "AdvancedCard-collapsed",
            "collapsed card: header title and the expand chevron only, every section of the animated " +
                "body absent",
            tree,
        )
    }

    @Test
    fun cardWithoutBackendCapabilities_matchesSemanticsSnapshot() {
        renderCard(capabilities = null)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_advanced_title),
            resText(R.string.settings_advanced_transport_title),
            resText(R.string.settings_threads_title),
            resText(R.string.settings_advanced_autostart_title),
            TAG_TRANSPORT,
            TAG_THREADS,
            TAG_AUTO_START,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_advanced_share_title),
            resText(R.string.settings_advanced_share_description),
            resText(R.string.settings_advanced_filter_title),
            resText(R.string.settings_advanced_filter_description),
            resText(R.string.settings_advanced_filter_options),
            TAG_ANNOUNCE_FILTER,
        )
        assertSnapshot(
            "AdvancedCard-withoutBackendCapabilities",
            "expanded card on the default UNKNOWN capabilities: the Share Instance and Filter Announces " +
                "sections are gated out entirely, transport node, threads and start-on-boot remain",
            tree,
        )
    }

    @Test
    fun cardWithPendingChanges_matchesSemanticsSnapshot() {
        renderCard(
            shareInstanceHostingPending = true,
            announceFilterPending = true,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_advanced_restart_pending),
            resText(R.string.settings_advanced_restart),
            resText(R.string.settings_advanced_filter_options),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_advanced_restarting),
        )
        assertSnapshot(
            "AdvancedCard-pendingRestart",
            "expanded card with both a shared-instance change and an announce-filter change awaiting a " +
                "restart: one pending line and one enabled inline Restart button under each toggle",
            tree,
        )
    }

    @Test
    fun cardWhileRestarting_matchesSemanticsSnapshot() {
        renderCard(
            shareInstanceHostingPending = true,
            isRestarting = true,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_advanced_restart_pending),
            resText(R.string.settings_advanced_restarting),
        )
        assertTreeLacksExactText(
            tree,
            resText(R.string.settings_advanced_restart),
        )
        assertSnapshot(
            "AdvancedCard-restarting",
            "expanded card while a service restart is in flight: the inline Restart button replaced by " +
                "a spinner and 'Restarting…', and disabled",
            tree,
        )
    }

    @Test
    fun cardWithAnnounceFilterDisabled_matchesSemanticsSnapshot() {
        renderCard(announceFilterEnabled = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_advanced_filter_title),
            resText(R.string.settings_advanced_filter_description),
            TAG_ANNOUNCE_FILTER,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_advanced_filter_options),
        )
        assertSnapshot(
            "AdvancedCard-announceFilterOff",
            "expanded card with the announce-filter master toggle off: the filter section stays, its " +
                "Filter Options button is gone",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        isExpanded: Boolean = true,
        capabilities: BackendCapabilities? = CAPABLE_BACKEND,
        shareInstanceHostingPending: Boolean = false,
        announceFilterEnabled: Boolean = true,
        announceFilterPending: Boolean = false,
        isRestarting: Boolean = false,
    ) {
        // The indeterminate `CircularProgressIndicator` of the restarting state never idles, so that
        // one state is settled by hand instead of with waitForIdle (plan §2.1 note 5).
        if (isRestarting) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            ColumbaTheme {
                val content: @Composable () -> Unit = {
                    withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                        AdvancedCard(
                            isExpanded = isExpanded,
                            onExpandedChange = {},
                            transportNodeEnabled = true,
                            onTransportNodeToggle = {},
                            shareInstanceHostingEnabled = true,
                            onShareInstanceHostingToggle = {},
                            shareInstanceHostingPending = shareInstanceHostingPending,
                            onRestartReticulum = {},
                            announceFilterEnabled = announceFilterEnabled,
                            announceFilterPending = announceFilterPending,
                            onAnnounceFilterToggle = {},
                            onOpenAnnounceFilter = {},
                            isRestarting = isRestarting,
                            threadsEnabled = false,
                            onThreadsToggle = {},
                            autoStartOnBoot = true,
                            onAutoStartOnBootChange = {},
                        )
                    }
                }
                if (capabilities == null) {
                    // No provider at all: the card sees `LocalCapabilities`' own default.
                    content()
                } else {
                    CompositionLocalProvider(LocalCapabilities provides capabilities, content = content)
                }
            }
        }
        if (isRestarting) {
            repeat(FRAMES_WITHOUT_IDLE) { composeRule.mainClock.advanceTimeByFrame() }
        } else {
            composeRule.waitForIdle()
        }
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
     * Absence of a semantics node whose entire `Text` property is this string (`Text = '[Restart]'`).
     * [assertTreeLacksContent] reads the tree as one blob, which is right for a value nothing else
     * spells and wrong for `Restart`, a prefix of the `Restarting…` label the same state does render.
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

    companion object {
        /** A backend that supports both gated sections, so the card renders its complete body. */
        private val CAPABLE_BACKEND: BackendCapabilities =
            BackendCapabilities.UNKNOWN.copy(
                performance =
                    BackendCapabilities.UNKNOWN.performance.copy(
                        shareInstanceHosting = true,
                        announceIngressFilter = true,
                    ),
            )

        /** The card's own locators, restated here because the golden asserts they are in the tree. */
        private const val TAG_TRANSPORT = "transport_node_toggle"
        private const val TAG_ANNOUNCE_FILTER = "announce_filter_toggle"
        private const val TAG_THREADS = "threads_enabled_toggle"
        private const val TAG_AUTO_START = "auto_start_on_boot_toggle"

        /** Tall enough that the whole card composes inside the frame, so the golden is not a prefix. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 2400

        /** Enough frames to finish the expand animation with the clock parked. */
        private const val FRAMES_WITHOUT_IDLE = 30
    }
}
