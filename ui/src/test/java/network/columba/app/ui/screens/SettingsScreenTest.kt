package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.mockk.clearAllMocks
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.SettingsCardId
import network.columba.app.viewmodel.SettingsState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for [SettingsScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 094).
 *
 * The screen owns two kinds of behavior, and both are pinned here against a strict-mocked
 * `SettingsViewModel` (see [SettingsScreenHarness]):
 *
 *  - **routing**: every one of its fourteen `onNavigateTo*` callbacks is reached through the control
 *    that is supposed to fire it, and the tap must fire that one callback and no other;
 *  - **state→UI**: card expansion is driven through the screen's own state flow (the stub writes the
 *    toggle back), so a card that stops reading `cardExpansionStates` fails; the expanded notification
 *    card embeds the privacy chooser and per-type switches and forwards their callbacks; and the
 *    notification toggle is characterized on both sides of the TOR-31 guard — with `POST_NOTIFICATIONS`
 *    held it persists, without it the request goes to the system and nothing is persisted.
 *
 * `SettingsScreenBannerVisibilityTest` already covers the banner *predicate* as pure logic; nothing
 * here repeats it — that test never renders anything, and this file never reasons about the predicate.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @After
    fun clearMocks() {
        clearAllMocks()
    }

    @Test
    fun collapsedCardHeaderTap_opensThatCardThroughState() {
        val harness = SettingsScreenHarness(composeRule)
        harness.show()

        harness.tapText(harness.resText(R.string.settings_network_title))

        composeRule.onNodeWithText(harness.resText(R.string.settings_network_view_status)).assertExists()
        assertEquals(listOf("NETWORK=true"), harness.expansionCalls)
    }

    @Test
    fun expandedCardHeaderTap_closesThatCardAndItsBody() {
        val harness =
            SettingsScreenHarness(
                composeRule,
                SettingsScreenHarness.stateWithCardsExpanded(SettingsCardId.ADVANCED),
            )
        harness.show()
        composeRule.onNodeWithTag(ANNOUNCE_FILTER_OPTIONS_TAG).assertExists()

        harness.tapText(harness.resText(R.string.settings_advanced_title))

        composeRule.onNodeWithTag(ANNOUNCE_FILTER_OPTIONS_TAG).assertDoesNotExist()
        assertEquals(listOf("ADVANCED=false"), harness.expansionCalls)
    }

    @Test
    fun notificationsToggleWithPermission_holdsItAndPersistsImmediately() {
        setNotificationPermission(granted = true)
        val harness =
            SettingsScreenHarness(
                composeRule,
                SettingsState(isLoading = false, notificationsEnabled = false),
            )
        harness.show()

        tapNotificationsMasterSwitch()

        assertNull(
            "with POST_NOTIFICATIONS held the toggle must persist directly, not ask again",
            harness.permissionLaunches.launchedInput,
        )
        assertEquals(listOf(true), harness.notificationPersistence)
    }

    @Test
    fun notificationsToggleWithoutPermission_requestsPermissionAndPersistsNothing() {
        setNotificationPermission(granted = false)
        val harness =
            SettingsScreenHarness(
                composeRule,
                SettingsState(isLoading = false, notificationsEnabled = false),
            )
        harness.show()

        tapNotificationsMasterSwitch()
        assertNull(harness.permissionLaunches.launchedInput)
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitForIdle()

        assertEquals(
            "enabling notifications must route through the POST_NOTIFICATIONS request (TOR-31)",
            Manifest.permission.POST_NOTIFICATIONS,
            harness.permissionLaunches.launchedInput,
        )
        assertEquals(
            "a notification setting must not persist while the permission is still missing",
            emptyList<Boolean>(),
            harness.notificationPersistence,
        )
    }

    @Test
    fun sharedInstanceNotice_switchActionSwitchesInstance() {
        val harness =
            SettingsScreenHarness(
                composeRule,
                SettingsState(isLoading = false, sharedInstanceAvailable = true, preferOwnInstance = false),
            )
        harness.show()
        composeRule.onNodeWithText(harness.resText(R.string.settings_shared_instance_available)).assertExists()

        composeRule.onNodeWithText(harness.resText(R.string.settings_switch)).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("switch"), harness.sharedInstanceActions)
    }

    @Test
    fun networkCardActions_openNetworkStatusInterfacesAndBleConnections() {
        val harness = SettingsScreenHarness(composeRule)
        harness.show()
        harness.tapText(harness.resText(R.string.settings_network_title))

        harness.tapText(harness.resText(R.string.settings_network_view_status))
        assertEquals(listOf("networkStatus"), harness.navigations)
        harness.tapText(harness.resText(R.string.settings_network_manage_interfaces))
        harness.tapText(harness.resText(R.string.settings_network_ble_connections))

        assertEquals(
            listOf("networkStatus", "interfaces", "bleConnections"),
            harness.navigations,
        )
    }

    @Test
    fun identityCardActions_openIdentityAndIdentityManager() {
        val harness = SettingsScreenHarness(composeRule)
        harness.show()
        harness.tapText(harness.resText(R.string.settings_identity_title))

        harness.tapText(harness.resText(R.string.settings_identity_view))
        harness.tapText(harness.resText(R.string.settings_identity_manage))

        assertEquals(listOf("identity", "identityManager"), harness.navigations)
    }

    @Test
    fun privacyCardBlockedUsersRow_opensBlockedUsers() {
        val harness = SettingsScreenHarness(composeRule)
        harness.show()
        harness.tapText(harness.resText(R.string.settings_privacy_title))

        harness.tapText(harness.resText(R.string.settings_privacy_blocked_users))

        assertEquals(listOf("blockedUsers"), harness.navigations)
    }

    @Test
    fun notificationsCardExpanded_embedsPreferencesAndForwardsEachCallback() {
        val harness =
            SettingsScreenHarness(
                composeRule,
                SettingsScreenHarness.stateWithCardsExpanded(SettingsCardId.NOTIFICATIONS),
            )
        harness.show()

        // The body is inline content now: no navigation button opens a separate screen.
        composeRule.onNodeWithText(harness.resText(R.string.settings_notification_types_title)).assertExists()
        assertEquals(emptyList<String>(), harness.navigations)

        harness.tapText(harness.resText(NotificationPrivacyLevel.NAME_ONLY.displayNameRes))
        assertEquals(listOf(NotificationPrivacyLevel.NAME_ONLY), harness.notificationPrivacySelections)

        val receivedMessageSwitch = composeRule.onAllNodes(hasRole(Role.Switch))[1]
        receivedMessageSwitch.performScrollTo()
        receivedMessageSwitch.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("receivedMessage=false"), harness.notificationPreferencePersistence)
    }

    @Test
    fun deliveryCardPropagationActions_openAnnounceStreamAndNodeManager() {
        val harness =
            SettingsScreenHarness(
                composeRule,
                SettingsState(isLoading = false, autoSelectPropagationNode = false, currentRelayName = null),
            )
        harness.show()
        harness.tapText(harness.resText(R.string.settings_delivery_title))

        harness.tapText(harness.resText(R.string.settings_delivery_view_all))
        assertEquals(listOf("announces:PROPAGATION_NODE"), harness.navigations)
        harness.tapText(harness.resText(R.string.settings_delivery_manage_preferred))

        assertEquals(
            listOf("announces:PROPAGATION_NODE", "propagationNodes"),
            harness.navigations,
        )
    }

    @Test
    fun themeCardCustomThemesAction_opensThemeManagement() {
        val harness = SettingsScreenHarness(composeRule)
        harness.show()

        harness.tapText(harness.resText(R.string.settings_theme_custom_themes_button))

        assertEquals(listOf("customThemes"), harness.navigations)
    }

    @Test
    fun migrationShareAndFlasherCards_openTheirOwnScreens() {
        val harness =
            SettingsScreenHarness(
                composeRule,
                SettingsScreenHarness.stateWithCardsExpanded(
                    SettingsCardId.DATA_MIGRATION,
                    SettingsCardId.SHARE_COLUMBA,
                    SettingsCardId.RNODE_FLASHER,
                ),
            )
        harness.show()

        harness.tapText(harness.resText(R.string.settings_migration_export_import))
        harness.tapText(harness.resText(R.string.settings_share_columba_apk))
        harness.tapText(harness.resText(R.string.firmware_flashers_open_rnode))
        harness.tapText(harness.resText(R.string.pyxis_update_attachment_action))

        assertEquals(
            listOf("migration", "apkSharing", "flasher", "pyxisUpdater"),
            harness.navigations,
        )
    }

    @Test
    fun advancedCardFilterOptions_openAnnounceFilter() {
        val harness =
            SettingsScreenHarness(
                composeRule,
                SettingsScreenHarness.stateWithCardsExpanded(SettingsCardId.ADVANCED),
            )
        harness.show()

        harness.tapTag(ANNOUNCE_FILTER_OPTIONS_TAG)

        assertEquals(listOf("announceFilter"), harness.navigations)
    }

    @Test
    fun loadingState_rendersNeitherCardsNorScrollingColumn() {
        val harness = SettingsScreenHarness(composeRule, SettingsState(isLoading = true))
        harness.show()

        val renderedCardTitles =
            CARD_TITLES
                .map { harness.resText(it) }
                .filter { composeRule.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() }

        val scrollableColumns = composeRule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().size
        assertEquals("the loading branch must render no scrolling settings column", 0, scrollableColumns)
        assertEquals(emptyList<String>(), renderedCardTitles)
    }

    /**
     * The notification master switch: the first `Switch` in the tree, because only
     * the notification, auto-announce and location cards carry header switches and
     * theirs come later in list order. Taps are scrolled in first — a click outside
     * the host window reaches nothing.
     */
    private fun tapNotificationsMasterSwitch() {
        val toggle = composeRule.onAllNodes(hasRole(Role.Switch))[0]
        toggle.performScrollTo()
        toggle.performClick()
        composeRule.waitForIdle()
    }

    private fun setNotificationPermission(granted: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        if (granted) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Roles via [SemanticsMatcher.expectValue]: this Compose version exposes no role matcher function. */
    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private companion object {
        const val ANNOUNCE_FILTER_OPTIONS_TAG = "announce_filter_options"

        val CARD_TITLES =
            listOf(
                R.string.settings_network_title,
                R.string.settings_identity_title,
                R.string.settings_privacy_title,
                R.string.settings_delivery_title,
                R.string.settings_advanced_title,
                R.string.about_title,
            )
    }
}
