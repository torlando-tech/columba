package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import network.columba.app.R
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for [VoiceCallPermissionsCard] (plan `.scratch/ui-extraction-harness/plan-harness.md` §1): what
 * each touch target really does, and which body the state produces.
 *
 * Two parameters carry callbacks: `onExpandedChange` fires from two different places — the whole card is
 * `clickable` (`VoiceCallPermissionsCard.kt:112-116`) and the header chevron is an `IconButton` doing the
 * same thing (`:172-183`) — and `onAllowVoiceCallsChange` is the header `Switch` (`:168-171`). Both are
 * recorded with their arguments by [VoiceCallPermissionsCardRecorder], so a wrong value fails as loudly as
 * a missing call.
 *
 * The card's other actions are side effects on the OS: each still-missing permission row renders an `Open
 * Settings` button whose `onGrantClick` starts an activity (`:242-279`). Those are read back as the intents
 * the host activity was asked to start. The microphone row builds its intent inside the card, so the real
 * framework action and `package:` data are asserted; the overlay and full-screen rows start what
 * `CallNotificationHelper` hands them, so they are asserted against that helper's sentinel at the card seam
 * (see [VoiceCallPermissionsCardState] for why the helper is the seam and which contract its own unit
 * owns). The full-screen provider is nullable, and its `?.let` guard is pinned here as its own case: no
 * intent may be started when the helper has none.
 *
 * Version and timing guards are part of the contract, so they are tested rather than assumed: below
 * Android 10 nothing renders at all (`:62-64`), below Android 14 the full-screen row is absent
 * (`:74`, `:267-279`), and until the first 500 ms poll lands the body is a spinner with no actions to miss
 * (`:72`, `:207-208`). The poll loop after that first read is unbounded (`:88-96`), so every test here runs
 * with `mainClock.autoAdvance = false` and advances exactly the initial delay — the hanging-`waitForIdle`
 * shape recorded in plan §2.1 item 5.
 *
 * The window is a real phone portrait (`w411dp-h891dp` below) rather than the rule's default viewport, and
 * nothing here scrolls. `performScrollTo` performs its scroll on the composition's scope, so against the
 * frozen clock this rig needs for the card's unbounded poll it never lands: the target below the fold is
 * re-walked forever (`"SDK 34 Main Thread" RUNNABLE` in `SemanticsNode.getPositionInWindow` /
 * `getUnclippedBoundsInRoot`, 200 s+ of CPU with no test event, until the 20 min CI shard timeout cancels
 * the job — measured on `fullScreenRowAction_startsThePermissionHelpersFullScreenIntent`, whose action was
 * the first one resting below the default viewport). Pinning the real window makes every action rest
 * on-screen, and the action getters below assert that instead of scrolling, so a card that ever outgrows
 * the window reddens here instead of hanging the shard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class VoiceCallPermissionsCardTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val permissions = VoiceCallPermissionsCardState()
    private val recorder = VoiceCallPermissionsCardRecorder()

    @Before
    fun installSeams() {
        permissions.stubConstructedHelper()
    }

    @After
    fun removeSeams() {
        permissions.clearSeams()
    }

    @Test
    fun collapsedCardChevronClick_requestsExpansion() {
        renderCard(isExpanded = false)

        clickChevron(R.string.collapsible_card_expand)

        assertEquals("the chevron must request expansion with the toggled value", listOf(true), recorder.expansionRequests)
    }

    @Test
    fun expandedCardChevronClick_requestsCollapse() {
        renderCard()

        clickChevron(R.string.collapsible_card_collapse)

        assertEquals("the chevron must request collapse with the toggled value", listOf(false), recorder.expansionRequests)
    }

    /**
     * The card's own `clickable` is a second, independent expansion surface — the user taps the card, not
     * the chevron. Clicking the title, which belongs to no control of its own, must land on it.
     */
    @Test
    fun cardBodyClick_togglesExpansionThroughTheWholeCardClickable() {
        renderCard(isExpanded = false)

        composeRule
            .onNode(hasText(harnessResText(R.string.settings_voice_title), substring = false))
            .performClick()
        composeRule.waitForIdle()

        assertEquals(
            "tapping the card body must request expansion, not just tapping the chevron",
            listOf(true),
            recorder.expansionRequests,
        )
    }

    @Test
    fun voiceCallSwitchClickWhileOn_reportsDisabled() {
        renderCard(allowVoiceCalls = true)

        composeRule.onNode(isToggleable()).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the switch must report the value it is being flipped to",
            listOf(false),
            recorder.allowVoiceCallsRequests,
        )
    }

    @Test
    fun voiceCallSwitchClickWhileOff_reportsEnabled() {
        renderCard(allowVoiceCalls = false)

        composeRule.onNode(isToggleable()).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(true), recorder.allowVoiceCallsRequests)
    }

    @Test
    fun microphoneRowAction_opensThisAppsSystemDetailsPage() {
        renderCard()

        actionButtonInRow(0).performClick()
        val started = drainStartedIntents()
        assertEquals(
            "the microphone row's action must open this app's system details page, which is where " +
                "RECORD_AUDIO is granted",
            listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            started.map { it.action },
        )
        assertEquals(
            "the details page must be scoped to this package",
            listOf("package:${composeRule.activity.packageName}"),
            started.map { it.dataString },
        )
    }

    @Test
    fun overlayRowAction_startsThePermissionHelpersOverlayIntent() {
        renderCard()

        actionButtonInRow(1).performClick()

        val started = drainStartedIntents()
        assertEquals(
            "the overlay row must start exactly the intent `CallNotificationHelper` provides",
            listOf(VoiceCallPermissionsCardState.OVERLAY_SETTINGS_INTENT),
            started,
        )
    }

    @Test
    fun fullScreenRowAction_startsThePermissionHelpersFullScreenIntent() {
        renderCard()

        actionButtonInRow(2).performClick()

        assertEquals(
            "the full-screen row must start exactly the intent `CallNotificationHelper` provides",
            listOf(VoiceCallPermissionsCardState.FULL_SCREEN_SETTINGS_INTENT),
            drainStartedIntents(),
        )
    }

    /**
     * `getFullScreenIntentSettingsIntent()` is nullable (`CallNotificationHelper.kt:121-130`), and the card
     * guards the call with `?.let` (`VoiceCallPermissionsCard.kt:273-277`). Without that guard the click
     * would reach `startActivity(null)`.
     */
    @Test
    fun fullScreenRowActionWithNoSettingsIntent_startsNothing() {
        permissions.fullScreenSettingsIntent = null
        renderCard()

        actionButtonInRow(2).performClick()

        assertEquals(
            "with no full-screen settings intent to offer the card must not start an activity at all",
            emptyList<Intent>(),
            drainStartedIntents(),
        )
    }

    /**
     * The guarded branch of the row itself: a granted permission keeps its status row and its description
     * (`PermissionRow` gates only its `Button`, `VoiceCallPermissionsCard.kt:311-322`) but loses its action,
     * so the user is not offered a settings page for something they already granted — and the one action
     * that survives is the still-missing row's, not just any button.
     */
    @Test
    fun partiallyGrantedCard_offersAnActionOnlyForTheMissingPermission() {
        permissions.micGranted = true
        permissions.overlayGranted = true
        renderCard()

        val remaining = voiceCallPermActionButtonsByPosition(composeRule)
        assertEquals(
            "two granted rows means one remaining action",
            1,
            remaining.size,
        )
        remaining[0].assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the surviving action must belong to the permission that is still missing",
            listOf(VoiceCallPermissionsCardState.FULL_SCREEN_SETTINGS_INTENT),
            drainStartedIntents(),
        )
    }

    /**
     * Non-vacuity for the microphone flag: it is the one permission the card reads through
     * `ContextCompat.checkSelfPermission` (`VoiceCallPermissionsCard.kt:80-83`), and nothing here stubs
     * that call. Granting only the runtime permission must change the card while the helper seam's flags
     * stay denied — a card that quietly took the mic flag from the helper would fail this.
     */
    @Test
    fun microphoneFlagComesFromTheRuntimePermissionAndNotFromTheHelperSeam() {
        permissions.micGranted = true
        renderCard()

        assertEquals(
            "only overlay and full-screen stay missing, so two actions remain",
            2,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )
        assertEquals(
            "exactly one row is marked granted — the one the permission shadow flipped, which no seam " +
                "stub is answering for",
            1,
            tree().split(harnessResText(R.string.settings_voice_granted)).size - 1,
        )
    }

    /**
     * The pre-poll body publishes no actions at all, so a click aimed at a row before the first read lands
     * would hit nothing (`VoiceCallPermissionsCard.kt:72`, `:207-208`).
     */
    @Test
    fun permissionCheckStillPending_offersNoAction() {
        renderCard(settleFirstPoll = false)

        assertEquals(
            "the spinner branch has no permission row, therefore no settings action",
            0,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )
    }

    /**
     * The 3 s tick is behaviour, not decoration: a user who grants something in Android Settings and comes
     * back to an open page must see the card follow them (`VoiceCallPermissionsCard.kt:88-96`). Deleting
     * the loop would leave every other test here green while the row kept offering a settings page for a
     * permission the user already granted, so this flips the permission underneath a rendered card — the
     * microphone through the runtime shadow, overlay through the seam's answer — advances past one poll,
     * and requires the rows to move.
     */
    @Test
    fun permissionGrantedWhileOpen_isPickedUpByTheNextPoll() {
        renderCard()
        assertEquals(
            "every permission is missing before the grant",
            3,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )

        val pollIntervalMs = 3000L
        permissions.micGranted = true
        permissions.overlayGranted = true
        permissions.applyPermissionShadow(composeRule.activity)
        composeRule.mainClock.advanceTimeBy(pollIntervalMs)
        composeRule.waitForIdle()

        assertEquals(
            "only the permission still missing keeps a settings action after the refresh",
            1,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )
        assertEquals(
            "the two rows whose permission arrived are now marked granted",
            2,
            tree().split(harnessResText(R.string.settings_voice_granted)).size - 1,
        )
        actionButtonInRow(0).performClick()
        assertEquals(
            "the surviving action must belong to the permission that is still missing",
            listOf(VoiceCallPermissionsCardState.FULL_SCREEN_SETTINGS_INTENT),
            drainStartedIntents(),
        )
    }

    @Test
    fun callsDisabled_expandedBodyStillOffersTheMissingPermissionActions() {
        renderCard(allowVoiceCalls = false)

        composeRule
            .onNode(hasText(harnessResText(R.string.settings_voice_calls_disabled), substring = false))
            .assertExists("the disabled master toggle must say so in the expanded body")
        assertEquals(
            "the calls-disabled line is additive: the permission list and its actions stay",
            3,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )
    }

    /** Below Android 14 `needsFullScreenPermission` is false, so the third row is not rendered (`:74`). */
    @Test
    @Config(sdk = [33])
    fun android13Card_omitsTheFullScreenRowAndItsAction() {
        renderCard()

        composeRule
            .onNode(hasText(harnessResText(R.string.settings_voice_perm_fullscreen), substring = false))
            .assertDoesNotExist()
        assertEquals(
            "one action per rendered row on API 33",
            2,
            voiceCallPermActionButtonsByPosition(composeRule).size,
        )
    }

    /**
     * Background-activity-launch restrictions only exist from Android 10, so the card returns without
     * rendering anything below `Q` (`VoiceCallPermissionsCard.kt:62-64`). The window frame stays, which is
     * what proves the composition ran and the card chose to render nothing.
     */
    @Test
    @Config(sdk = [28])
    fun android9Card_rendersNothing() {
        renderCard()

        composeRule
            .onNode(hasText(harnessResText(R.string.settings_voice_title), substring = false))
            .assertDoesNotExist()
        composeRule
            .onNode(hasText(harnessResText(R.string.settings_voice_perm_microphone), substring = false))
            .assertDoesNotExist()
    }

    private fun renderCard(
        isExpanded: Boolean = true,
        allowVoiceCalls: Boolean = true,
        settleFirstPoll: Boolean = true,
    ) {
        permissions.applyPermissionShadow(composeRule.activity)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ColumbaTheme {
                // The band `SettingsScreen` really gives the card, scrolling column included. At the phone
                // portrait pinned by `@Config` the expanded card fits the window, so no test here needs to
                // scroll — see the class KDoc for why scrolling against this frozen clock hangs.
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    recorder.Card(
                        isExpanded = isExpanded,
                        allowVoiceCalls = allowVoiceCalls,
                    )
                }
            }
        }
        if (settleFirstPoll) {
            composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        }
        composeRule.waitForIdle()
    }

    /**
     * The row's `Open Settings` button, asserted to rest inside the window: rows go mic, overlay,
     * full-screen. The assertion replaces a `performScrollTo`, which under the frozen clock retries forever
     * (class KDoc), so this cannot silently start depending on a scroll again.
     */
    private fun actionButtonInRow(row: Int) =
        voiceCallPermActionButtonsByPosition(composeRule)[row]
            .assertIsDisplayed()

    private fun clickChevron(labelRes: Int) {
        composeRule
            .onNodeWithContentDescription(harnessResText(labelRes), useUnmergedTree = true)
            .performClick()
        composeRule.waitForIdle()
    }

    /** Consume the started-activity queue so a second, unexpected intent cannot hide. */
    private fun drainStartedIntents(): List<Intent> =
        generateSequence { shadowOf(composeRule.activity).nextStartedActivity }.toList()

    /** The whole composition's semantics tree, for counting markers a merged container reports. */
    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    companion object {
        /** `VoiceCallPermissionsCard.kt:79` delays 500 ms before the first read; this advances past it. */
        private const val INITIAL_POLL_DELAY_MS = 600L
    }
}
