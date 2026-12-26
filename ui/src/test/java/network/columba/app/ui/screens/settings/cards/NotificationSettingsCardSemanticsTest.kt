package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.model.NotificationPrivacyLevel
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
 * Layer A for [NotificationSettingsCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over its whole seam — the expansion flag, the master-preference flag
 * and the value-sink callbacks — in the three shapes the Settings screen can put it in.
 *
 * The card reads no ViewModel, no ambient capability and no navigation host: plan §8 triage finds nothing
 * to seed, so each golden is produced by pinning `isExpanded` and `notificationsEnabled` and nothing else
 * (the permission warning stays absent, the privacy level and type flags stay at their defaults). Those
 * two flags are also exactly what the tree must pin, because both select content rather than decoration:
 * `notificationsEnabled` sets the master Switch's `ToggleableState` and gates the body's privacy chooser
 * and type rows, and `isExpanded` decides whether the body is composed at all. Each golden therefore
 * names the expected `ToggleableState` explicitly on top of the byte-for-byte comparison, so a golden
 * captured against the wrong flag cannot pass by matching its own mistake.
 *
 * Recorded states: expanded with notifications on (the state a user with alerts enabled sees: type
 * rows plus privacy chooser), expanded with notifications off (switch `Off`, chooser and rows disabled), and
 * collapsed with notifications on — the shape the card returns to once the master switch has been used
 * and the header folded again, and the only shape that pins the one control the collapsed card still
 * exposes: the Switch lives in the header, not in the animated body, so it survives the collapse that
 * takes the embedded preference content away.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog or sheet. Each is captured
 * inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits the frame and the recorded
 * tree is the card, not a viewport slice (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `ui/src/test/resources/semantics/` instead of asserting; compare runs must omit the flag
 * entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationSettingsCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun expandedCardWithNotificationsOn_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, notificationsEnabled = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_notif_card_title),
            resText(R.string.message_privacy_title),
            resText(R.string.settings_notification_types_title),
            resText(R.string.settings_notif_type_received_message),
            resText(R.string.collapsible_card_collapse),
            SWITCH_ON,
        )
        assertTreeLacksContent(tree, resText(R.string.notif_perm_grant), resText(R.string.collapsible_card_expand))
        assertSnapshot(
            "NotificationSettingsCard-expandedEnabled",
            "expanded card with notifications on: header title, master Switch in ToggleableState On and " +
                "the collapse chevron, then the message privacy chooser and the per-type notification " +
                "rows beneath it",
            tree,
        )
    }

    /**
     * The off state is a different sentence, not a dimmed one: the master switch reads `Off` and the
     * body's privacy chooser and every type row carry the `[Disabled]` marker (their checked states still
     * mirror the stored flags). Both halves are asserted before the golden, so a card that rendered the
     * enabled state under a false flag could not record a golden that then "characterized" that swap.
     */
    @Test
    fun expandedCardWithNotificationsOff_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true, notificationsEnabled = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_notif_card_title),
            resText(R.string.message_privacy_title),
            resText(R.string.settings_notification_types_title),
            SWITCH_OFF,
            "[Disabled]",
        )
        assertSnapshot(
            "NotificationSettingsCard-expandedDisabled",
            "expanded card with notifications off: the same header with the master Switch in " +
                "ToggleableState Off, and the embedded privacy chooser and type rows emitted with " +
                "the Disabled marker",
            tree,
        )
    }

    /**
     * Collapsed, the body lives inside the `AnimatedVisibility` that `CollapsibleSettingsCard.kt:136-145`
     * does not compose when hidden, so neither the privacy section nor the type rows appear in the tree
     * at all — while the master Switch and its `On` state do, because they belong to the header. That
     * asymmetry is the card's most load-bearing layout fact: it is why a user can silence notifications
     * without opening the card, and an extraction that moved the `headerAction` into the body would keep
     * every click test green only by accident.
     */
    @Test
    fun collapsedCardWithNotificationsOn_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false, notificationsEnabled = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_notif_card_title),
            resText(R.string.collapsible_card_expand),
            SWITCH_ON,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.message_privacy_title),
            resText(R.string.settings_notification_types_title),
            resText(R.string.collapsible_card_collapse),
        )
        assertSnapshot(
            "NotificationSettingsCard-collapsedEnabled",
            "collapsed card with notifications on: header title, the master Switch still in " +
                "ToggleableState On and the expand chevron only — privacy and type content uncomposed",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        isExpanded: Boolean,
        notificationsEnabled: Boolean,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    NotificationSettingsCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        notificationsEnabled = notificationsEnabled,
                        onNotificationsEnabledChange = {},
                        notificationPermissionBlocked = false,
                        notificationPermissionPermanentlyDenied = false,
                        onNotificationPermissionAction = {},
                        privacyLevel = NotificationPrivacyLevel.DEFAULT,
                        onPrivacyLevelChange = {},
                        receivedMessage = true,
                        onReceivedMessageToggle = {},
                        receivedMessageFavorite = true,
                        onReceivedMessageFavoriteToggle = {},
                        heardAnnounce = false,
                        onHeardAnnounceToggle = {},
                        announceDirectOnly = true,
                        onAnnounceDirectOnlyToggle = {},
                        announceExcludeTcp = true,
                        onAnnounceExcludeTcpToggle = {},
                        bleConnected = false,
                        onBleConnectedToggle = {},
                        bleDisconnected = false,
                        onBleDisconnectedToggle = {},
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
        private const val GOLDEN_WINDOW_HEIGHT_DP = 2000

        /**
         * How the framework prints the master Switch's toggle state — the tree-level spelling of
         * `notificationsEnabled`, asserted next to the golden so a capture against the wrong flag is caught
         * by a named expectation and not only by the diff.
         */
        private const val SWITCH_ON = "ToggleableState = 'On'"
        private const val SWITCH_OFF = "ToggleableState = 'Off'"
    }
}
