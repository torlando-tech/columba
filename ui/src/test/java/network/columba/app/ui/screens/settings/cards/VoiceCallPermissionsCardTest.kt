package network.columba.app.ui.screens.settings.cards

import android.app.Application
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
import network.columba.app.ui.R
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
 * The card's other actions are intents the caller resolves: each still-missing
 * permission row renders an `Open Settings` button whose grant callback is
 * recorded by [VoiceCallPermissionsCardRecorder]. The settings intents
 * themselves — and the poll timing that feeds the flags — are the :app
 * binding's contract, pinned by `VoiceCallPermissionsCardBindingTest`.
 *
 * Version guards are part of the contract, so they are tested rather than
 * assumed: below Android 10 nothing renders at all (`:62-64`) and below
 * Android 14 the full-screen row is absent (`:74`, `:267-279`).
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
    fun microphoneRowAction_reportsThroughTheSeam() {
        renderCard()

        actionButtonInRow(0).performClick()

        assertEquals(
            "the microphone row's action must ask the caller for the settings page",
            1,
            recorder.microphoneGrants.size,
        )
    }

    @Test
    fun overlayRowAction_reportsThroughTheSeam() {
        renderCard()

        actionButtonInRow(1).performClick()

        assertEquals(
            "the overlay row must ask the caller to start the helper's overlay intent",
            1,
            recorder.overlayGrants.size,
        )
    }

    @Test
    fun fullScreenRowAction_reportsThroughTheSeam() {
        renderCard()

        actionButtonInRow(2).performClick()

        assertEquals(
            "the full-screen row must ask the caller to start the helper's full-screen intent",
            1,
            recorder.fullScreenGrants.size,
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
            1,
            recorder.fullScreenGrants.size,
        )
    }

    /**
     * Non-vacuity for the microphone flag: it is rendered from the state the caller passes, so a card that
     * quietly re-read the OS instead of the given state would fail this.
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
     * The checking-status body publishes no actions at all, so a click aimed at a row before the caller's
     * first read lands would hit nothing (`VoiceCallPermissionsCard.kt:72`, `:207-208`).
     */
    @Test
    fun permissionCheckStillPending_offersNoAction() {
        renderCard(isCheckingStatus = true)

        assertEquals(
            "the spinner branch has no permission row, therefore no settings action",
            0,
            voiceCallPermActionButtonsByPosition(composeRule).size,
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
        isCheckingStatus: Boolean = false,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                // The band `SettingsScreen` really gives the card, scrolling column included. At the phone
                // portrait pinned by `@Config` the expanded card fits the window, so no test here needs to
                // scroll.
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    recorder.Card(
                        isExpanded = isExpanded,
                        allowVoiceCalls = allowVoiceCalls,
                        permissions = permissions,
                        isCheckingStatus = isCheckingStatus,
                    )
                }
            }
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

    /** The whole composition's semantics tree, for counting markers a merged container reports. */
    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

}
