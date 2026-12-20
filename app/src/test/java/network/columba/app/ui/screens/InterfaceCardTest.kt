package network.columba.app.ui.screens

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [InterfaceCard]: Robolectric over the real production composable
 * (`InterfaceManagementScreen.kt:681-906`), faked only at its seams — recorder lambdas for `onToggle`,
 * `onClick`, `onLongClick`, `onErrorClick`, `onRequestPermissions`. No ViewModel, no capability lookup and
 * no navigation host sits behind those five; they are the card's whole observable effect, and
 * `InterfaceManagementScreen.kt:384-411` is the only production caller, so pinning the arguments and the
 * call counts is what keeps a `:ui` extraction from persisting the wrong enabled flag or swallowing a tap.
 *
 * Covered per callback: `onToggle` receives the negated state once when the switch is tapped; the switch is
 * gated by `shouldToggleBeEnabled` (`InterfaceManagementUtils.kt:102`) so a BLE interface with Bluetooth off
 * renders a switch that cannot be toggled at all; `onRequestPermissions` fires only from the permission row
 * and the row degrades to text-only when the caller passes no callback (`:816`); `onErrorClick` makes the
 * error line clickable and only when supplied (`:852`).
 *
 * States, beyond the callbacks: which of the four right-column status strings renders and in what precedence
 * (`InterfaceManagementScreen.kt:875-880`) — `Disabled` beats a live `isOnline == true`, `Restricted` is
 * chosen over `Offline` exactly when `restrictionView` is `Blocked`/`NoNetwork`; the same decision drives
 * the chip, and the chip's paused/unpaused label pair plus its disappearance for a disabled interface are
 * pinned here because `restrictionView` returns `NotApplicable` for disabled entities
 * (`InterfaceManagementUtils.kt:162`); the spawned-peer line uses the `iface_peer_count` plural and is absent
 * at zero; the three-way clickable branch (`:732-750`) is characterized for every combination, including the
 * `onLongClick`-only arm where production wires an empty `onClick` — a dead click target users cannot feel,
 * counted here rather than wished away; and the type icon's content description is composed from the
 * type label so screen readers announce the interface kind.
 *
 * Pairing-required repair and RNode battery are already pinned by `InterfaceManagementScreenTest.kt:38-176`
 * and are deliberately not re-rendered here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Every callback the card raises, in call order, per sink. */
    private class Recorder {
        val toggles = mutableListOf<Boolean>()
        var clicks = 0
        var longClicks = 0
        var errorClicks = 0
        var permissionRequests = 0

        /** Every sink except [toggles] - the "and nothing else fired" check. */
        fun otherCalls(): Int = clicks + longClicks + errorClicks + permissionRequests
    }

    /** Which of the two navigation callbacks the caller supplies (`:732-750` branches on this). */
    private enum class ClickMode {
        BOTH,
        CLICK_ONLY,
        LONG_ONLY,
        NONE,
    }

    private data class CardConfig(
        val entity: InterfaceEntity,
        val peerCount: Int = 0,
        val withErrorDialog: Boolean = true,
        val withPermissionRequest: Boolean = true,
    )

    // ========== onToggle ==========

    /**
     * The switch is the card's only write path into the database. Tapping an enabled interface must hand
     * `false` to `onToggle` exactly once - the screen forwards that straight to `viewModel.toggleInterface`
     * (`InterfaceManagementScreen.kt:390-394`) - and must not be mistaken for a navigation tap.
     */
    @Test
    fun switchClickOnEnabledInterfaceHandsFalseToOnToggleOnceAndNothingElse() {
        val recorder = Recorder()
        renderCard(CardConfig(TCP_CLIENT), recorder, isOnline = true)

        composeRule.onNode(isToggleable()).assertIsOn().performClick()

        assertEquals(listOf(false), recorder.toggles)
        assertEquals(0, recorder.otherCalls())
    }

    /**
     * `toggleEnabled` comes from `shouldToggleBeEnabled` (`InterfaceManagementUtils.kt:102-115`): a BLE
     * interface is untoggleable unless Bluetooth is on AND permissions are granted. With Bluetooth off the
     * switch must refuse the tap - pinned behaviourally, through `onToggle` staying silent, because this
     * Material3 version exposes no `Disabled` semantics property on the switch node, so "greyed out" is only
     * observable through what the tap does. The switch must still read the entity's own enabled state
     * (`ToggleableState = On`), so the row does not tell the user their interface is switched off when it
     * merely cannot run right now; `getErrorMessage`'s `"Bluetooth Off"` arm (`InterfaceManagementUtils.kt:75`)
     * is what says why.
     */
    @Test
    fun bleInterfaceWithBluetoothOffRefusesTheToggleTapAndStillShowsTheInterfaceEnabled() {
        val recorder = Recorder()
        renderCard(CardConfig(BLE_INTERFACE), recorder, bluetoothState = BluetoothAdapter.STATE_OFF, isOnline = false)

        composeRule.onNode(isToggleable()).assertIsOn()
        composeRule.onNodeWithText("Bluetooth Off").assertIsDisplayed()

        composeRule.onNode(isToggleable()).performClick()

        assertEquals(emptyList<Boolean>(), recorder.toggles)
    }

    // ========== onClick / onLongClick ==========

    /**
     * The card body is `combinedClickable`; tapping it navigates to stats and must not read as a toggle or
     * a long-press menu.
     */
    @Test
    fun cardBodyClickOpensTheDetailPageOnceAndNeverTheContextMenu() {
        val recorder = Recorder()
        renderCard(CardConfig(TCP_CLIENT), recorder, isOnline = true)

        composeRule.onNodeWithText(TCP_CLIENT.name).performClick()

        assertEquals(1, recorder.clicks)
        assertEquals(0, recorder.longClicks)
        assertEquals(emptyList<Boolean>(), recorder.toggles)
        assertEquals(0, recorder.errorClicks)
    }

    /** The same node's long press raises the context menu instead, once, without navigating. */
    @Test
    fun cardLongPressOpensTheContextMenuOnceAndNeverNavigates() {
        val recorder = Recorder()
        renderCard(CardConfig(TCP_CLIENT), recorder, isOnline = true)

        composeRule.onNodeWithText(TCP_CLIENT.name).performTouchInput { longClick() }

        assertEquals(1, recorder.longClicks)
        assertEquals(0, recorder.clicks)
        assertEquals(emptyList<Boolean>(), recorder.toggles)
    }

    /**
     * Both navigation callbacks absent (`:749` `else -> Modifier`) leaves the card with exactly one click
     * target - the switch. This is the rig for callers that render the card read-only.
     */
    @Test
    fun cardWithNeitherNavigationCallbackLeavesTheSwitchAsItsOnlyClickTarget() {
        renderCard(CardConfig(TCP_CLIENT), Recorder(), clickMode = ClickMode.NONE, isOnline = true)

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    /**
     * `onClick == null && onLongClick != null` takes the third branch (`:742-748`), which wires
     * `onClick = {}`: the card becomes a click target that does nothing, so the switch plus the dead body
     * make two click targets. Characterized rather than fixed - it is what a `:ui` extraction must reproduce
     * until someone decides the dead target is a bug (finding note, not a test-side opinion).
     */
    @Test
    fun longPressOnlyCardAddsADeadClickTargetAndStillRaisesTheContextMenu() {
        val recorder = Recorder()
        renderCard(CardConfig(TCP_CLIENT), recorder, clickMode = ClickMode.LONG_ONLY, isOnline = true)

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(2)

        composeRule.onNodeWithText(TCP_CLIENT.name).performTouchInput { longClick() }

        assertEquals(1, recorder.longClicks)
        assertEquals(0, recorder.clicks)
    }

    /**
     * The `onClick != null && onLongClick == null` arm (`:740-741`) uses plain `clickable`, not
     * `combinedClickable`: with no long-click handler, Compose delivers a press held past the long-press
     * timeout as an ordinary tap, so the gesture navigates. Characterized because the modifier choice, not a
     * guard, decides it - the same gesture opens a menu in the `BOTH` arm above and fires nothing recorded in
     * the `LONG_ONLY` arm.
     */
    @Test
    fun clickOnlyCardTurnsALongPressIntoANavigationTapInsteadOfAMenu() {
        val recorder = Recorder()
        renderCard(CardConfig(TCP_CLIENT), recorder, clickMode = ClickMode.CLICK_ONLY, isOnline = true)

        composeRule.onNodeWithText(TCP_CLIENT.name).performTouchInput { longClick() }

        assertEquals(1, recorder.clicks)
        assertEquals(0, recorder.longClicks)
    }

    // ========== Status column precedence ==========

    /**
     * `Disabled` is chosen first in the status `when` (`:876`), before the online check, and the switch reads
     * the same flag. A `true` `isOnline` from a stale debug snapshot must not outvote the user's setting.
     */
    @Test
    fun disabledInterfaceReadsDisabledRatherThanOnlineEvenWithALiveOnlineFlag() {
        renderCard(CardConfig(TCP_DISABLED), Recorder(), isOnline = true)

        composeRule.onNodeWithText(context.getString(R.string.iface_disabled)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.iface_online)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.iface_offline)).assertDoesNotExist()
        composeRule.onNode(isToggleable()).assertIsOff()
    }

    /** An enabled interface with no live link reads `Offline` and shows `getErrorMessage`'s offline text. */
    @Test
    fun enabledInterfaceWithoutALinkReadsOfflineAndShowsTheOfflineErrorLine() {
        renderCard(CardConfig(TCP_CLIENT), Recorder(), isOnline = false)

        composeRule.onNodeWithText(context.getString(R.string.iface_offline)).assertIsDisplayed()
        composeRule.onNodeWithText("Interface Offline").assertIsDisplayed()
    }

    // ========== onToggle gating via the error line ==========

    /**
     * The error line is the entry point of the detail dialog (`onErrorClick`,
     * `InterfaceManagementScreen.kt:402`), and only when the caller passes one.
     */
    @Test
    fun errorLineClickOpensTheInterfaceDetailDialogOnceAndNothingElse() {
        val recorder = Recorder()
        renderCard(CardConfig(TCP_CLIENT), recorder, isOnline = false)

        composeRule.onNodeWithText("Interface Offline").performClick()

        assertEquals(1, recorder.errorClicks)
        assertEquals(0, recorder.clicks + recorder.longClicks + recorder.permissionRequests)
        assertEquals(emptyList<Boolean>(), recorder.toggles)
    }

    /**
     * The error line is the entry point of the detail dialog only when the caller supplies `onErrorClick`
     * (`:852`), so without it the card exposes exactly its two ordinary targets - the body and the switch -
     * and an always-clickable sentence cannot pass. The complementary render is
     * [errorLineClickOpensTheInterfaceDetailDialogOnceAndNothingElse], which taps that same sentence into the
     * dialog; `composeRule` allows one `setContent` per test, so the pair is two tests rather than one.
     */
    @Test
    fun errorLineAddsNoClickTargetWhenTheCallerPassesNoDialogCallback() {
        renderCard(CardConfig(TCP_CLIENT, withErrorDialog = false), Recorder(), isOnline = false)

        composeRule.onNodeWithText("Interface Offline").assertIsDisplayed()
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(2)
    }

    // ========== BLE permission row ==========

    /**
     * The permission row is the only place `onRequestPermissions` can be raised, and the button is rendered
     * only when the callback exists (`:816-824`) - the screen supplies it for BLE interfaces only
     * (`InterfaceManagementScreen.kt:406-410`).
     */
    @Test
    fun blePermissionRowGrantButtonRequestsPermissionOnceAndTogglesNothing() {
        val recorder = Recorder()
        renderCard(CardConfig(BLE_INTERFACE), recorder, blePermissionsGranted = false, isOnline = false)

        composeRule.onNodeWithText(context.getString(R.string.iface_mgmt_ble_permission_required))
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.iface_grant)).performClick()

        assertEquals(1, recorder.permissionRequests)
        assertEquals(emptyList<Boolean>(), recorder.toggles)
        assertEquals(0, recorder.clicks + recorder.longClicks + recorder.errorClicks)
    }

    /**
     * `onRequestPermissions == null` (what the screen passes for a non-BLE row, and what any caller can
     * pass) still explains the problem but offers no button - a card that rendered a Grant button with
     * nowhere to send it would strand the tap.
     */
    @Test
    fun blePermissionPromptWithoutACallbackShowsTheTextAndNoGrantButton() {
        renderCard(
            CardConfig(BLE_INTERFACE, withPermissionRequest = false),
            Recorder(),
            blePermissionsGranted = false,
            isOnline = false,
        )

        composeRule.onNodeWithText(context.getString(R.string.iface_mgmt_ble_permission_required))
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.iface_grant)).assertDoesNotExist()
    }

    // ========== Network restriction chip ==========

    /**
     * A Wi-Fi-only interface while the device rides cellular is dropped by the runtime filter, so the card
     * must say `Restricted` rather than `Offline` and carry the paused chip
     * (`InterfaceManagementUtils.kt:168-170`, `:1846-1851`).
     */
    @Test
    fun wifiOnlyInterfaceOnCellularReportsRestrictedWithThePausedChip() {
        renderCard(CardConfig(AUTO_INTERFACE), Recorder(), currentTransport = CurrentTransport.CELLULAR, isOnline = false)

        composeRule.onNodeWithText(context.getString(R.string.interface_restriction_wifi_only_paused)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_status_restricted)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.iface_offline)).assertDoesNotExist()
    }

    /**
     * The same entity on Wi-Fi is running: unpaused chip, `Online` status. Pinned against the previous test
     * so neither label can be hard-wired.
     */
    @Test
    fun wifiOnlyInterfaceOnWifiUsesThePlainChipAndReadsOnline() {
        renderCard(CardConfig(AUTO_INTERFACE), Recorder(), currentTransport = CurrentTransport.WIFI_LIKE, isOnline = true)

        composeRule.onNodeWithText(context.getString(R.string.interface_restriction_wifi_only)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_restriction_wifi_only_paused)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.iface_online)).assertIsDisplayed()
    }

    /**
     * A disabled interface hides the chip entirely (`InterfaceManagementUtils.kt:162`): the card already
     * reads `Disabled`, and a "paused" chip would blame the transport policy for the user's own switch.
     */
    @Test
    fun disabledInterfaceHidesTheRestrictionChipEvenWhenTheTransportExcludesIt() {
        renderCard(CardConfig(AUTO_DISABLED), Recorder(), currentTransport = CurrentTransport.CELLULAR, isOnline = false)

        composeRule.onNodeWithText(context.getString(R.string.iface_disabled)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_restriction_wifi_only_paused)).assertDoesNotExist()
    }

    // ========== Spawned peer count ==========

    /**
     * `iface_peer_count` is a plural, and the line is gated on `peerCount > 0` (`:891`). Three cards render
     * at once here so the singular, the plural and the absent case are distinguished in one tree, with the
     * card names chosen to contain no "peer" substring so the count is the chip's alone.
     */
    @Test
    fun peerCountLineUsesTheSingularAndPluralFormsAndVanishesAtZero() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    InterfaceCard(
                        interfaceEntity = InterfaceEntity(id = 1, name = "Silent Card", type = "TCPClient", configJson = "{}"),
                        onToggle = {},
                        bluetoothState = BluetoothAdapter.STATE_ON,
                        blePermissionsGranted = true,
                        currentTransport = CurrentTransport.WIFI_LIKE,
                        isOnline = true,
                    )
                    InterfaceCard(
                        interfaceEntity = InterfaceEntity(id = 2, name = "Solo Card", type = "TCPClient", configJson = "{}"),
                        onToggle = {},
                        bluetoothState = BluetoothAdapter.STATE_ON,
                        blePermissionsGranted = true,
                        currentTransport = CurrentTransport.WIFI_LIKE,
                        isOnline = true,
                        peerCount = 1,
                    )
                    InterfaceCard(
                        interfaceEntity = InterfaceEntity(id = 3, name = "Crowd Card", type = "TCPClient", configJson = "{}"),
                        onToggle = {},
                        bluetoothState = BluetoothAdapter.STATE_ON,
                        blePermissionsGranted = true,
                        currentTransport = CurrentTransport.WIFI_LIKE,
                        isOnline = true,
                        peerCount = 3,
                    )
                }
            }
        }

        composeRule.onNodeWithText("1 peer").assertIsDisplayed()
        composeRule.onNodeWithText("3 peers").assertIsDisplayed()
        composeRule.onAllNodes(hasText("peer", substring = true)).assertCountEquals(2)
    }

    // ========== Type icon ==========

    /**
     * The type icon is the card's only non-text affordance and its description is composed from the same
     * type label the body shows (`:762-766`), so a screen reader announces "TCP Client interface" rather
     * than an unlabelled antenna.
     */
    @Test
    fun typeIconAnnouncesTheInterfaceTypeLabelComposedIntoTheCardDescription() {
        renderCard(CardConfig(TCP_CLIENT), Recorder(), isOnline = true)

        val expected = context.getString(
            R.string.iface_mgmt_card_type_desc,
            context.getString(R.string.iface_cfg_type_tcp_client),
        )
        composeRule.onNodeWithContentDescription(expected).assertIsDisplayed()
    }

    // ========== Rig ==========

    private fun renderCard(
        config: CardConfig,
        recorder: Recorder = Recorder(),
        clickMode: ClickMode = ClickMode.BOTH,
        bluetoothState: Int = BluetoothAdapter.STATE_ON,
        blePermissionsGranted: Boolean = true,
        currentTransport: CurrentTransport = CurrentTransport.WIFI_LIKE,
        isOnline: Boolean? = null,
    ) {
        val hasClick = clickMode == ClickMode.BOTH || clickMode == ClickMode.CLICK_ONLY
        val hasLongClick = clickMode == ClickMode.BOTH || clickMode == ClickMode.LONG_ONLY
        composeRule.setContent {
            MaterialTheme {
                InterfaceCard(
                    interfaceEntity = config.entity,
                    onClick = if (hasClick) {
                        { recorder.clicks++ }
                    } else {
                        null
                    },
                    onClickLabel = if (hasClick) context.getString(R.string.view_interface_details) else null,
                    onLongClick = if (hasLongClick) {
                        { recorder.longClicks++ }
                    } else {
                        null
                    },
                    onLongClickLabel = if (hasLongClick) context.getString(R.string.interface_actions) else null,
                    onToggle = { recorder.toggles += it },
                    bluetoothState = bluetoothState,
                    blePermissionsGranted = blePermissionsGranted,
                    currentTransport = currentTransport,
                    isOnline = isOnline,
                    peerCount = config.peerCount,
                    onErrorClick = if (config.withErrorDialog) {
                        { recorder.errorClicks++ }
                    } else {
                        null
                    },
                    onRequestPermissions = if (config.withPermissionRequest) {
                        { recorder.permissionRequests++ }
                    } else {
                        null
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    companion object {
        private val TCP_CLIENT =
            InterfaceEntity(
                id = 11,
                name = "Laptop Tunnel",
                type = "TCPClient",
                configJson = """{"target_host":"10.0.0.5","target_port":4242}""",
            )

        private val TCP_DISABLED = TCP_CLIENT.copy(enabled = false)

        private val BLE_INTERFACE =
            InterfaceEntity(
                id = 12,
                name = "Nearby Radio",
                type = "AndroidBLE",
                configJson = "{}",
            )

        /** No `network_restriction` key: `parseRestrictionForEntity` defaults AutoInterface to Wi-Fi-only. */
        private val AUTO_INTERFACE =
            InterfaceEntity(
                id = 13,
                name = "Yard Mesh",
                type = "AutoInterface",
                configJson = """{"group_id":"yard"}""",
            )

        private val AUTO_DISABLED = AUTO_INTERFACE.copy(enabled = false)
    }
}
