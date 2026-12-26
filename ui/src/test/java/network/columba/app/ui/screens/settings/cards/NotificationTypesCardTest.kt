package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [NotificationTypesCard] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 171).
 *
 * [NotificationSettingsCardTest] drives this card through the card's own seams and asserts the
 * callback wiring; here the card is rendered standalone over recorder lambdas, so the callbacks are the
 * seam and no ViewModel or repository is involved. Three things get pinned, in the layout the card
 * actually produces:
 *  - each of the seven rows forwards its toggle to ITS OWN callback with the new value — the recorder
 *    holds one labelled line per emission, so a row rewired to a neighbour's callback (or a duplicated
 *    emission) fails on the label rather than quietly persisting the wrong preference;
 *  - `masterEnabled = false` disables every row switch and nothing is reported at all;
 *  - the two indented announce sub-options exist only while `heardAnnounce` is on, and their absence
 *    shifts the switch indices (5 rows, then 7) — which is why the positional selectors below name the
 *    layout they belong to.
 *
 * `@Config(qualifiers = "w411dp-h891dp")`: the default host viewport is ~470x320dp, which does not show
 * the expanded 7-row card (plan §2.1 note 4); the qualified viewport is 411x835dp (`ComposeUiHarness`),
 * so every row is laid out, displayed and clickable without a scroll container.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class NotificationTypesCardTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every emission, in order, as `<callbackName>=<value>`. */
    private val reported = mutableListOf<String>()

    /** The seven row switches. Defaults: every row off except the announce row, which stays on. */
    private data class RowFlags(
        val receivedMessage: Boolean = false,
        val receivedMessageFavorite: Boolean = false,
        val heardAnnounce: Boolean = true,
        val announceDirectOnly: Boolean = false,
        val announceExcludeTcp: Boolean = false,
        val bleConnected: Boolean = false,
        val bleDisconnected: Boolean = false,
    )

    private fun render(
        masterEnabled: Boolean = true,
        flags: RowFlags = RowFlags(),
    ) {
        reported.clear()
        composeRule.setContent {
            NotificationTypesCard(
                masterEnabled = masterEnabled,
                receivedMessage = flags.receivedMessage,
                onReceivedMessageToggle = { reported += "receivedMessage=$it" },
                receivedMessageFavorite = flags.receivedMessageFavorite,
                onReceivedMessageFavoriteToggle = { reported += "receivedMessageFavorite=$it" },
                heardAnnounce = flags.heardAnnounce,
                onHeardAnnounceToggle = { reported += "heardAnnounce=$it" },
                announceDirectOnly = flags.announceDirectOnly,
                onAnnounceDirectOnlyToggle = { reported += "announceDirectOnly=$it" },
                announceExcludeTcp = flags.announceExcludeTcp,
                onAnnounceExcludeTcpToggle = { reported += "announceExcludeTcp=$it" },
                bleConnected = flags.bleConnected,
                onBleConnectedToggle = { reported += "bleConnected=$it" },
                bleDisconnected = flags.bleDisconnected,
                onBleDisconnectedToggle = { reported += "bleDisconnected=$it" },
            )
        }
        composeRule.waitForIdle()
    }

    private fun switchAt(index: Int) = composeRule.onAllNodes(hasRole(Role.Switch))[index]

    @Test
    fun notificationTypesCard_expandedLayout_rendersEveryRowWithItsDescription() {
        render(flags = RowFlags(heardAnnounce = true))

        composeRule.onNodeWithText(res(R.string.settings_notification_types_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.settings_notification_types_subtitle)).assertIsDisplayed()
        ROW_LABELS.forEach { (titleId, descriptionId) ->
            composeRule.onNodeWithText(res(titleId)).assertIsDisplayed()
            composeRule.onNodeWithText(res(descriptionId)).assertIsDisplayed()
        }
    }

    @Test
    fun notificationTypesCard_announceOn_indentedSubOptionsPresent() {
        render(flags = RowFlags(heardAnnounce = true))

        composeRule.onNodeWithText(res(R.string.settings_notif_type_direct_only)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.settings_notif_type_exclude_tcp)).assertIsDisplayed()
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(EXPANDED_SWITCH_COUNT)
    }

    @Test
    fun notificationTypesCard_announceOff_subOptionsGoneAndIndicesCollapse() {
        render(flags = RowFlags(heardAnnounce = false))

        composeRule.onNodeWithText(res(R.string.settings_notif_type_direct_only)).assertDoesNotExist()
        composeRule.onNodeWithText(res(R.string.settings_notif_type_exclude_tcp)).assertDoesNotExist()
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(COLLAPSED_SWITCH_COUNT)
    }

    @Test
    fun notificationTypesCard_everyRowReportsItsOwnCallbackWithTheNewValue() {
        render(flags = RowFlags(heardAnnounce = true))

        (0 until EXPANDED_SWITCH_COUNT).forEach { switchAt(it).performClick() }

        assertEquals(
            "each switch must reach its own callback once, with the toggled value — six rows are rendered " +
                "off so they report true, and the announce row is the rendered-on row that keeps the two " +
                "sub-options in the layout, so it reports false",
            listOf(
                "receivedMessage=true",
                "receivedMessageFavorite=true",
                "heardAnnounce=false",
                "announceDirectOnly=true",
                "announceExcludeTcp=true",
                "bleConnected=true",
                "bleDisconnected=true",
            ),
            reported,
        )
    }

    @Test
    fun notificationTypesCard_alreadyOnRow_reportsFalse() {
        render(flags = RowFlags(heardAnnounce = true, receivedMessage = true))

        switchAt(ROW_RECEIVED_MESSAGE).performClick()

        assertEquals(listOf("receivedMessage=false"), reported)
    }

    @Test
    fun notificationTypesCard_masterOff_disablesEverySwitchAndReportsNothing() {
        render(masterEnabled = false, flags = RowFlags(heardAnnounce = true))

        (0 until EXPANDED_SWITCH_COUNT).forEach { index ->
            switchAt(index).assertIsNotEnabled()
            // A disabled Material3 Switch keeps its click action but ignores it, so the silence has to be
            // proven by tapping every row (same idiom as NotificationTypeItemTest); asserting the empty
            // recorder after a render that never emitted would prove nothing.
            switchAt(index).performClick()
        }

        assertEquals("a disabled card must not emit at all", emptyList<String>(), reported)
    }

    /**
     * Role-based matcher. This Compose version dropped the `hasRole` / `hasAnyRole` matcher, so the
     * harness spells the check out ([NotificationSettingsCardTest] carries the same helper).
     */
    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun res(id: Int): String = context.getString(id)

    private companion object {
        const val ROW_RECEIVED_MESSAGE = 0
        const val EXPANDED_SWITCH_COUNT = 7
        const val COLLAPSED_SWITCH_COUNT = 5

        /** The seven rows in declaration order: type label, description label. */
        val ROW_LABELS =
            listOf(
                R.string.settings_notif_type_received_message to R.string.settings_notif_desc_received_message,
                R.string.settings_notif_type_saved_peer to R.string.settings_notif_desc_saved_peer,
                R.string.settings_notif_type_heard_announce to R.string.settings_notif_desc_heard_announce,
                R.string.settings_notif_type_direct_only to R.string.settings_notif_desc_direct_only,
                R.string.settings_notif_type_exclude_tcp to R.string.settings_notif_desc_exclude_tcp,
                R.string.settings_notif_type_ble_connected to R.string.settings_notif_desc_ble_connected,
                R.string.settings_notif_type_ble_disconnected to R.string.settings_notif_desc_ble_disconnected,
            )
    }
}
