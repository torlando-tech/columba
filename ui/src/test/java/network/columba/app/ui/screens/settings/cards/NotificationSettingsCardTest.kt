package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.R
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
 * composable, faked only at its seams — recorders for expansion, the master switch, the permission
 * action, the privacy chooser and each per-type switch.
 *
 * The card embeds the whole notification preference surface inside its collapsible body: the master
 * switch stays in the header (reachable while collapsed), while the expanded body holds the permission
 * warning (conditional), the per-type switches (with the indented announce sub-options conditional on
 * `heardAnnounce`), and the message privacy chooser. Tests pin that each control reports its own
 * callback and no other, that the collapsed card composes no body content, and that `masterEnabled`
 * disables every nested preference control.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class NotificationSettingsCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every callback the card raises, in call order, per sink. */
    private class Recorder {
        val expansionRequests = mutableListOf<Boolean>()
        val notificationToggleRequests = mutableListOf<Boolean>()
        val permissionActions = mutableListOf<String>()
        val privacySelections = mutableListOf<NotificationPrivacyLevel>()
        val typeToggles = mutableListOf<String>()
    }

    /** Which permission state the warning card is driven with. */
    private enum class PermissionState {
        Allowed,
        Blocked,
        PermanentlyDenied,
    }

    /** Per-type switch flags; `heardAnnounce` reveals the two indented announce sub-options. */
    private class TypeFlags(
        val receivedMessage: Boolean = true,
        val receivedMessageFavorite: Boolean = true,
        val heardAnnounce: Boolean = false,
        val announceDirectOnly: Boolean = true,
        val announceExcludeTcp: Boolean = true,
        val bleConnected: Boolean = false,
        val bleDisconnected: Boolean = false,
    )

    /** Card flags, defaulting to the expanded-with-notifications-on shape. */
    private class CardFlags(
        val notificationsEnabled: Boolean = true,
        val permission: PermissionState = PermissionState.Allowed,
        val privacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.FULL,
        val notificationTypes: TypeFlags = TypeFlags(),
    )

    // ========== The master switch ==========

    @Test
    fun disabledCard_switchClickRequestsEnablementOnceAndTouchesNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, flags = CardFlags(notificationsEnabled = false), recorder = recorder)

        masterSwitch().performScrollTo().assertIsDisplayed().performClick()

        assertEquals(listOf(true), recorder.notificationToggleRequests)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
        assertEquals(emptyList<NotificationPrivacyLevel>(), recorder.privacySelections)
        assertEquals(emptyList<String>(), recorder.typeToggles)
    }

    @Test
    fun enabledCard_switchClickRequestsDisablementAndTouchesNothingElse() {
        val recorder = Recorder()
        renderCard(isExpanded = true, flags = CardFlags(notificationsEnabled = true), recorder = recorder)

        masterSwitch().performScrollTo().performClick()

        assertEquals(listOf(false), recorder.notificationToggleRequests)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
        assertEquals(emptyList<String>(), recorder.typeToggles)
    }

    /**
     * The switch is a header control, so collapsing the body must not cost the user their master
     * toggle — it is still there, still off, and still raises the sink.
     */
    @Test
    fun collapsedCard_switchStaysInTheHeaderAndStillRequestsEnablement() {
        val recorder = Recorder()
        renderCard(isExpanded = false, flags = CardFlags(notificationsEnabled = false), recorder = recorder)

        masterSwitch().assertIsDisplayed().assertIsOff().performClick()

        assertEquals(listOf(true), recorder.notificationToggleRequests)
        assertEquals(emptyList<String>(), recorder.typeToggles)
    }

    @Test
    fun enabledCard_switchRendersOnAndRaisesNothingUntilTapped() {
        val recorder = Recorder()
        renderCard(isExpanded = true, flags = CardFlags(notificationsEnabled = true), recorder = recorder)

        masterSwitch().assertIsOn()

        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
    }

    /**
     * Live recomposition: the caller's flag changes inside one composition, and the card must follow
     * it — the switch flips and every nested preference control tracks the same flag — without firing
     * any callback, because a recomposition is not a user action.
     */
    @Test
    fun callerFlipsTheFlag_liveCompositionFollowsWithoutFiringAnyCallback() {
        val recorder = Recorder()
        val notificationsEnabled = mutableStateOf(false)
        renderCardReadingFlag(
            isExpanded = true,
            notificationsEnabled = { notificationsEnabled.value },
            flags = CardFlags(notificationsEnabled = false),
            recorder = recorder,
        )

        masterSwitch().assertIsOff()
        switchAt(SWITCH_RECEIVED_MESSAGE).assertIsNotEnabled()

        composeRule.runOnIdle { notificationsEnabled.value = true }
        composeRule.waitForIdle()

        masterSwitch().assertIsOn()
        switchAt(SWITCH_RECEIVED_MESSAGE).assertIsEnabled()

        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(emptyList<Boolean>(), recorder.expansionRequests)
        assertEquals(emptyList<NotificationPrivacyLevel>(), recorder.privacySelections)
        assertEquals(emptyList<String>(), recorder.typeToggles)
    }

    // ========== Embedded body content ==========

    @Test
    fun expandedCard_rendersThePrivacyAndTypesSections() {
        val recorder = Recorder()
        renderCard(
            isExpanded = true,
            flags = CardFlags(notificationTypes = TypeFlags(heardAnnounce = true)),
            recorder = recorder,
        )

        composeRule.onNodeWithText(resText(R.string.message_privacy_title)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.settings_notification_types_title)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.settings_notification_types_subtitle)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.settings_notif_type_received_message)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.settings_notif_type_ble_disconnected)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(resText(NotificationPrivacyLevel.FULL.displayNameRes)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun expandedCard_privacyRowClickReportsTheTappedLevelOnly() {
        val recorder = Recorder()
        renderCard(isExpanded = true, flags = CardFlags(privacyLevel = NotificationPrivacyLevel.FULL), recorder = recorder)

        radioAt(LEVEL_NAME_ONLY).performScrollTo().performClick()

        assertEquals(listOf(NotificationPrivacyLevel.NAME_ONLY), recorder.privacySelections)
        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(emptyList<String>(), recorder.typeToggles)
    }

    @Test
    fun expandedCard_receivedMessageRowClickReportsItsOwnCallbackOnly() {
        val recorder = Recorder()
        renderCard(
            isExpanded = true,
            flags = CardFlags(notificationTypes = TypeFlags(receivedMessage = true)),
            recorder = recorder,
        )

        switchAt(SWITCH_RECEIVED_MESSAGE).performScrollTo().performClick()

        assertEquals(listOf("receivedMessage=false"), recorder.typeToggles)
        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(emptyList<NotificationPrivacyLevel>(), recorder.privacySelections)
    }

    @Test
    fun heardAnnounceOn_revealsSubOptionsAndTheyReportTheirOwnCallbacks() {
        val recorder = Recorder()
        renderCard(
            isExpanded = true,
            flags = CardFlags(notificationTypes = TypeFlags(heardAnnounce = true)),
            recorder = recorder,
        )

        composeRule.onNodeWithText(resText(R.string.settings_notif_type_direct_only)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.settings_notif_type_exclude_tcp)).performScrollTo().assertIsDisplayed()
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(MASTER_PLUS_EXPANDED_ROWS)

        switchAt(SWITCH_DIRECT_ONLY).performScrollTo().performClick()
        switchAt(SWITCH_EXCLUDE_TCP).performScrollTo().performClick()

        assertEquals(
            listOf("announceDirectOnly=false", "announceExcludeTcp=false"),
            recorder.typeToggles,
        )
    }

    @Test
    fun heardAnnounceOff_hidesSubOptionsAndCollapsesRowIndices() {
        val recorder = Recorder()
        renderCard(
            isExpanded = true,
            flags = CardFlags(notificationTypes = TypeFlags(heardAnnounce = false)),
            recorder = recorder,
        )

        composeRule.onNodeWithText(resText(R.string.settings_notif_type_direct_only)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.settings_notif_type_exclude_tcp)).assertDoesNotExist()
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(MASTER_PLUS_COLLAPSED_ROWS)
    }

    @Test
    fun masterOff_disablesPrivacyChooserAndEveryRowAndReportsNothing() {
        val recorder = Recorder()
        renderCard(
            isExpanded = true,
            flags =
                CardFlags(
                    notificationsEnabled = false,
                    notificationTypes = TypeFlags(heardAnnounce = true),
                ),
            recorder = recorder,
        )

        composeRule.onAllNodes(hasRole(Role.RadioButton) and isEnabled()).assertCountEquals(0)
        (0 until LEVEL_COUNT).forEach { radioAt(it).performScrollTo().performClick() }
        for (index in 1 until MASTER_PLUS_EXPANDED_ROWS) {
            switchAt(index).performScrollTo().assertIsNotEnabled().performClick()
        }

        assertEquals(emptyList<NotificationPrivacyLevel>(), recorder.privacySelections)
        assertEquals(emptyList<String>(), recorder.typeToggles)
        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
    }

    // ========== Permission warning ==========

    @Test
    fun permissionBlocked_showsGrantActionAndItReportsTheAction() {
        val recorder = Recorder()
        renderCard(
            isExpanded = true,
            flags = CardFlags(permission = PermissionState.Blocked),
            recorder = recorder,
        )

        permissionButton(resText(R.string.notif_perm_grant)).performScrollTo().assertIsDisplayed().performClick()

        assertEquals(listOf("permission"), recorder.permissionActions)
        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(emptyList<String>(), recorder.typeToggles)
    }

    @Test
    fun permissionPermanentlyDenied_showsAppSettingsAction() {
        val recorder = Recorder()
        renderCard(
            isExpanded = true,
            flags = CardFlags(permission = PermissionState.PermanentlyDenied),
            recorder = recorder,
        )

        permissionButton(resText(R.string.notif_perm_open_settings)).performScrollTo().assertIsDisplayed().performClick()

        assertEquals(listOf("permission"), recorder.permissionActions)
    }

    @Test
    fun permissionNotBlocked_composesNoWarningCard() {
        val recorder = Recorder()
        renderCard(isExpanded = true, flags = CardFlags(permission = PermissionState.Allowed), recorder = recorder)

        composeRule.onNodeWithText(resText(R.string.notif_perm_blocked_title)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.notif_perm_grant)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.notif_perm_open_settings)).assertDoesNotExist()
    }

    // ========== Guarded path: collapsed ==========

    @Test
    fun collapsedCard_doesNotComposeThePrivacyOrTypesSectionsOrTheWarning() {
        val recorder = Recorder()
        renderCard(
            isExpanded = false,
            flags = CardFlags(permission = PermissionState.Blocked),
            recorder = recorder,
        )

        composeRule.onNodeWithText(resText(R.string.settings_notif_card_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.message_privacy_title)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.settings_notification_types_title)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.notif_perm_grant)).assertDoesNotExist()
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(1)
    }

    // ========== The two sinks stay separate ==========

    @Test
    fun expandedCard_chevronClickRequestsCollapseAndNeverTouchesOtherSeams() {
        val recorder = Recorder()
        renderCard(isExpanded = true, flags = CardFlags(), recorder = recorder)

        composeRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        assertEquals(listOf(false), recorder.expansionRequests)
        assertEquals(emptyList<Boolean>(), recorder.notificationToggleRequests)
        assertEquals(emptyList<String>(), recorder.typeToggles)
        assertEquals(emptyList<NotificationPrivacyLevel>(), recorder.privacySelections)
        assertEquals(emptyList<String>(), recorder.permissionActions)
    }

    // ========== Rig ==========

    private fun renderCard(
        isExpanded: Boolean,
        flags: CardFlags,
        recorder: Recorder,
    ) {
        renderCardReadingFlag(isExpanded, { flags.notificationsEnabled }, flags, recorder)
    }

    private fun renderCardReadingFlag(
        isExpanded: Boolean,
        notificationsEnabled: () -> Boolean,
        flags: CardFlags,
        recorder: Recorder,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    NotificationSettingsCard(
                        isExpanded = isExpanded,
                        onExpandedChange = { recorder.expansionRequests += it },
                        notificationsEnabled = notificationsEnabled(),
                        onNotificationsEnabledChange = { recorder.notificationToggleRequests += it },
                        notificationPermissionBlocked = flags.permission != PermissionState.Allowed,
                        notificationPermissionPermanentlyDenied = flags.permission == PermissionState.PermanentlyDenied,
                        onNotificationPermissionAction = { recorder.permissionActions += "permission" },
                        privacyLevel = flags.privacyLevel,
                        onPrivacyLevelChange = { recorder.privacySelections += it },
                        receivedMessage = flags.notificationTypes.receivedMessage,
                        onReceivedMessageToggle = { recorder.typeToggles += "receivedMessage=$it" },
                        receivedMessageFavorite = flags.notificationTypes.receivedMessageFavorite,
                        onReceivedMessageFavoriteToggle = { recorder.typeToggles += "receivedMessageFavorite=$it" },
                        heardAnnounce = flags.notificationTypes.heardAnnounce,
                        onHeardAnnounceToggle = { recorder.typeToggles += "heardAnnounce=$it" },
                        announceDirectOnly = flags.notificationTypes.announceDirectOnly,
                        onAnnounceDirectOnlyToggle = { recorder.typeToggles += "announceDirectOnly=$it" },
                        announceExcludeTcp = flags.notificationTypes.announceExcludeTcp,
                        onAnnounceExcludeTcpToggle = { recorder.typeToggles += "announceExcludeTcp=$it" },
                        bleConnected = flags.notificationTypes.bleConnected,
                        onBleConnectedToggle = { recorder.typeToggles += "bleConnected=$it" },
                        bleDisconnected = flags.notificationTypes.bleDisconnected,
                        onBleDisconnectedToggle = { recorder.typeToggles += "bleDisconnected=$it" },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** The master Switch: the first toggleable node in tree order (header switch, then type rows). */
    private fun masterSwitch() = composeRule.onAllNodes(hasRole(Role.Switch))[0]

    /** Type-row switches in declaration order, master at index 0. */
    private fun switchAt(index: Int) = composeRule.onAllNodes(hasRole(Role.Switch))[index]

    /** The privacy chooser rows in declaration order. */
    private fun radioAt(index: Int) = composeRule.onAllNodes(hasRole(Role.RadioButton) and hasClickAction())[index]

    private fun permissionButton(label: String) = composeRule.onNode(hasClickAction() and hasText(label, substring = false))

    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        const val LEVEL_COUNT = 3
        const val LEVEL_NAME_ONLY = 1

        const val SWITCH_RECEIVED_MESSAGE = 1
        const val SWITCH_DIRECT_ONLY = 4
        const val SWITCH_EXCLUDE_TCP = 5

        /** Master switch plus the five base type rows. */
        const val MASTER_PLUS_COLLAPSED_ROWS = 6

        /** Master switch plus seven type rows (the two indented announce sub-options included). */
        const val MASTER_PLUS_EXPANDED_ROWS = 8
    }
}
