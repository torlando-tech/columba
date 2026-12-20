package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [PrivacyCard]: Robolectric over the real production composable,
 * faked only at its seams — recording lambdas for the five callbacks the card can invoke
 * (`PrivacyCard.kt:29-41`), which are its only observable effect. There is no ViewModel, no capability
 * lookup and no navigation host behind them, so every edit the user can make has to arrive as the exact
 * value the Settings repository will persist, and these tests pin that value and the exact number of
 * emissions, not just "a callback fired".
 *
 * Covered: both header affordances of `CollapsibleSettingsCard` (chevron and clickable title row)
 * requesting the toggled expansion and nothing else; each of the two `Switch`es emitting its new value in
 * both directions — on→off as well as off→on — with the other setting's sink left untouched; that a
 * privacy-level row emits exactly the level it names, including when a different level was selected
 * before, and that for a given input exactly one level row reports selected while the other two do not; the
 * Blocked Users row routing one tap to `onNavigateToBlockedUsers`; the count badge appearing only for a
 * non-zero count; and the guarded path, i.e. a collapsed card composing neither switch nor navigation
 * row, so nothing can be emitted from it at all.
 *
 * The two switches carry no text of their own, so [messagesSwitch] / [callsSwitch] pick them by the state
 * the render was set up to produce — the row whose input was `false` is the only `Off` toggleable, and
 * [assertToggleStates] proves that premise before the tap. The pair's order in the recorded tree is the
 * other half of that pin, and it is fixed by the layer-A goldens
 * (`PrivacyCard-messagesFromContactsOnly.txt` marks the first switch `On`,
 * `PrivacyCard-callsFromContactsOnly.txt` the second).
 *
 * Every tap goes through `performClick()` after `performScrollTo()`, never
 * `performSemanticsAction(OnClick)`: the card is taller than the Robolectric window, and an injected tap
 * on a node outside it no-ops silently (finding `robolectric-verticalscroll-scroll-execution.md`), which
 * would turn the "no emission" assertions into tautologies — a control that was never reached looks
 * exactly like a control that emits nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PrivacyCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every value each seam emitted, in order; navigation is a count because the callback carries none. */
    private class Recorder {
        val expansionRequests = mutableListOf<Boolean>()
        val messageSettingChanges = mutableListOf<Boolean>()
        val callSettingChanges = mutableListOf<Boolean>()
        val privacyLevelChanges = mutableListOf<NotificationPrivacyLevel>()
        var navigationRequests = 0

        fun assertNoSettingChanged() {
            assertEquals("the messages switch emitted unexpectedly", emptyList<Boolean>(), messageSettingChanges)
            assertEquals("the calls switch emitted unexpectedly", emptyList<Boolean>(), callSettingChanges)
            assertEquals(
                "the privacy-level chooser emitted unexpectedly",
                emptyList<NotificationPrivacyLevel>(),
                privacyLevelChanges,
            )
        }
    }

    // ========== Header tests ==========

    @Test
    fun header_displaysCardTitle() {
        setUpCard()

        composeRule.onNodeWithText("Privacy").assertIsDisplayed()
    }

    // ========== Expansion (delegated to CollapsibleSettingsCard) ==========

    @Test
    fun expandedCard_collapseChevronClick_requestsCollapseAndNothingElse() {
        val recorder = Recorder()
        setUpCard(recorder = recorder)

        composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)).performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
        recorder.assertNoSettingChanged()
        assertEquals("tapping the chevron must not navigate", 0, recorder.navigationRequests)
    }

    @Test
    fun collapsedCard_expandChevronClick_requestsExpansion() {
        val recorder = Recorder()
        setUpCard(isExpanded = false, recorder = recorder)

        composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_expand)).performClick()

        assertEquals(listOf(true), recorder.expansionRequests)
    }

    /**
     * The whole title row is clickable in `CollapsibleSettingsCard.kt:85-91`, not only the chevron — and
     * on an expanded card that tap means "collapse", never "toggle some setting". This is what the card's
     * old header-toggle test meant to say; it clicked the title and asserted nothing, which is why it has
     * been replaced rather than kept.
     */
    @Test
    fun expandedCard_titleRowClick_requestsCollapseAndNoSetting() {
        val recorder = Recorder()
        setUpCard(recorder = recorder)

        composeRule
            .onNode(hasClickAction() and hasText(resText(R.string.settings_privacy_title), substring = false))
            .performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
        recorder.assertNoSettingChanged()
        assertEquals(0, recorder.navigationRequests)
    }

    @Test
    fun collapsedCard_titleRowClick_requestsExpansion() {
        val recorder = Recorder()
        setUpCard(isExpanded = false, recorder = recorder)

        composeRule
            .onNode(hasClickAction() and hasText(resText(R.string.settings_privacy_title), substring = false))
            .performScrollTo()
            .performClick()

        assertEquals(listOf(true), recorder.expansionRequests)
    }

    // ========== Description tests ==========

    @Test
    fun privacyCard_displaysCorrectSubtitle_whenEnabled() {
        setUpCard(blockUnknownSenders = true)

        assertTextDisplayed(
            "Only contacts can message you. Messages from unknown senders are silently discarded.",
        )
    }

    @Test
    fun privacyCard_displaysCorrectSubtitle_whenDisabled() {
        setUpCard(blockUnknownSenders = false)

        assertTextDisplayed(
            "Anyone can send you messages, including unknown senders.",
        )
    }

    // ========== Messages switch ==========

    @Test
    fun messagesSwitchTap_whenOff_emitsTrueAndLeavesCallsAndLevelAlone() {
        val recorder = Recorder()
        // Calls is left on so the two switches report different states and the pick below is forced.
        setUpCard(blockUnknownSenders = false, allowCallsFromContactsOnly = true, recorder = recorder)

        assertToggleStates(listOf("off", "on", "off"))
        messagesSwitch().performScrollTo().performClick()

        assertEquals(listOf(true), recorder.messageSettingChanges)
        assertEquals("the calls switch must not move with the messages switch", emptyList<Boolean>(), recorder.callSettingChanges)
        assertEquals(
            "tapping the messages switch must not emit a privacy level",
            emptyList<NotificationPrivacyLevel>(),
            recorder.privacyLevelChanges,
        )
        assertEquals(0, recorder.navigationRequests)
    }

    /**
     * Both switches render on, so the cross-sink assertion is real: with calls also on, a handler that
     * turned BOTH restrictions off on this tap would emit into `callSettingChanges` and redden here.
     */
    @Test
    fun messagesSwitchTap_whenOn_emitsFalseAndLeavesCallsAlone() {
        val recorder = Recorder()
        setUpCard(blockUnknownSenders = true, allowCallsFromContactsOnly = true, recorder = recorder)

        assertToggleStates(listOf("on", "on", "off"))
        messagesSwitch().performScrollTo().performClick()

        assertEquals(listOf(false), recorder.messageSettingChanges)
        assertEquals(
            "turning the messages restriction off must not turn the calls restriction off too",
            emptyList<Boolean>(),
            recorder.callSettingChanges,
        )
    }

    // ========== Calls switch ==========

    @Test
    fun callsSwitchTap_whenOff_emitsTrueAndLeavesMessagesAlone() {
        val recorder = Recorder()
        setUpCard(blockUnknownSenders = true, allowCallsFromContactsOnly = false, recorder = recorder)

        assertToggleStates(listOf("on", "off", "off"))
        callsSwitch().performScrollTo().performClick()

        assertEquals(listOf(true), recorder.callSettingChanges)
        assertEquals(
            "the messages switch must not move with the calls switch",
            emptyList<Boolean>(),
            recorder.messageSettingChanges,
        )
    }

    /** The mirror of the messages on-to-off test: both rows on, only calls may emit. */
    @Test
    fun callsSwitchTap_whenOn_emitsFalseAndLeavesMessagesAlone() {
        val recorder = Recorder()
        setUpCard(blockUnknownSenders = true, allowCallsFromContactsOnly = true, recorder = recorder)

        assertToggleStates(listOf("on", "on", "off"))
        callsSwitch().performScrollTo().performClick()

        assertEquals(listOf(false), recorder.callSettingChanges)
        assertEquals(
            "turning the calls restriction off must not turn the messages restriction off too",
            emptyList<Boolean>(),
            recorder.messageSettingChanges,
        )
    }

    /**
     * The card's `toggleable` nodes are the messages, calls, and app-lock switches: the privacy-level
     * rows are `selectable` with `Role.RadioButton` and their inner `RadioButton` is passed
     * `onClick = null` (`NotificationPrivacyChooser.kt:56-63`), so neither publishes a toggle action.
     * Asserting the three states before every tap is what turns "index 0 is the messages switch" from
     * an assumption into a premise the test checks against the render it asked for.
     */
    private fun assertToggleStates(expected: List<String>) {
        val switches = composeRule.onAllNodes(isToggleable())
        switches.assertCountEquals(expected.size)
        expected.forEachIndexed { index, state ->
            when (state) {
                "on" -> switches[index].assertIsOn()
                "off" -> switches[index].assertIsOff()
                else -> fail("the expectation itself is wrong: '$state' at index $index is neither 'on' nor 'off'")
            }
        }
    }

    private fun messagesSwitch(): SemanticsNodeInteraction = composeRule.onAllNodes(isToggleable())[0]

    private fun callsSwitch(): SemanticsNodeInteraction = composeRule.onAllNodes(isToggleable())[1]

    // ========== Row labels ==========

    @Test
    fun privacyCard_displaysMessagesFromContactsOnly_rowLabel() {
        // The block-unknown-senders toggle was moved out of the card header into
        // the body so it's equal-billed with the calls toggle. Verify the row
        // label renders alongside the existing description text.
        setUpCard(isExpanded = true)

        composeRule.onNodeWithText("Messages from contacts only").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun privacyCard_displaysCallsFromContactsOnly_rowLabelAndOffDescription() {
        setUpCard(isExpanded = true, allowCallsFromContactsOnly = false)

        composeRule.onNodeWithText("Calls from contacts only").performScrollTo().assertIsDisplayed()
        assertTextDisplayed("Anyone can call you, including unknown callers.")
    }

    @Test
    fun privacyCard_displaysCallsFromContactsOnly_onDescription() {
        setUpCard(isExpanded = true, allowCallsFromContactsOnly = true)

        assertTextDisplayed("Only contacts can call you. Other callers' link attempts are silently dropped.")
    }

    // ========== Message privacy chooser ==========

    @Test
    fun privacyCard_displaysMessagePrivacySection_and_selectedLevel() {
        setUpCard(
            isExpanded = true,
            notificationPrivacyLevel = NotificationPrivacyLevel.NAME_ONLY,
        )

        composeRule.onNodeWithText("Message Privacy").performScrollTo().assertIsDisplayed()
        // All three levels render, so the card exposes the same control as
        // Notification Settings without needing a separate screen.
        NotificationPrivacyLevel.entries.forEach { level ->
            composeRule
                .onNodeWithText(levelName(level))
                .performScrollTo()
                .assertIsDisplayed()
        }
        composeRule.onNodeWithText("Name only").assertIsSelected()
    }

    @Test
    fun privacyCard_choosingLevelTriggersCallback() {
        val recorder = Recorder()
        setUpCard(isExpanded = true, recorder = recorder)

        composeRule.onNodeWithText("No name or message").performScrollTo().performClick()

        assertEquals(listOf(NotificationPrivacyLevel.NONE), recorder.privacyLevelChanges)
        assertEquals("choosing a level must not move either switch", emptyList<Boolean>(), recorder.messageSettingChanges)
        assertEquals(emptyList<Boolean>(), recorder.callSettingChanges)
        assertEquals("choosing a level must not collapse the card", emptyList<Boolean>(), recorder.expansionRequests)
    }

    /**
     * The row a user taps decides the emitted level, not the level already selected: starting from
     * "Name only" and tapping "Name and message" has to emit `FULL`. Without this the card could pin the
     * first level it was constructed with and every single-emission test above would still pass, because
     * each of them renders with a different default.
     */
    @Test
    fun privacyCard_tappingADifferentLevel_emitsTheTappedLevelNotTheCurrentOne() {
        val recorder = Recorder()
        setUpCard(
            isExpanded = true,
            notificationPrivacyLevel = NotificationPrivacyLevel.NAME_ONLY,
            recorder = recorder,
        )

        composeRule.onNodeWithText("Name and message").performScrollTo().performClick()

        assertEquals(listOf(NotificationPrivacyLevel.FULL), recorder.privacyLevelChanges)
    }

    /**
     * The third level's own tap: [privacyCard_choosingLevelTriggersCallback] taps `NONE` from the
     * default and [privacyCard_tappingADifferentLevel_emitsTheTappedLevelNotTheCurrentOne] taps `FULL`,
     * so without this test the NAME_ONLY row could emit nothing — or another level — and no tap test
     * would notice. Starting from `NONE` also makes the emission non-tautological against the input.
     */
    @Test
    fun privacyCard_tappingNameOnlyFromNone_emitsNameOnlyOnce() {
        val recorder = Recorder()
        setUpCard(
            isExpanded = true,
            notificationPrivacyLevel = NotificationPrivacyLevel.NONE,
            recorder = recorder,
        )

        composeRule.onNodeWithText("Name only", substring = false).performScrollTo().performClick()

        assertEquals(listOf(NotificationPrivacyLevel.NAME_ONLY), recorder.privacyLevelChanges)
    }

    @Test
    fun privacyCard_levelRowsNotSelected_followTheInputLevel() {
        setUpCard(
            isExpanded = true,
            notificationPrivacyLevel = NotificationPrivacyLevel.FULL,
        )

        levelRow(NotificationPrivacyLevel.FULL).performScrollTo().assertIsSelected()
        levelRow(NotificationPrivacyLevel.NAME_ONLY).performScrollTo().assertIsNotSelected()
        levelRow(NotificationPrivacyLevel.NONE).performScrollTo().assertIsNotSelected()
    }

    // ========== Blocked Users row ==========

    @Test
    fun blockedUsersRowTap_requestsNavigationOnceAndNothingElse() {
        val recorder = Recorder()
        setUpCard(isExpanded = true, blockedPeerCount = 2, recorder = recorder)

        blockedUsersRow().performScrollTo().performClick()

        assertEquals(
            "one tap on the Blocked Users row must request navigation exactly once",
            1,
            recorder.navigationRequests,
        )
        recorder.assertNoSettingChanged()
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    @Test
    fun blockedUsersRow_showsTheCount_whenPeersAreBlocked() {
        setUpCard(isExpanded = true, blockedPeerCount = 7)

        composeRule.onNodeWithText("7", substring = false).performScrollTo().assertIsDisplayed()
    }

    /**
     * The badge is guarded by `blockedPeerCount > 0` (`PrivacyCard.kt:161`): with nothing blocked the row
     * must read "Blocked Users" and carry no digit at all, so the pair of tests here reddens on both
     * `>= 0` (a badge always shown, reading "0") and an off-by-one.
     */
    @Test
    fun blockedUsersRow_showsNoCount_whenNothingIsBlocked() {
        setUpCard(isExpanded = true, blockedPeerCount = 0)

        blockedUsersRow().performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("0", substring = false).assertCountEquals(0)
        composeRule.onAllNodesWithText("1", substring = false).assertCountEquals(0)
    }

    /** The row's affordance is the row itself, so it must publish the tap and span the card width. */
    @Test
    fun blockedUsersRow_isTheClickableRowNotJustItsLabel() {
        setUpCard(isExpanded = true)

        val row = blockedUsersRow()
        row.performScrollTo().assertIsDisplayed()
        val width =
            with(row.getUnclippedBoundsInRoot()) {
                (right - left).value
            }
        assertTrue(
            "the Blocked Users row must be a full-width tap target, measured ${width}dp",
            width > FULL_WIDTH_TARGET_MIN_DP,
        )
    }

    // ========== Guarded path: collapsed ==========

    @Test
    fun privacyCard_displaysTitle_whenCollapsed() {
        setUpCard(isExpanded = false)

        composeRule.onNodeWithText("Privacy").assertIsDisplayed()
    }

    @Test
    fun privacyCard_messagePrivacySectionHiddenWhenCollapsed() {
        setUpCard(isExpanded = false)

        composeRule.onNodeWithText("Message Privacy").assertDoesNotExist()
    }

    /**
     * Collapsed is not merely scrolled-away: the body lives inside `AnimatedVisibility`
     * (`CollapsibleSettingsCard.kt:136-145`) and is uncomposed, so no switch and no navigation row exists
     * to emit anything. That is what makes the collapsed state's silence guaranteed rather than asserted
     * against a control the user could still reach.
     */
    @Test
    fun collapsedCard_composesNoSettingControlAtAll() {
        val recorder = Recorder()
        setUpCard(isExpanded = false, blockedPeerCount = 4, recorder = recorder)

        composeRule.onAllNodes(isToggleable()).assertCountEquals(0)
        composeRule.onNodeWithText(resText(R.string.settings_privacy_messages_contacts_only)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.settings_privacy_calls_contacts_only)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.settings_privacy_blocked_users)).assertDoesNotExist()
        composeRule.onAllNodesWithText("4", substring = false).assertCountEquals(0)
        recorder.assertNoSettingChanged()
        assertEquals(0, recorder.navigationRequests)
    }

    // ========== Setup helpers ==========

    private fun setUpCard(
        isExpanded: Boolean = true,
        blockUnknownSenders: Boolean = false,
        allowCallsFromContactsOnly: Boolean = false,
        blockedPeerCount: Int = 0,
        notificationPrivacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.DEFAULT,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                PrivacyCard(
                    isExpanded = isExpanded,
                    onExpandedChange = { recorder.expansionRequests += it },
                    blockUnknownSenders = blockUnknownSenders,
                    onBlockUnknownSendersChange = { recorder.messageSettingChanges += it },
                    allowCallsFromContactsOnly = allowCallsFromContactsOnly,
                    onAllowCallsFromContactsOnlyChange = { recorder.callSettingChanges += it },
                    blockedPeerCount = blockedPeerCount,
                    onNavigateToBlockedUsers = { recorder.navigationRequests++ },
                    notificationPrivacyLevel = notificationPrivacyLevel,
                    onNotificationPrivacyLevelChange = { recorder.privacyLevelChanges += it },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun levelRow(level: NotificationPrivacyLevel): SemanticsNodeInteraction = composeRule.onNode(hasText(levelName(level), substring = false))

    /** Scrolls [text] into view and requires it rendered, without the wrapped-call dot-prefixes ktlint rejects. */
    private fun assertTextDisplayed(text: String) {
        composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
    }

    private fun blockedUsersRow(): SemanticsNodeInteraction =
        composeRule.onNode(hasClickAction() and hasText(resText(R.string.settings_privacy_blocked_users), substring = false))

    private fun levelName(level: NotificationPrivacyLevel): String = resText(level.displayNameRes)

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        /** Well below the ~378dp card interior, far above a squeezed icon-only target. */
        const val FULL_WIDTH_TARGET_MIN_DP = 200f
    }
}
