package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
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
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NotificationSettingsViewModel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.RuleChain
import org.robolectric.Shadows.shadowOf

/**
 * Shared layer-C fixture for [NotificationSettingsScreen] (issue 091). The screen is a Scaffold with
 * a pinned top bar above one long `Column(Modifier.verticalScroll(...))` — master card, privacy card
 * with three radio rows, the notification-types card with up to seven switch rows, and a 100.dp
 * bottom spacer — so the reachability contract pinned here is:
 *  - the back action, the only primary action pinned outside the scroll container, sits inside the
 *    window as rendered, and so does the master switch, the first thing a user must reach,
 *  - the column publishes a non-zero `VerticalScrollAxisRange.maxValue`, i.e. this window really
 *    does not fit the content and the column can scroll it,
 *  - the last content row (the BLE-disconnected row) becomes window-intersecting once scrolled to.
 *
 * Rendered in the tallest state the screen can produce: every preference on, so the two indented
 * announce sub-options are present too. `POST_NOTIFICATIONS` is granted, so the TOR-31 warning card
 * (characterized in issue 026) does not shift the layout.
 */
abstract class NotificationSettingsScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Before
    fun grantNotificationPermission() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun clearNotificationMocks() {
        clearAllMocks()
    }

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /** Roles via [SemanticsMatcher.expectValue]: this Compose version exposes no role matcher function. */
    protected fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    /** The production ViewModel over a repository pinned to every preference on. */
    protected fun allPreferencesOnViewModel(): NotificationSettingsViewModel {
        val repository =
            mockk<SettingsRepository>().apply {
                every { notificationsEnabledFlow } returns MutableStateFlow(true)
                every { notificationReceivedMessageFlow } returns MutableStateFlow(true)
                every { notificationReceivedMessageFavoriteFlow } returns MutableStateFlow(true)
                every { notificationHeardAnnounceFlow } returns MutableStateFlow(true)
                every { notificationPrivacyLevelFlow } returns MutableStateFlow(NotificationPrivacyLevel.FULL)
                every { notificationAnnounceDirectOnlyFlow } returns MutableStateFlow(true)
                every { notificationAnnounceExcludeTcpFlow } returns MutableStateFlow(true)
                every { notificationBleConnectedFlow } returns MutableStateFlow(true)
                every { notificationBleDisconnectedFlow } returns MutableStateFlow(true)
                every { hasRequestedNotificationPermissionFlow } returns MutableStateFlow(false)
                coEvery { saveNotificationsEnabled(any()) } just Runs
                coEvery { saveNotificationReceivedMessage(any()) } just Runs
                coEvery { saveNotificationReceivedMessageFavorite(any()) } just Runs
                coEvery { saveNotificationHeardAnnounce(any()) } just Runs
                coEvery { saveNotificationAnnounceDirectOnly(any()) } just Runs
                coEvery { saveNotificationAnnounceExcludeTcp(any()) } just Runs
                coEvery { saveNotificationBleConnected(any()) } just Runs
                coEvery { saveNotificationBleDisconnected(any()) } just Runs
                coEvery { markNotificationPermissionRequested() } just Runs
            }
        return NotificationSettingsViewModel(repository, mockk<NotificationHelper>())
    }

    /**
     * Pins the reachability contract described above. Scrolling goes through the semantics
     * `ScrollTo` action; injected swipe gestures do not move a `verticalScroll` axis reliably under
     * Robolectric 4.16.1 — see
     * `.scratch/ui-extraction-harness/findings/robolectric-verticalscroll-scroll-execution.md`.
     */
    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))
        assertWithinWindow(composeRule.onAllNodes(hasRole(Role.Switch))[0])

        val maxValue = publishedScrollMaxValue()
        assertTrue(
            "the notification-preference column must overflow this window so the rows below the " +
                "fold are scroll-reachable; published VerticalScrollAxisRange maxValue = $maxValue",
            maxValue > 0f,
        )

        val lastRow = composeRule.onNodeWithText(resText(R.string.settings_notif_type_ble_disconnected))
        lastRow.performScrollTo()
        assertWithinWindow(lastRow)
    }

    /** `ScrollAxisRange.maxValue` published by the scrolling column; 0f when nothing publishes one. */
    private fun publishedScrollMaxValue(): Float {
        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        val match = SCROLL_RANGE.find(tree) ?: error("No VerticalScrollAxisRange in the rendered tree:\n$tree")
        return match.groupValues[1].toFloat()
    }

    private companion object {
        val SCROLL_RANGE = Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.Ee+-]+)""")
    }
}
