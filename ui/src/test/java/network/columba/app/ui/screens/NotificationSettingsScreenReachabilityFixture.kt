package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import androidx.compose.runtime.Composable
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
import network.columba.app.ui.R
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NotificationSettingsState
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

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /** Roles via [SemanticsMatcher.expectValue]: this Compose version exposes no role matcher function. */
    protected fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    /** The screen state with every preference on (the tallest render the screen can produce). */
    protected fun allPreferencesOnState(): NotificationSettingsState =
        NotificationSettingsState(
            notificationsEnabled = true,
            receivedMessage = true,
            receivedMessageFavorite = true,
            heardAnnounce = true,
            announceDirectOnly = true,
            announceExcludeTcp = true,
            bleConnected = true,
            bleDisconnected = true,
            privacyLevel = NotificationPrivacyLevel.FULL,
            hasRequestedNotificationPermission = false,
            isLoading = false,
        )

    /** Renders the hoisted screen (state + no-op callbacks) inside the caller's composition. */
    @Composable
    protected fun renderScreen(
        state: NotificationSettingsState,
        onNavigateBack: () -> Unit = {},
    ) {
        NotificationSettingsScreen(
                onNavigateBack = onNavigateBack,
                state = state,
                onToggleNotificationsEnabled = {},
                onSetNotificationPrivacyLevel = {},
                onToggleReceivedMessage = {},
                onToggleReceivedMessageFavorite = {},
                onToggleHeardAnnounce = {},
                onToggleAnnounceDirectOnly = {},
                onToggleAnnounceExcludeTcp = {},
                onToggleBleConnected = {},
                onToggleBleDisconnected = {},
                onMarkNotificationPermissionRequested = {},
            )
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
