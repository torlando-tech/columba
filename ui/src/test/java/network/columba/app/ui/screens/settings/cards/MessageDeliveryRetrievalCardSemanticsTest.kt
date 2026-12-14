package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.MessageDeliveryRetrievalTestFixtures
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
 * Layer A for [MessageDeliveryRetrievalCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over every seam it reads.
 *
 * The card has exactly one seam — its parameter list (`MessageDeliveryRetrievalCard.kt:77-105`). It holds
 * no ViewModel, reads no `LocalCapabilities` and touches no system service, so the tree below is produced
 * by the production composable with nothing replaced: the only fakes are the no-op callbacks, which are the
 * boundary the pre-existing layer-B class already fakes (plan §0 rule 5). That makes these goldens the
 * whole of what a `:ui` extraction can silently change in copy and structure: the delivery-method label the
 * button echoes, which of the three mutually exclusive relay sections renders, whether the interval header
 * and the Custom chip show the same formatted value, whether the retrieval chips carry `Disabled`, and the
 * sort row's either/or description.
 *
 * Six states, chosen because each one swaps nodes rather than only styling them:
 * collapsed (body gone), the default auto-with-relay body, manual mode with no relay (the
 * `ManualRelayInput` form plus its `View all discovered relays` button, which auto mode never renders),
 * auto mode with no relay (the waiting-for-announces hint that replaces the relay card), propagated delivery
 * with an off-preset interval (the `Custom (…)` label path of both the header and the chip), and retrieval
 * switched off with sorting on (every interval chip `Disabled`, and the sort description flipped).
 *
 * The `lastSyncTimestamp` of the states that show it is two hours old rather than the fixture's 30 seconds:
 * the row renders `formatRelativeTime` against `rememberLifecycleTickerMillis` (`MessageDeliveryRetrievalCard.kt:520-528`),
 * so a seconds-granularity bucket would re-record itself as "31 seconds ago" under a loaded CI box and
 * drift without any behavior change. Two hours keeps the same row in the golden with a bucket an order of
 * magnitude wider than any scheduling jitter.
 *
 * Trees are captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] (plan §2.1 item 4): the card
 * body is one non-lazy `Column`, and a frame this tall shows a reviewer that the recorded body is the whole
 * card rather than a viewport slice.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `ui/src/test/resources/semantics/`; compare runs must omit the flag entirely (plan §7.0,
 * vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageDeliveryRetrievalCardSemanticsTest {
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
            resText(R.string.settings_delivery_title),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_delivery_description),
            resText(R.string.settings_delivery_default_method),
            resText(R.string.settings_delivery_retrieval_section),
            resText(R.string.settings_delivery_size_section),
            resText(R.string.settings_delivery_sort_section),
        )
        assertSnapshot(
            "MessageDeliveryRetrievalCard-collapsed",
            "collapsed card: the header title and the expand chevron, every body section absent",
            tree,
        )
    }

    @Test
    fun expandedAutoSelectWithRelay_matchesSemanticsSnapshot() {
        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_delivery_description),
            resText(R.string.settings_delivery_default_method),
            resText(R.string.settings_delivery_direct),
            resText(R.string.settings_delivery_retry_title),
            resText(R.string.settings_delivery_my_relay),
            resText(R.string.settings_delivery_auto_select),
            resText(R.string.settings_delivery_currently, MessageDeliveryRetrievalTestFixtures.Constants.RELAY_NAME_DEFAULT),
            resText(R.string.settings_delivery_tap_to_view),
            resText(R.string.settings_delivery_auto_marker),
            resText(R.string.settings_delivery_relay_cd),
            quantityText(R.plurals.settings_delivery_hops_away, DEFAULT_HOPS, DEFAULT_HOPS),
            resText(R.string.settings_delivery_manage_preferred),
            resText(R.string.settings_delivery_retrieval_section),
            resText(R.string.settings_delivery_auto_retrieve),
            resText(R.string.settings_delivery_retrieval_interval, "60min"),
            "1h",
            "12h",
            resText(R.string.settings_delivery_custom),
            resText(R.string.settings_delivery_sync_now),
            resText(R.string.settings_delivery_last_sync, quantityText(R.plurals.settings_delivery_hours_ago, 2, 2)),
            resText(R.string.settings_delivery_size_section),
            resText(R.string.settings_delivery_size_limit, "1 MB"),
            "1 MB",
            resText(R.string.settings_delivery_unlimited),
            resText(R.string.settings_delivery_sort_section),
            resText(R.string.settings_delivery_sort_sender),
            resText(R.string.settings_delivery_sort_sender_off),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_delivery_propagated),
            resText(R.string.settings_delivery_no_relay_configured),
            resText(R.string.settings_delivery_no_relay_selected),
            resText(R.string.settings_delivery_view_all),
            resText(R.string.settings_delivery_hash_label),
            resText(R.string.settings_delivery_sort_sender_on),
        )
        assertSnapshot(
            "MessageDeliveryRetrievalCard-expandedAutoWithRelay",
            "expanded card, direct delivery, auto-select with a 2-hop relay, auto-retrieve on at the 1h " +
                "preset, 1 MB size limit, sort off: all five body sections with the relay card marked (auto)",
            tree,
        )
    }

    @Test
    fun expandedManualModeWithoutRelay_matchesSemanticsSnapshot() {
        renderCard(
            isAutoSelect = false,
            currentRelayName = null,
            currentRelayHops = null,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_delivery_use_specific),
            resText(R.string.settings_delivery_no_relay_selected),
            resText(R.string.settings_delivery_view_all),
            resText(R.string.settings_delivery_or_enter_hash),
            resText(R.string.settings_delivery_hash_prompt),
            resText(R.string.settings_delivery_hash_label),
            // The hash field's placeholder ("32-character hex") is drawn rather than published to semantics,
            // so the manual form is pinned by its prompt, its field labels and its button instead.
            resText(R.string.settings_delivery_nickname_label),
            resText(R.string.settings_delivery_set_relay),
            resText(R.string.settings_delivery_manage_preferred),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_delivery_auto_marker),
            resText(R.string.settings_delivery_tap_to_view),
            resText(R.string.settings_delivery_currently, MessageDeliveryRetrievalTestFixtures.Constants.RELAY_NAME_DEFAULT),
            resText(R.string.settings_delivery_no_relay_configured),
        )
        assertSnapshot(
            "MessageDeliveryRetrievalCard-expandedManualNoRelay",
            "expanded card with use-specific-relay selected and no relay configured: the discovered-relays " +
                "button and the manual destination-hash form, no relay card and no (auto) marker",
            tree,
        )
    }

    @Test
    fun expandedAutoSelectWithoutRelay_matchesSemanticsSnapshot() {
        renderCard(
            currentRelayName = null,
            currentRelayHops = null,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_delivery_auto_select),
            resText(R.string.settings_delivery_no_relay_configured),
            resText(R.string.settings_delivery_manage_preferred),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_delivery_no_relay_selected),
            resText(R.string.settings_delivery_view_all),
            resText(R.string.settings_delivery_hash_label),
            resText(R.string.settings_delivery_tap_to_view),
            resText(R.string.settings_delivery_auto_marker),
        )
        assertSnapshot(
            "MessageDeliveryRetrievalCard-expandedAutoNoRelay",
            "expanded card in auto-select mode before any relay announce: the waiting-for-announces hint " +
                "takes the relay card's place, the manual form stays hidden",
            tree,
        )
    }

    @Test
    fun expandedPropagatedWithOffPresetInterval_matchesSemanticsSnapshot() {
        renderCard(
            defaultMethod = "propagated",
            retrievalIntervalSeconds = MessageDeliveryRetrievalTestFixtures.Constants.CUSTOM_INTERVAL_VALID,
        )

        val tree = tree()
        val intervalLabel = "120min"
        assertTreeHasContent(
            tree,
            resText(R.string.settings_delivery_propagated),
            resText(R.string.settings_delivery_retrieval_interval, intervalLabel),
            resText(R.string.settings_delivery_custom_value, intervalLabel),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_delivery_direct),
            resText(R.string.settings_delivery_retrieval_interval, "60min"),
        )
        assertSnapshot(
            "MessageDeliveryRetrievalCard-expandedPropagatedCustomInterval",
            "expanded card on propagated delivery with a 7200 s interval, which is none of the four " +
                "presets: the interval header and the Custom chip both carry the formatted 120min value",
            tree,
        )
    }

    @Test
    fun expandedRetrievalDisabledAndSortBySenderTime_matchesSemanticsSnapshot() {
        renderCard(
            autoRetrieveEnabled = false,
            lastSyncTimestamp = null,
            sortMessagesBySentTime = true,
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_delivery_auto_retrieve),
            resText(R.string.settings_delivery_sort_sender_on),
        )
        // The four presets plus the Custom chip are disabled together with auto-retrieve; the flag rides
        // on the merged chip node, so counting it is the wiring check.
        assertDisabledNodeCount(tree, DISABLED_INTERVAL_CHIPS)
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_delivery_sort_sender_off),
            resText(R.string.settings_delivery_last_sync, quantityText(R.plurals.settings_delivery_hours_ago, 2, 2)),
        )
        assertSnapshot(
            "MessageDeliveryRetrievalCard-expandedRetrievalDisabledSortedOn",
            "expanded card with auto-retrieve off, no recorded sync and sender-clock sorting on: the " +
                "interval chips disabled, the last-sync row gone, the sort description flipped",
            tree,
        )
    }

    // ========== Rendering ==========

    /**
     * Render the real card at [GOLDEN_WINDOW_HEIGHT_DP]; every parameter is a plain value, so no seam needs
     * replacing and the composables under test are the production ones.
     */
    @Suppress("LongParameterList") // The card takes eleven values; golden states name them.
    private fun renderCard(
        isExpanded: Boolean = true,
        defaultMethod: String = "direct",
        tryPropagationOnFail: Boolean = false,
        currentRelayName: String? = MessageDeliveryRetrievalTestFixtures.Constants.RELAY_NAME_DEFAULT,
        currentRelayHops: Int? = DEFAULT_HOPS,
        isAutoSelect: Boolean = true,
        autoRetrieveEnabled: Boolean = true,
        retrievalIntervalSeconds: Int = MessageDeliveryRetrievalTestFixtures.Constants.DEFAULT_INTERVAL_SECONDS,
        lastSyncTimestamp: Long? = MessageDeliveryRetrievalTestFixtures.timestampHoursAgo(2),
        incomingMessageSizeLimitKb: Int = 1024,
        sortMessagesBySentTime: Boolean = false,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    MessageDeliveryRetrievalCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        defaultMethod = defaultMethod,
                        tryPropagationOnFail = tryPropagationOnFail,
                        currentRelayName = currentRelayName,
                        currentRelayHops = currentRelayHops,
                        isAutoSelect = isAutoSelect,
                        onMethodChange = {},
                        onTryPropagationToggle = {},
                        onAutoSelectToggle = {},
                        onAddManualRelay = { _, _ -> },
                        autoRetrieveEnabled = autoRetrieveEnabled,
                        retrievalIntervalSeconds = retrievalIntervalSeconds,
                        lastSyncTimestamp = lastSyncTimestamp,
                        isSyncing = false,
                        onAutoRetrieveToggle = {},
                        onIntervalChange = {},
                        onSyncNow = {},
                        onViewMoreRelays = {},
                        onManagePropagationNodes = {},
                        incomingMessageSizeLimitKb = incomingMessageSizeLimitKb,
                        onIncomingMessageSizeLimitChange = {},
                        sortMessagesBySentTime = sortMessagesBySentTime,
                        onSortMessagesBySentTimeToggle = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    /** Plural text as the card renders it: pluralStringResource resolves the quantity, getString does not. */
    private fun quantityText(
        id: Int,
        quantity: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources
            .getQuantityString(id, quantity, *args)

    /**
     * Exactly [expected] nodes must carry the printer's Disabled flag: the tree's own spelling of the
     * `enabled` wiring, which no other layer pins as a count.
     */
    private fun assertDisabledNodeCount(
        tree: String,
        expected: Int,
    ) {
        val actual = Regex("\\[Disabled]").findAll(tree).count()
        assertTrue(
            "expected exactly $expected disabled nodes in the semantics tree, found $actual; " +
                "the captured tree was:\n$tree",
            actual == expected,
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
     * Record-or-compare against `ui/src/test/resources/semantics/<name>.txt`, header line included — the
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
        // Module-aware: this test lives in :ui, so its goldens live in :ui's test
        // resources; the bare-module spelling covers a test task whose working
        // dir is the module dir, the "ui/" spelling one whose dir is the repo root.
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(dir, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    companion object {
        /** The fixture's default relay hop count, restated for the plural strings the tree must show. */
        private const val DEFAULT_HOPS = MessageDeliveryRetrievalTestFixtures.Constants.DEFAULT_HOPS

        /** 1h, 3h, 6h, 12h and Custom: every retrieval-interval chip is disabled with auto-retrieve. */
        private const val DISABLED_INTERVAL_CHIPS = 5

        /** Tall enough that the whole expanded card fits the frame, so the tree is the card, not a slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 2600
    }
}
