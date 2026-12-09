package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.notifications.NotificationHelper
import network.columba.app.repository.SettingsRepository
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.NotificationSettingsViewModel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for [NotificationSettingsScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1,
 * issue 091): the preference contract that `NotificationSettingsScreenPermissionTest` does not cover
 * — everything except the `POST_NOTIFICATIONS` dance (that class pins entry reconciliation, the
 * warning card, permanently-denied routing and the ON_RESUME re-read, none of which is repeated
 * here). `POST_NOTIFICATIONS` is granted throughout, so the master toggle always takes the plain
 * persist path.
 *
 * Each test asserts the exact ordered list of persistence calls its taps caused, so a missing,
 * duplicated, or cross-wired call fails — and, because the fake repository writes through like the
 * real one, the state the screen then renders (switch on/off, hint line, indented announce
 * sub-options appearing). The seam is the one the existing screen tests use: the production
 * [NotificationSettingsViewModel] over a faked `SettingsRepository` / `NotificationHelper`; the
 * composable under test is always the real one.
 *
 * Switch selectors are positional (`hasRole(Role.Switch)`: master, then the type rows in declaration
 * order). The layout with the announce sub-options expanded has 8 switches; the indices below are
 * that layout, and every test names the exact value it expects persisted, so a layout shift fails on
 * the recorded value instead of quietly driving a neighbouring row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationSettingsScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val notificationsEnabled = MutableStateFlow(true)
    private val receivedMessage = MutableStateFlow(true)
    private val receivedMessageFavorite = MutableStateFlow(true)
    private val heardAnnounce = MutableStateFlow(true)
    private val privacyLevel = MutableStateFlow(NotificationPrivacyLevel.NAME_ONLY)
    private val announceDirectOnly = MutableStateFlow(true)
    private val announceExcludeTcp = MutableStateFlow(false)
    private val bleConnected = MutableStateFlow(false)
    private val bleDisconnected = MutableStateFlow(true)
    private val permissionRequested = MutableStateFlow(false)

    /** Every persist the screen caused, in order, as `method=value`. */
    private val persisted = mutableListOf<String>()

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var notificationHelper: NotificationHelper

    @Before
    fun setUp() {
        persisted.clear()
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        settingsRepository =
            mockk<SettingsRepository>().apply {
                every { notificationsEnabledFlow } returns this@NotificationSettingsScreenTest.notificationsEnabled
                every { notificationReceivedMessageFlow } returns receivedMessage
                every { notificationReceivedMessageFavoriteFlow } returns receivedMessageFavorite
                every { notificationHeardAnnounceFlow } returns heardAnnounce
                every { notificationPrivacyLevelFlow } returns privacyLevel
                every { notificationAnnounceDirectOnlyFlow } returns announceDirectOnly
                every { notificationAnnounceExcludeTcpFlow } returns announceExcludeTcp
                every { notificationBleConnectedFlow } returns bleConnected
                every { notificationBleDisconnectedFlow } returns bleDisconnected
                every { hasRequestedNotificationPermissionFlow } returns permissionRequested
                coEvery { saveNotificationsEnabled(any()) } answers { persist("notificationsEnabled", notificationsEnabled, firstArg()) }
                coEvery { saveNotificationReceivedMessage(any()) } answers { persist("receivedMessage", receivedMessage, firstArg()) }
                coEvery { saveNotificationReceivedMessageFavorite(any()) } answers {
                    persist("receivedMessageFavorite", receivedMessageFavorite, firstArg())
                }
                coEvery { saveNotificationHeardAnnounce(any()) } answers { persist("heardAnnounce", heardAnnounce, firstArg()) }
                coEvery { saveNotificationAnnounceDirectOnly(any()) } answers {
                    persist("announceDirectOnly", announceDirectOnly, firstArg())
                }
                coEvery { saveNotificationAnnounceExcludeTcp(any()) } answers {
                    persist("announceExcludeTcp", announceExcludeTcp, firstArg())
                }
                coEvery { saveNotificationBleConnected(any()) } answers { persist("bleConnected", bleConnected, firstArg()) }
                coEvery { saveNotificationBleDisconnected(any()) } answers {
                    persist("bleDisconnected", bleDisconnected, firstArg())
                }
                coEvery { markNotificationPermissionRequested() } just Runs
            }
        notificationHelper =
            mockk<NotificationHelper>().apply {
                coEvery { setMessagePrivacyLevel(any()) } answers {
                    val level = firstArg<NotificationPrivacyLevel>()
                    persisted += "privacyLevel=$level"
                    privacyLevel.value = level
                }
            }
    }

    @After
    fun tearDown() {
        clearAllMocks()
    }

    @Test
    fun backArrow_navigatesBackOnceAndPersistsNothing() {
        var backClicks = 0
        showScreen(onNavigateBack = { backClicks++ })

        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()

        assertTrue("back action fired $backClicks onNavigateBack callbacks, expected exactly 1", backClicks == 1)
        assertPersisted(emptyList())
    }

    @Test
    fun masterSwitch_off_persistsDisableAndSwapsTheHintLine() {
        showScreen()

        switchAt(MASTER_SWITCH).performClick()

        assertPersisted(listOf("notificationsEnabled=false"))
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText(resText(R.string.settings_notifications_disabled_hint))
            .assertIsDisplayed()
        switchAt(MASTER_SWITCH).assertIsOff()
    }

    @Test
    fun receivedMessageSwitch_persistsItsOwnToggle() {
        showScreen()

        switchAt(TYPE_RECEIVED_MESSAGE).performClick()

        assertPersisted(listOf("receivedMessage=false"))
        composeRule.waitForIdle()
        switchAt(TYPE_RECEIVED_MESSAGE).assertIsOff()
        switchAt(TYPE_FAVORITE).assertIsOn()
    }

    @Test
    fun savedPeerSwitch_persistsItsOwnToggle() {
        showScreen()

        switchAt(TYPE_FAVORITE).performClick()

        assertPersisted(listOf("receivedMessageFavorite=false"))
        composeRule.waitForIdle()
        switchAt(TYPE_FAVORITE).assertIsOff()
        switchAt(TYPE_RECEIVED_MESSAGE).assertIsOn()
    }

    @Test
    fun heardAnnounceSwitchOn_persistsAndRevealsTheIndentedSubOptions() {
        heardAnnounce.value = false
        announceDirectOnly.value = false
        showScreen()
        composeRule.onNodeWithText(resText(R.string.settings_notif_type_direct_only)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.settings_notif_type_exclude_tcp)).assertDoesNotExist()

        switchAt(TYPE_HEARD_ANNOUNCE_WITHOUT_SUBOPTIONS).performClick()

        assertPersisted(listOf("heardAnnounce=true"))
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_type_direct_only))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.settings_notif_type_exclude_tcp))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun announceDirectOnlySubOption_persistsItsOwnToggle() {
        showScreen()

        switchAt(ANNOUNCE_DIRECT_ONLY).performClick()

        assertPersisted(listOf("announceDirectOnly=false"))
        composeRule.waitForIdle()
        switchAt(ANNOUNCE_DIRECT_ONLY).assertIsOff()
        switchAt(BLE_CONNECTED_WITH_SUBOPTIONS).assertIsOff()
    }

    @Test
    fun announceExcludeTcpSubOption_persistsItsOwnToggle() {
        showScreen()

        switchAt(ANNOUNCE_EXCLUDE_TCP).performClick()

        assertPersisted(listOf("announceExcludeTcp=true"))
        composeRule.waitForIdle()
        switchAt(ANNOUNCE_EXCLUDE_TCP).assertIsOn()
        switchAt(ANNOUNCE_DIRECT_ONLY).assertIsOn()
    }

    @Test
    fun bleSwitches_persistTheirOwnValuesInTapOrder() {
        showScreen()

        switchAt(BLE_CONNECTED_WITH_SUBOPTIONS).performClick()
        switchAt(BLE_DISCONNECTED_WITH_SUBOPTIONS).performClick()

        assertPersisted(listOf("bleConnected=true", "bleDisconnected=false"))
        composeRule.waitForIdle()
        switchAt(BLE_CONNECTED_WITH_SUBOPTIONS).assertIsOn()
        switchAt(BLE_DISCONNECTED_WITH_SUBOPTIONS).assertIsOff()
    }

    @Test
    fun privacyRadio_persistsTheTappedLevelAndSelectsIt() {
        showScreen()
        // Each level renders as one merged node: the row's selectable(Role.RadioButton) absorbs the
        // decoration RadioButton inside it, so the role matches the rows exactly and the click action
        // distinguishes the enabled ones from the disabled ones.
        composeRule.onAllNodes(hasRole(Role.RadioButton) and hasClickAction()).assertCountEquals(PRIVACY_ROW_COUNT)
        radioAt(PRIVACY_FULL).assertIsNotSelected()
        radioAt(PRIVACY_NAME_ONLY).assertIsSelected()

        radioAt(PRIVACY_NONE).performClick()

        assertPersisted(listOf("privacyLevel=${NotificationPrivacyLevel.NONE}"))
        composeRule.waitForIdle()
        radioAt(PRIVACY_NONE).assertIsSelected()
    }

    @Test
    fun masterOff_disablesEveryPreferenceControlAndPersistsNothing() {
        notificationsEnabled.value = false
        heardAnnounce.value = false
        showScreen()
        // Announce off removes the two indented rows, so the switches are master + five rows.
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(6)

        (TYPE_RECEIVED_MESSAGE..BLE_DISCONNECTED_WITHOUT_SUBOPTIONS).forEach { index ->
            switchAt(index).assertIsNotEnabled()
        }
        // Master off must reach every privacy control: each merged radio-row node carries the
        // [Disabled] marker (the decoration RadioButton merged into it included), so no node with the
        // radio role stays enabled.
        composeRule.onAllNodes(hasRole(Role.RadioButton)).assertCountEquals(PRIVACY_CONTROL_COUNT)
        composeRule.onAllNodes(hasRole(Role.RadioButton) and isEnabled()).assertCountEquals(0)

        assertPersisted(emptyList())
    }

    @Test
    fun masterOffWithAnnounceOn_disablesIndentedSubOptionsAndPersistsNothing() {
        notificationsEnabled.value = false
        showScreen()
        // Announce on keeps the two indented rows rendered, so this is the only master-off
        // layout where their `enabled = masterEnabled` wiring is observable.
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(WITH_SUBOPTIONS_SWITCH_COUNT)

        switchAt(ANNOUNCE_DIRECT_ONLY).assertIsNotEnabled()
        switchAt(ANNOUNCE_EXCLUDE_TCP).assertIsNotEnabled()

        assertPersisted(emptyList())
    }

    /** Records the call and writes through to [backing], the way the real repository does. */
    private fun persist(
        name: String,
        backing: MutableStateFlow<Boolean>,
        value: Boolean,
    ) {
        persisted += "$name=$value"
        backing.value = value
    }

    private fun showScreen(onNavigateBack: () -> Unit = {}) {
        composeRule.setContent {
            NotificationSettingsScreen(
                onNavigateBack = onNavigateBack,
                viewModel = NotificationSettingsViewModel(settingsRepository, notificationHelper),
            )
        }
        composeRule.waitForIdle()
    }

    /** The exact persistence sequence the taps caused. */
    private fun assertPersisted(expected: List<String>) {
        assertTrue(
            "expected the screen to persist $expected, got $persisted",
            persisted == expected,
        )
    }

    /**
     * Role-based matcher. This Compose version dropped the `hasRole` / `hasAnyRole` matcher
     * functions, so roles are matched through [SemanticsMatcher.expectValue], the idiom
     * `NotificationPrivacyChooserTest` already uses.
     */
    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    /** The switches in declaration order (master first), scrolled into the window before use. */
    private fun switchAt(index: Int) = composeRule.onAllNodes(hasRole(Role.Switch))[index].performScrollTo()

    /** The privacy rows in enum order, scrolled into the window; each is one merged node. */
    private fun radioAt(index: Int) = composeRule.onAllNodes(hasRole(Role.RadioButton) and hasClickAction())[index].performScrollTo()

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        /** Layout with the announce sub-options expanded: master, then the type rows. */
        const val MASTER_SWITCH = 0

        const val TYPE_RECEIVED_MESSAGE = 1
        const val TYPE_FAVORITE = 2
        const val TYPE_HEARD_ANNOUNCE_WITHOUT_SUBOPTIONS = 3
        const val ANNOUNCE_DIRECT_ONLY = 4
        const val ANNOUNCE_EXCLUDE_TCP = 5
        const val BLE_CONNECTED_WITH_SUBOPTIONS = 6
        const val BLE_DISCONNECTED_WITH_SUBOPTIONS = 7

        /** Layout without the indented rows: the BLE rows sit two places earlier. */
        const val BLE_DISCONNECTED_WITHOUT_SUBOPTIONS = 5

        /** Layout with the indented rows present: master plus seven type rows. */
        const val WITH_SUBOPTIONS_SWITCH_COUNT = 8

        /** The three selectable rows. */
        const val PRIVACY_ROW_COUNT = 3

        /** Merged role nodes: the decoration RadioButton of each level merges into its row node. */
        const val PRIVACY_CONTROL_COUNT = 3

        const val PRIVACY_FULL = 0
        const val PRIVACY_NAME_ONLY = 1
        const val PRIVACY_NONE = 2
    }
}
