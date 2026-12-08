package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer A for [LocationSharingCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over every seam it reads.
 *
 * §8 triage first: the card is pure props — 21 values and 16 callbacks
 * (`LocationSharingCard.kt:82-129`). No `hiltViewModel()` in its body, no `LocalCapabilities`
 * read, no singleton, no OS call (`LocationSharingCard.kt` never touches a `Context` except
 * through the three `internal` display-text helpers, which take it as a parameter). So the
 * only seams to drive are the parameters, which is what [LocationSharingCardParams] does, and
 * the card renders without any DI at all.
 *
 * Six states, chosen because each one is a branch of the card's own conditionals rather than
 * another value of an already-pinned branch: the collapsed chrome; the master switch off
 * (which deletes the session section *and* rewrites the group-tracker hint *and* disables that
 * toggle); the background-location tri-state (`Always` / `While using` / `Not granted` — this
 * golden takes the middle, [twoSessionsAlwaysAllowed] the top, [masterSwitchOff] the bottom);
 * one and two active sessions, which is where `Stop All Sharing` appears; the group tracker
 * with a host picked, its chips enabled and its intervals selected; and host mode with no
 * allowed requesters, which is the "all requests blocked" warning rather than a name list.
 *
 * Trees are captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole
 * card fits the frame (plan §2.1 item 4): the expanded card here is roughly 1.2-1.5 thousand
 * dp tall — the tallest of the settings cards — and a tree taken at the host's ~320 dp
 * viewport would characterize a prefix of it instead of the card.
 *
 * Nothing here renders a wall-clock-relative string. `lastTelemetrySendTime` /
 * `lastTelemetryRequestTime` stay `null` and every session's `endTime` stays `null`, because
 * "Last sent: 3 hours ago" and "1h 59m remaining" are functions of the current time and would
 * make the golden drift on a later run; the card's rendering of those props is pinned by
 * `LocationSharingCardTest` instead, where the assertion is presence of the line and not its
 * digits.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/`; compare runs must omit the
 * flag entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocationSharingCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard { it.isExpanded = false }

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_location_title),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_location_description),
            resText(R.string.settings_location_default_duration),
            resText(R.string.settings_location_group_tracker),
        )
        assertSemanticsSnapshot(
            "LocationSharingCard-collapsed",
            "collapsed card with sharing on and no sessions: title, master switch and the expand " +
                "chevron only, the animated body absent",
            tree,
        )
    }

    @Test
    fun masterSwitchOff_matchesSemanticsSnapshot() {
        renderCard {
            it.enabled = false
            it.telemetryCollectorEnabled = true
        }

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_location_title),
            resText(R.string.settings_location_description),
            resText(R.string.settings_location_bg_not_granted),
            resText(R.string.settings_location_bg_tap_grant),
            resText(R.string.settings_location_default_duration),
            resText(R.string.settings_location_precision_label),
            resText(R.string.settings_location_group_tracker),
            resText(R.string.settings_location_share_enable_master),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_location_currently_sharing),
            resText(R.string.settings_location_share_auto),
        )
        assertSemanticsSnapshot(
            "LocationSharingCard-masterOff",
            "expanded card with the master switch off while the group-tracker flag is still stored " +
                "on and no permission is granted: the kill-switch copy, 'Not granted' " +
                "background-location row, no session section, and the group-tracker hint replaced " +
                "by 'Enable Location Sharing above first'",
            tree,
        )
    }

    @Test
    fun foregroundOnlyLocationPermission_matchesSemanticsSnapshot() {
        renderCard { it.hasForegroundLocationPermission = true }

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_location_bg_while_using),
            resText(R.string.settings_location_bg_tap_enable),
            resText(R.string.settings_location_share_auto),
            resText(R.string.settings_location_select_from_contacts),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_location_bg_always),
            resText(R.string.settings_location_bg_not_granted),
        )
        assertSemanticsSnapshot(
            "LocationSharingCard-foregroundOnlyPermission",
            "expanded card with sharing on and only the foreground location permission granted: the " +
                "'While using' middle state of the tri-state row, the picker unselected and the " +
                "interval chips disabled",
            tree,
        )
    }

    @Test
    fun twoSessionsAlwaysAllowed_matchesSemanticsSnapshot() {
        renderCard {
            it.hasBackgroundLocationPermission = true
            it.activeSessions =
                listOf(
                    locationSharingSession(hash = "aa11", name = "Alice"),
                    locationSharingSession(hash = "bb22", name = "Bob"),
                )
        }

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_location_bg_always),
            resText(R.string.settings_location_bg_tap_change),
            resText(R.string.settings_location_currently_sharing),
            "Alice",
            "Bob",
            resText(R.string.settings_location_until_stopped),
            resText(R.string.settings_location_stop),
            resText(R.string.settings_location_stop_all),
        )
        assertSemanticsSnapshot(
            "LocationSharingCard-twoSessions",
            "expanded card with sharing on, the background permission granted and two open sessions " +
                "that never expire: the 'Always' row, both session lines with their own Stop button " +
                "and the Stop All Sharing button the single-session state does not have",
            tree,
        )
    }

    @Test
    fun groupTrackerWithHostSelected_matchesSemanticsSnapshot() {
        renderCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = "bb22"
            it.contacts = listOf(locationSharingContact("aa11", "Alice"), locationSharingContact("bb22", "Bob"))
            it.telemetrySendIntervalSeconds = 900
            it.telemetryRequestEnabled = true
            it.telemetryRequestIntervalSeconds = 1800
            it.telemetryHostModeEnabled = true
            it.telemetryAllowedRequesters = setOf("aa11", "bb22")
        }

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_location_group_description),
            resText(R.string.settings_location_share_with_group),
            resText(R.string.settings_location_group_host),
            "Bob",
            resText(R.string.profile_icon_description),
            harnessResText(R.string.settings_location_send_every, "15min"),
            resText(R.string.settings_location_send_now),
            resText(R.string.settings_location_receive_from_group),
            harnessResText(R.string.settings_location_request_every, "30min"),
            resText(R.string.settings_location_request_now),
            resText(R.string.settings_location_host_group),
            resText(R.string.settings_location_allowed_requesters),
            resText(R.string.settings_location_edit_allowed_cd),
            "Alice, Bob",
            resText(R.string.settings_location_only_selected_hint),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_location_no_contacts_blocked),
            resText(R.string.settings_location_select_from_contacts),
        )
        assertSemanticsSnapshot(
            "LocationSharingCard-groupTrackerWithHost",
            "expanded card sending to the contact Bob as group host, receive on, host mode on with " +
                "both contacts allowed: the host row carries Bob's name and profile-icon " +
                "description instead of the 'Select from contacts…' placeholder, the 15min and 30min " +
                "chips are the selected ones of their rows, and the allowed-requesters summary lists " +
                "both names",
            tree,
        )
    }

    @Test
    fun hostModeWithoutAllowedRequesters_matchesSemanticsSnapshot() {
        renderCard {
            it.telemetryHostModeEnabled = true
            it.contacts = listOf(locationSharingContact("aa11", "Alice"))
        }

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_location_allowed_requesters),
            resText(R.string.settings_location_no_contacts_blocked),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_location_only_selected_hint),
        )
        assertSemanticsSnapshot(
            "LocationSharingCard-hostModeNoRequesters",
            "expanded card with host mode on and nobody allowed: the allowed-requesters header and " +
                "the error-tinted 'all requests blocked' warning in place of the name list and its " +
                "hint",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = harnessResText(id, *args)

    /** Render the real card in a frame tall enough for the whole expanded body. */
    private fun renderCard(
        params: (LocationSharingCardParams) -> Unit = {},
    ) {
        val spec = LocationSharingCardParams().also(params)
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    LocationSharingCardRecorder().Card(spec)
                }
            }
        }
        composeRule.waitForIdle()
    }

    companion object {
        /**
         * Tall enough that the tallest state here fits the frame, so the tree is the card and not a
         * viewport slice. [withWindowHeightDp] measures its frame with `requiredSize`, so a shorter
         * frame would not clip the tree but *would* squeeze the card's last rows to zero height and
         * record a body no user could read.
         */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 3000
    }
}
