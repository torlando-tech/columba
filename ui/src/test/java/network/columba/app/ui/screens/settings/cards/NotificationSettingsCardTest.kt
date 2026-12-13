package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [NotificationSettingsCard]: Robolectric over the real production
 * composable, faked only at its seams — recorders for `onExpandedChange`, `onNotificationsEnabledChange`
 * and `onManageClick`, which are the card's whole observable effect (`NotificationSettingsCard.kt:18-24`:
 * no ViewModel, no capability lookup, no navigation host behind them). The host's routing decision — the
 * `POST_NOTIFICATIONS` permission detour the Settings screen wraps around `setNotificationsEnabled`
 * (`SettingsScreen.kt:393-412`) — is deliberately *not* modeled here: it lives in the caller, and pinning
 * that the card hands over the raw requested value exactly once is what keeps a `:ui` extraction from
 * swallowing it.
 *
 * Covered: the master Switch in both directions (the value it must hand over is the *toggled* one, never
 * the rendered one), that it stays reachable and still toggles while the card is collapsed (it lives in
 * the header, `NotificationSettingsCard.kt:30-35`, not in the animated body), that it follows the
 * `notificationsEnabled` parameter across a live recomposition
 * (`callerFlipsTheFlag_liveCompositionFollowsWithoutFiringAnyCallback`) instead of latching it into its own
 * memory, which of the two hint strings the flag
 * selects (`:38-47`) and that the other is absent rather than merely hidden, that the full-width
 * "Manage Notifications" button fires `onManageClick` once and no other seam, that the chevron reaches
 * `onExpandedChange` and never the notification sink — the two callbacks are one `Row` apart, and crossing
 * them is the cheapest mistake an extraction can make — and the guarded path: collapsed, the body is not
 * composed at all, so the route is absent rather than clipped.
 *
 * Every tap is a real `performClick()` on a node first asserted displayed, so an affordance that had
 * drifted out of frame fails here instead of no-oping the way an injected tap on an off-window node does
 * (finding `robolectric-verticalscroll-scroll-execution.md`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationSettingsCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every callback the card raises, in call order, per sink. */
    private class Recorder {
        val expansionRequests = mutableListOf<Boolean>()
        val notificationToggleRequests = mutableListOf<Boolean>()
        var manageCalls = 0
    }

    // ========== The master switch ==========

    /**
     * The card's guarded path is in the caller, so the contract it must keep is the *argument*: a tap on
     * an off switch hands over `true` exactly once, and opens no route — the Settings screen turns that
     * single value into either a persisted preference or a permission request.
     */
    @Test
    fun disabledCard_switchClickRequestsEnablementOnceAndOpensNoRoute() {
        val recorder = Recorder()
        renderCard(isExpanded = true, notificationsEnabled = false, recorder = recorder)

        masterSwitch().assertIsDisplayed().performClick()

        assertEquals(listOf(true), recorder.notificationToggleRequests)
        assertEquals(0, recorder.manageCalls)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    /** Turning the master switch off hands over `false`; the rendered state is not the requested one. */
    @Test
    fun enabledCard_switchClickRequestsDisablementAndTouchesNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, notificationsEnabled = true, recorder = recorder)

        masterSwitch().assertIsDisplayed().performClick()

        assertEquals(listOf(false), recorder.notificationToggleRequests)
        assertEquals(0, recorder.manageCalls)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    /**
     * The switch is a header control (`NotificationSettingsCard.kt:30-35`), so collapsing the card must
     * not cost the user their master toggle: it is still there, still off, and still raises the sink. The
     * route below it, by contrast, is gone (`collapsedCard_doesNotComposeTheManageButtonOrTheHintAtAll`).
     */
    @Test
    fun collapsedCard_switchStaysInTheHeaderAndStillRequestsEnablement() {
        val recorder = Recorder()
        renderCard(isExpanded = false, notificationsEnabled = false, recorder = recorder)

        masterSwitch().assertIsDisplayed().assertIsOff().performClick()

        assertEquals(listOf(true), recorder.notificationToggleRequests)
        assertEquals(0, recorder.manageCalls)
    }

    /**
     * The switch renders the parameter, not its own memory: with the flag on it is `On`, and the collapsed
     * test above finds it `Off`. The companion test below is what makes this more than a snapshot of one
     * constant — rendering a fixed value per test would also pass a card that latched the flag into its own
     * `remember` — and the assertion that nothing was raised keeps this from passing on a click nobody made.
     */
    @Test
    fun enabledCard_switchRendersOnAndRaisesNothingUntilTapped() {
        val recorder = Recorder()
        renderCard(isExpanded = true, notificationsEnabled = true, recorder = recorder)

        masterSwitch().assertIsOn()

        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
    }

    /**
     * The hole every state-per-test above leaves open, closed on its own: a card that latched
     * `notificationsEnabled` into a `remember` would pass all of them, because each hands one constant to a
     * fresh composition. Here the caller's state changes *inside* a live composition — which is what the
     * Settings screen does when the permission flow, another card, or a repository update moves the flag
     * (`SettingsScreen.kt:395-412`) — and the card must follow it: the Switch flips, the hint swaps, the old
     * hint leaves the tree, and no sink fires, because a recomposition is not a user action.
     */
    @Test
    fun callerFlipsTheFlag_liveCompositionFollowsWithoutFiringAnyCallback() {
        val recorder = Recorder()
        val notificationsEnabled = mutableStateOf(false)
        renderCardReadingFlag(isExpanded = true, notificationsEnabled = { notificationsEnabled.value }, recorder = recorder)

        masterSwitch().assertIsOff()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_disabled_hint), substring = false)
            .assertIsDisplayed()

        composeRule.runOnIdle { notificationsEnabled.value = true }
        composeRule.waitForIdle()

        masterSwitch().assertIsOn()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_enabled_hint), substring = false)
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_disabled_hint), substring = false)
            .assertDoesNotExist()

        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
        assertEquals(0, recorder.manageCalls)
    }

    // ========== Which hint the flag selects ==========

    @Test
    fun enabledCard_expandedShowsTheEnabledHintAndNotTheDisabledOne() {
        val recorder = Recorder()
        renderCard(isExpanded = true, notificationsEnabled = true, recorder = recorder)

        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_enabled_hint), substring = false)
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_disabled_hint), substring = false)
            .assertDoesNotExist()

        assertEquals(0, recorder.manageCalls)
    }

    @Test
    fun disabledCard_expandedShowsTheDisabledHintAndNotTheEnabledOne() {
        val recorder = Recorder()
        renderCard(isExpanded = true, notificationsEnabled = false, recorder = recorder)

        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_disabled_hint), substring = false)
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_enabled_hint), substring = false)
            .assertDoesNotExist()

        assertEquals(0, recorder.manageCalls)
    }

    // ========== The route affordance ==========

    /**
     * One tap on the full-width button opens the notification-settings route once and touches no other
     * seam: the empty toggle list is part of the claim, because the button sits in the same body as the
     * hint — an extraction that wrapped the body in the header's `clickable`, or in the switch's row,
     * would flip the master preference on the way to the screen whose whole job is that preference.
     */
    @Test
    fun expandedCard_manageButtonOpensTheNotificationRouteOnceAndTouchesNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, notificationsEnabled = true, recorder = recorder)

        manageButton().assertIsDisplayed().performClick()

        assertEquals(1, recorder.manageCalls)
        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    // ========== The two sinks stay separate ==========

    /**
     * The chevron belongs to `CollapsibleSettingsCard.kt:115-131` and the switch to this card's
     * `headerAction`, one `Row` apart (`NotificationSettingsCard.kt:30-35`): a collapse request must never
     * arrive on the notification sink, and must never open the route.
     */
    @Test
    fun expandedCard_chevronClickRequestsCollapseAndNeverTogglesNotifications() {
        val recorder = Recorder()
        renderCard(isExpanded = true, notificationsEnabled = true, recorder = recorder)

        composeRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .assertIsDisplayed()
            .performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(0, recorder.manageCalls)
    }

    /** The hint is a hint: tapping it changes no preference, opens no route, collapses nothing. */
    @Test
    fun expandedCard_tappingTheHintFiresNoCallback() {
        val recorder = Recorder()
        renderCard(isExpanded = true, notificationsEnabled = true, recorder = recorder)

        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_enabled_hint), substring = false)
            .assertIsDisplayed()
            .performClick()

        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(0, recorder.manageCalls)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
    }

    // ========== Guarded path: collapsed ==========

    /**
     * Collapsed, the body lives in the `AnimatedVisibility` of `CollapsibleSettingsCard.kt:136-145`, which
     * does not compose its content when hidden — so both the hint and the route are *absent* from the
     * tree, not clipped or off-screen. Absence is the claim: a paint-time clip would survive an extraction
     * that made the route tappable through the collapsed card.
     */
    @Test
    fun collapsedCard_doesNotComposeTheManageButtonOrTheHintAtAll() {
        val recorder = Recorder()
        renderCard(isExpanded = false, notificationsEnabled = true, recorder = recorder)

        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_title), substring = false)
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_enabled_hint), substring = false)
            .assertDoesNotExist()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_card_disabled_hint), substring = false)
            .assertDoesNotExist()
        manageButton().assertDoesNotExist()

        assertEquals(0, recorder.manageCalls)
    }

    // ========== Rig ==========

    /**
     * The card inside the scrolling column `SettingsScreen` hosts its cards in (`SettingsScreen.kt:329-334`:
     * scroll modifier outermost, the 16 dp padding inside it), so the card gets the width the user gets and
     * no affordance is measured in a frame the app never gives it.
     */
    private fun renderCard(
        isExpanded: Boolean,
        notificationsEnabled: Boolean,
        recorder: Recorder = Recorder(),
    ) {
        renderCardReadingFlag(isExpanded, { notificationsEnabled }, recorder)
    }

    /**
     * Same rig, with the flag handed in lazily so a test can pass a snapshot state holder instead of a
     * constant and drive a recomposition through the live composition — the one transition the
     * state-per-test renders above cannot express.
     */
    private fun renderCardReadingFlag(
        isExpanded: Boolean,
        notificationsEnabled: () -> Boolean,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    NotificationSettingsCard(
                        isExpanded = isExpanded,
                        onExpandedChange = { recorder.expansionRequests += it },
                        notificationsEnabled = notificationsEnabled(),
                        onNotificationsEnabledChange = { recorder.notificationToggleRequests += it },
                        onManageClick = { recorder.manageCalls++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The master Switch: the card's only toggle, so the toggle action alone identifies it — the chevron is
     * an `onClick`, not a toggle (`CollapsibleSettingsCard.kt:115-131`), and the button likewise.
     */
    private fun masterSwitch() = composeRule.onNode(isToggleable())

    /**
     * The card's route affordance: the clickable node whose merged label is "Manage Notifications". Not
     * `onNodeWithText` alone — the label inside the button is a different, non-clickable node, and tapping
     * it would prove nothing about the button's own hit box.
     */
    private fun manageButton() = composeRule.onNode(hasClickAction() and hasText(resText(R.string.settings_notif_card_manage), substring = false))

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)
}
