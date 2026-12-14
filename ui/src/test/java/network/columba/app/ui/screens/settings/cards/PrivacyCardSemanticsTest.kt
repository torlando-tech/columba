package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.model.NotificationPrivacyLevel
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
 * Layer A for [PrivacyCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility tree
 * of the real card over its whole seam — the expansion flag, the two restriction booleans and their
 * callbacks, the blocked-peer count, the message-privacy level and its callback — in the shapes the
 * Settings screen can put it in.
 *
 * The card reads no ViewModel, no ambient capability and no navigation host
 * (`PrivacyCard.kt:29-41`): plan §8 triage finds nothing to seed, so each golden is produced by pinning
 * arguments and nothing else. That is also what makes the tree worth recording in full — everything the
 * card shows is either passed in or a string resource, and a `:ui` extraction could silently swap a hint
 * line, drop the blocked-peer badge, stop honouring a switch's checked state, or route the collapse
 * chevron to the wrong callback while every label stayed in place.
 *
 * Six states, one per distinguishable part of that seam: expanded defaults, collapsed, the messages
 * restriction on, the calls restriction on, a non-zero blocked-peer count, and a non-default privacy
 * level. Both hint branches of each restriction are recorded (defaults golden + its golden), the badge
 * only ever appears in one, and the level moves the selection in another — so the six trees together pin
 * every conditional the card contains.
 *
 * The switch states are additionally asserted as an ordered list (`assertSwitchStates`) rather than left
 * to the byte diff: the layer-C fixture reads the two `Switch` nodes by tree order, and this is what pins
 * which recorded node belongs to which setting.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog or sheet. Each is captured
 * inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits the frame and the
 * recorded tree is the card, not a viewport slice (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `ui/src/test/resources/semantics/` instead of asserting; compare runs must omit the
 * flag entirely (finding: `-PrecordTexts=false` still records).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PrivacyCardSemanticsTest {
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
            resText(R.string.settings_privacy_title),
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_privacy_messages_contacts_only),
            resText(R.string.settings_privacy_messages_open_hint),
            resText(R.string.settings_privacy_calls_contacts_only),
            resText(R.string.settings_privacy_calls_open_hint),
            resText(R.string.message_privacy_title),
            resText(R.string.message_privacy_body),
            levelName(NotificationPrivacyLevel.FULL),
            levelName(NotificationPrivacyLevel.NAME_ONLY),
            levelName(NotificationPrivacyLevel.NONE),
            resText(R.string.settings_privacy_blocked_users),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_expand),
            resText(R.string.settings_privacy_messages_blocked_hint),
            resText(R.string.settings_privacy_calls_blocked_hint),
        )
        assertSwitchStates(tree, listOf("Off", "Off", "Off"))
        assertEquals(
            "with nothing blocked the row must announce its label alone",
            "[${resText(R.string.settings_privacy_blocked_users)}]",
            mergedTextOf(tree, resText(R.string.settings_privacy_blocked_users)),
        )
        assertSnapshot(
            "PrivacyCard-expanded",
            "expanded card with every setting at its default: header title and collapse chevron, both " +
                "restriction rows off with their permissive hint lines, the Message Privacy section with " +
                "the 'Name and message' level selected, and a Blocked Users row carrying no count badge",
            tree,
        )
    }

    /**
     * Collapsed is what a user who has never opened the card meets (`SettingsScreen` falls back to
     * `false` for an unvisited card): the body lives inside the `AnimatedVisibility` that
     * `CollapsibleSettingsCard.kt:136-145` does not compose when hidden, which is why every body label is
     * absent from the tree rather than merely off-screen.
     */
    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(tree, resText(R.string.settings_privacy_title), resText(R.string.collapsible_card_expand))
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_privacy_messages_contacts_only),
            resText(R.string.settings_privacy_calls_contacts_only),
            resText(R.string.message_privacy_title),
            resText(R.string.settings_privacy_blocked_users),
        )
        assertEquals(
            "a collapsed card must compose no Switch at all",
            emptyList<String>(),
            toggleStates(tree),
        )
        assertSnapshot(
            "PrivacyCard-collapsed",
            "collapsed card: header title and the expand chevron only, both restriction rows, the " +
                "Message Privacy section and the Blocked Users row still uncomposed",
            tree,
        )
    }

    @Test
    fun messagesRestrictionOn_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, blockUnknownSenders = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_privacy_messages_blocked_hint),
            resText(R.string.settings_privacy_calls_open_hint),
        )
        assertTreeLacksContent(tree, resText(R.string.settings_privacy_messages_open_hint))
        assertSwitchStates(tree, listOf("On", "Off", "Off"))
        assertSnapshot(
            "PrivacyCard-messagesFromContactsOnly",
            "expanded card with the messages restriction on: the first switch 'On' with the blocked " +
                "hint, the calls switch still 'Off' with its permissive hint",
            tree,
        )
    }

    @Test
    fun callsRestrictionOn_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, allowCallsFromContactsOnly = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_privacy_calls_blocked_hint),
            resText(R.string.settings_privacy_messages_open_hint),
        )
        assertTreeLacksContent(tree, resText(R.string.settings_privacy_calls_open_hint))
        assertSwitchStates(tree, listOf("Off", "On", "Off"))
        assertSnapshot(
            "PrivacyCard-callsFromContactsOnly",
            "expanded card with the calls restriction on: the second switch 'On' with the blocked-call " +
                "hint, the messages switch still 'Off' with its permissive hint",
            tree,
        )
    }

    @Test
    fun blockedPeers_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, blockedPeerCount = BLOCKED_PEER_COUNT)

        val tree = tree()
        assertTreeHasContent(tree, resText(R.string.settings_privacy_blocked_users))
        assertEquals(
            "the Blocked Users row is one merged accessibility target, so the count has to render " +
                "inside that row's own text — a count placed anywhere else is invisible to the " +
                "screen-reader user the row is announced to",
            "[${resText(R.string.settings_privacy_blocked_users)}, $BLOCKED_PEER_COUNT]",
            mergedTextOf(tree, resText(R.string.settings_privacy_blocked_users)),
        )
        assertSnapshot(
            "PrivacyCard-withBlockedPeers",
            "expanded card with $BLOCKED_PEER_COUNT blocked peers: the Blocked Users row carrying a " +
                "count badge reading '$BLOCKED_PEER_COUNT' ahead of its chevron, every setting otherwise " +
                "at its default",
            tree,
        )
    }

    @Test
    fun nameOnlyPrivacyLevel_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, notificationPrivacyLevel = NotificationPrivacyLevel.NAME_ONLY)

        val tree = tree()
        assertTreeHasContent(
            tree,
            levelName(NotificationPrivacyLevel.FULL),
            levelName(NotificationPrivacyLevel.NAME_ONLY),
            levelName(NotificationPrivacyLevel.NONE),
            resText(NotificationPrivacyLevel.NAME_ONLY.descriptionRes),
        )
        assertEquals(
            "exactly one privacy-level row may be selected, so the selection cannot be silently " +
                "duplicated across the chooser; the captured tree was:\n$tree",
            1,
            selectedRowMarkerCount(tree),
        )
        assertSnapshot(
            "PrivacyCard-messagePrivacyNameOnly",
            "expanded card with the message-privacy level set to 'Name only': all three level rows " +
                "present with their description lines, the selection moved off the 'Name and message' " +
                "default",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        isExpanded: Boolean = true,
        blockUnknownSenders: Boolean = false,
        allowCallsFromContactsOnly: Boolean = false,
        blockedPeerCount: Int = 0,
        notificationPrivacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.DEFAULT,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    PrivacyCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        blockUnknownSenders = blockUnknownSenders,
                        onBlockUnknownSendersChange = {},
                        allowCallsFromContactsOnly = allowCallsFromContactsOnly,
                        onAllowCallsFromContactsOnlyChange = {},
                        blockedPeerCount = blockedPeerCount,
                        onNavigateToBlockedUsers = {},
                        notificationPrivacyLevel = notificationPrivacyLevel,
                        onNotificationPrivacyLevelChange = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The `Switch`es' reported states in tree order.
     *
     * The tree records a switch as `ToggleableState = 'On'`/`'Off'`, so this pins both which states the
     * card renders and the order the rows appear in — the same order the layer-C fixture relies on when it
     * taps "the first switch" to mean the messages one.
     */
    private fun assertSwitchStates(
        tree: String,
        expected: List<String>,
    ) {
        assertEquals("switch states in the recorded tree", expected, toggleStates(tree))
    }

    private fun toggleStates(tree: String): List<String> = SWITCH_STATE.findAll(tree).map { it.groupValues[1] }.toList()

    /**
     * The whole `Text = '[…]'` value of the single merged node that carries [label].
     *
     * `clickable` merges the row's descendants, so the label and the blocked count are one announced
     * string rather than two nodes; asking for the value instead of a substring keeps a re-ordered or
     * duplicated merge visible.
     */
    private fun mergedTextOf(
        tree: String,
        label: String,
    ): String {
        val lines = tree.lines().filter { it.contains("Text = '[") && it.contains(label) }
        assertEquals("exactly one merged text node should carry '$label'", 1, lines.size)
        return lines[0].substringAfter("Text = '").substringBeforeLast("'")
    }

    /** Rows the chooser marks selected — the level contract, asserted once for the non-default golden. */
    private fun selectedRowMarkerCount(tree: String): Int = SELECTED_MARKER.findAll(tree).count()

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
     * Record-or-compare against `ui/src/test/resources/semantics/<name>.txt`, header line included —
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

    private fun levelName(level: NotificationPrivacyLevel): String = resText(level.displayNameRes)

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        /** The blocked-peer count recorded by [blockedPeers_matchesSemanticsSnapshot]. */
        private const val BLOCKED_PEER_COUNT = 3

        /** A `Switch`'s reported toggle state, as the semantics printer spells it. */
        private val SWITCH_STATE = Regex("""ToggleableState = '(On|Off)'""")

        /** The selection marker a `selectable` row publishes. */
        private val SELECTED_MARKER = Regex("""Selected = 'true'""")
    }
}
