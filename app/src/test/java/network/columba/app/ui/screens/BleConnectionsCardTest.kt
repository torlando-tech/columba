package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.BleTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.viewmodel.BleConnectionsErrorReason
import network.columba.app.viewmodel.BleConnectionsUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [BleConnectionsCard]: Robolectric over the real production composable
 * (`IdentityScreen.kt:780-1053`) with recorders for its three callbacks — `onViewDetails`,
 * `onEnableBluetooth`, `onOpenBluetoothSettings` — which together are the whole observable effect of the
 * card. `IdentityScreen.kt:182-191` feeds it the ViewModel's `BleConnectionsUiState` plus the two shared-instance
 * flags and routes those callbacks to a navigation lambda and the Bluetooth permission controller; that caller
 * half is deliberately not modeled. Pinning which of the five state arms renders what, and which single
 * callback a tap raises, is what keeps a `:ui` extraction from swallowing the "Turn ON" affordance or wiring
 * the settings button to the details route.
 *
 * The rig holds its inputs in `MutableState` and composes the card exactly once per test — the compose rule's
 * activity refuses a second `setContent` — so the state-arm tests walk the card through several states inside one
 * composition, which is also what the identity screen does as its flow emits.
 *
 * `isSharedInstance`/`sharedInstanceOnline` get their own arm-to-arm test because the card gates every state
 * behind `bleDisabled = isSharedInstance && sharedInstanceOnline` (`:790`): a shared instance that is *online*
 * must hide the whole state body (including the counters and both action buttons), while a shared instance that
 * dropped offline must render the state again — Columba is back on its own Reticulum instance and BLE works.
 * An extraction that read the flags as `||`, or that checked only `isSharedInstance`, passes an
 * "renders the success state" test and fails here.
 *
 * The success counters are asserted against `totalConnections`/`centralConnections`/`peripheralConnections`
 * values that deliberately disagree with `connections.size`: the card prints the three fields
 * (`:888`, `:901`, `:914`) and derives only the signal word from the list, so a refactor that counted the list
 * instead of trusting the fields is caught rather than praised. The signal word is checked across every RSSI
 * band boundary because the card's `avgRssi > -50 / > -70 / > -85` chain (`:935-940`) is exclusive on both
 * sides of each threshold, which is exactly the comparison an extraction tends to invert.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class BleConnectionsCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every callback the card raises, counted per sink. */
    private class Recorder {
        var detailsViews = 0
        var enableRequests = 0
        var settingsRequests = 0
    }

    /** The card's inputs, held as state so one composition can be driven through every arm. */
    private class Rig(val recorder: Recorder = Recorder()) {
        var uiState by mutableStateOf<BleConnectionsUiState>(BleConnectionsUiState.Loading)
        var isSharedInstance by mutableStateOf(false)
        var sharedInstanceOnline by mutableStateOf(true)
    }

    // ========== Success state with connections ==========

    /**
     * The three counters are the caller's fields, not a count of [BleConnectionsUiState.Success.connections]:
     * the fields are rendered verbatim (`:886-924`) while the list only feeds the signal word, so this render
     * hands a `total` of seven with a single connection and requires seven. A card that re-derived the summary
     * from the list — plausible during extraction, since the list is already in scope — would show one.
     */
    @Test
    fun successStateRendersTheThreeCounterFieldsRatherThanCountingTheList() {
        val rig = Rig()
        rig.uiState =
            BleConnectionsUiState.Success(
                connections = listOf(BleTestFixtures.createBleConnectionInfo(rssi = BleTestFixtures.Constants.RSSI_EXCELLENT)),
                totalConnections = TOTAL_WITH_ONE_LOADED_ROW,
                centralConnections = CENTRAL_OF_SEVEN,
                peripheralConnections = PERIPHERAL_OF_SEVEN,
            )

        render(rig)

        composeRule.onNodeWithText(resText(R.string.identity_ble_connections)).assertIsDisplayed()
        composeRule.onNodeWithText(TOTAL_WITH_ONE_LOADED_ROW.toString()).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_total)).assertIsDisplayed()
        composeRule.onNodeWithText(CENTRAL_OF_SEVEN.toString()).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_central)).assertIsDisplayed()
        composeRule.onNodeWithText(PERIPHERAL_OF_SEVEN.toString()).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_peripheral)).assertIsDisplayed()
        // One loaded row must not add its own count to the summary row.
        composeRule.onNodeWithText(ONE_LOADED_ROW.toString()).assertDoesNotExist()
    }

    /**
     * The signal word is the only thing the card derives from the connection list, from the mean RSSI
     * (`:928-943`). Every band edge is visited inside one composition: -50 is *not* Excellent, -70 is not Good,
     * -85 is not Fair, because the production chain compares with `>` on all three thresholds. Turning any of
     * them into `>=` — or bucketing by the first connection instead of the average — turns one of these states
     * red.
     */
    @Test
    fun successStateLabelsAverageSignalWithEveryBandBoundaryExclusive() {
        val rig = Rig()
        render(rig)

        val bands =
            listOf(
                BleTestFixtures.Constants.RSSI_EXCELLENT to R.string.identity_signal_excellent,
                BleTestFixtures.Constants.RSSI_EXCELLENT_BOUNDARY to R.string.identity_signal_good,
                BleTestFixtures.Constants.RSSI_GOOD to R.string.identity_signal_good,
                BleTestFixtures.Constants.RSSI_GOOD_BOUNDARY to R.string.identity_signal_fair,
                BleTestFixtures.Constants.RSSI_FAIR to R.string.identity_signal_fair,
                BleTestFixtures.Constants.RSSI_FAIR_BOUNDARY to R.string.identity_signal_poor,
                BleTestFixtures.Constants.RSSI_POOR to R.string.identity_signal_poor,
            )

        for ((rssi, expectedLabelRes) in bands) {
            rig.uiState =
                BleConnectionsUiState.Success(
                    connections = listOf(BleTestFixtures.createBleConnectionInfo(rssi = rssi)),
                    totalConnections = 1,
                    centralConnections = 1,
                    peripheralConnections = 0,
                )
            composeRule.waitForIdle()

            composeRule.onNodeWithText(resText(expectedLabelRes)).assertIsDisplayed()
        }

        // The word is the average of the list, not a reading off one row: this pair straddles Good, so a card
        // that took `connections.first().rssi` would answer Excellent and one that took `last()` would answer
        // Poor, while the correct average (`IdentityScreen.kt:930-933`) sits in the middle band.
        rig.uiState =
            BleConnectionsUiState.Success(
                connections =
                    listOf(
                        BleTestFixtures.createBleConnectionInfo(rssi = STRADDLING_STRONG_RSSI),
                        BleTestFixtures.createBleConnectionInfo(rssi = STRADDLING_WEAK_RSSI),
                    ),
                totalConnections = STRADDLING_PAIR,
                centralConnections = STRADDLING_PAIR,
                peripheralConnections = 0,
            )
        composeRule.waitForIdle()

        composeRule.onNodeWithText(resText(R.string.identity_signal_good)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_signal_excellent)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_signal_poor)).assertDoesNotExist()
    }

    /**
     * "View Details" is the card's only always-available route: exactly once, and it must not also ask to
     * enable Bluetooth or open the system settings — the three callbacks live in the same card and cross-wiring
     * them here is the cheapest way for an extraction to send the user to the wrong screen.
     */
    @Test
    fun viewDetailsClickOpensTheBleDetailsRouteOnceAndRaisesNothingElse() {
        val rig = Rig()
        rig.uiState = successWithOneConnection()
        render(rig)

        composeRule.onNodeWithText(resText(R.string.identity_view_details_caps)).performClick()

        assertEquals(1, rig.recorder.detailsViews)
        assertEquals(0, rig.recorder.enableRequests)
        assertEquals(0, rig.recorder.settingsRequests)
    }

    /**
     * The details route is a `TextButton`, so it carries a click action of its own; the card body around it is
     * not clickable. Asserting the count of clickable nodes keeps a future `Modifier.clickable` on the card (or
     * on the stats row) from stealing taps that the identity screen expects to land on the button only.
     */
    @Test
    fun successStateOffersExactlyOneClickableAffordanceSoTheDetailsTapCannotLandElsewhere() {
        val rig = Rig()
        rig.uiState = successWithOneConnection()
        render(rig)

        assertEquals(1, clickableNodeCount())

        composeRule.onAllNodes(hasClickAction()).onFirst().performClick()

        assertEquals(1, rig.recorder.detailsViews)
    }

    // ========== Success state with no connections ==========

    /**
     * Zero connections is not an error and not "off": the card shows Bluetooth is up, says nothing is
     * connected, and offers the system settings as the one action — no counters, no signal word, no details
     * route (`:836-873`). The absent needles are the point: an extraction that kept the stats row for the empty
     * state would render three zeroes the user has no way to interpret.
     */
    @Test
    fun successWithoutConnectionsSaysBluetoothIsOnWithoutAnyCountersOrDetailsRoute() {
        val rig = Rig()
        rig.uiState = emptySuccess()
        render(rig)

        composeRule.onNodeWithText(resText(R.string.identity_bluetooth_on)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_no_active_ble_connections)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_bluetooth_settings)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_total)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_view_details_caps)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_turn_on)).assertDoesNotExist()
    }

    /**
     * The empty-state button is the *settings* sink, not the details sink: the identity screen opens the system
     * Bluetooth panel from it, so raising `onViewDetails` instead would push the user into an empty in-app
     * screen. `onEnableBluetooth` must stay at zero too — the adapter is already on in this arm.
     */
    @Test
    fun emptySuccessBluetoothSettingsButtonOpensTheSystemSettingsAndNothingElse() {
        val rig = Rig()
        rig.uiState = emptySuccess()
        render(rig)

        composeRule.onNodeWithText(resText(R.string.identity_bluetooth_settings)).performClick()

        assertEquals(1, rig.recorder.settingsRequests)
        assertEquals(0, rig.recorder.detailsViews)
        assertEquals(0, rig.recorder.enableRequests)
    }

    // ========== Loading / PermissionsRequired ==========

    /**
     * Loading renders a spinner plus its own line and nothing else (`:819-833`): no route, no settings, no
     * Turn ON. A card that kept the previous state's buttons mounted while reloading would let the user tap
     * through to a screen whose data has not arrived.
     */
    @Test
    fun loadingStateShowsItsOwnLineAndHoldsEveryActionBack() {
        val rig = Rig()
        render(rig)

        composeRule.onNodeWithText(resText(R.string.identity_loading_connections)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_view_details_caps)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_bluetooth_settings)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_turn_on)).assertDoesNotExist()
        assertEquals(0, clickableNodeCount())
    }

    /**
     * `PermissionsRequired` is a single explanatory line with no action at all (`:1007-1013`) — the identity
     * screen requests the runtime permissions itself, so a card that grew a button here would offer a second,
     * uncoordinated permission path.
     */
    @Test
    fun permissionsRequiredStateRendersThePromptAloneWithNoActionAnywhere() {
        val rig = Rig()
        render(rig)
        rig.uiState = BleConnectionsUiState.PermissionsRequired
        composeRule.waitForIdle()

        composeRule.onNodeWithText(resText(R.string.identity_ble_permissions_required)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_turn_on)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_view_details_caps)).assertDoesNotExist()
        assertEquals(0, clickableNodeCount())
    }

    // ========== Error ==========

    /**
     * The error line is `error_prefix` wrapping `detail` when the caller supplied one and the reason's own
     * string when it did not (`:996-1000`, `BleConnectionsViewModel.kt:33-38`). All three arms are driven
     * through one composition so the precedence is measured rather than assumed: a detail wins over the reason,
     * a null detail falls back to the reason, and a different reason falls back to a different string. A card
     * that ignored `detail` (or always printed the reason) would make the refresh-failure and unknown-failure
     * cases indistinguishable to the user.
     */
    @Test
    fun errorStatePrefersTheCallersDetailAndOtherwisePrintsTheReasonString() {
        val rig = Rig()
        render(rig)

        val detail = "Radio is off"
        rig.uiState = BleConnectionsUiState.Error(detail = detail)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(formatRes(R.string.error_prefix, detail)).assertIsDisplayed()

        rig.uiState = BleConnectionsUiState.Error(detail = null)
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText(formatRes(R.string.error_prefix, resText(R.string.error_unknown)))
            .assertIsDisplayed()

        rig.uiState = BleConnectionsUiState.Error(detail = null, reason = BleConnectionsErrorReason.REFRESH_FAILED)
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText(formatRes(R.string.error_prefix, resText(R.string.ble_failed_to_refresh)))
            .assertIsDisplayed()
    }

    // ========== BluetoothDisabled ==========

    /**
     * Adapter off: the warning line plus a full-width "Turn ON" button, which raises `onEnableBluetooth` and
     * nothing else (`:1015-1047`). The identity screen hands that callback the permission controller's
     * enable request, so raising `onOpenBluetoothSettings` instead would leave the adapter off while looking
     * like something happened.
     */
    @Test
    fun bluetoothDisabledStateTurnsBluetoothOnAndNeitherOpensSettingsNorNavigates() {
        val rig = Rig()
        rig.uiState = BleConnectionsUiState.BluetoothDisabled
        render(rig)

        composeRule.onNodeWithText(resText(R.string.identity_bluetooth_off)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_turn_on)).performClick()

        assertEquals(1, rig.recorder.enableRequests)
        assertEquals(0, rig.recorder.settingsRequests)
        assertEquals(0, rig.recorder.detailsViews)
    }

    /**
     * Both action callbacks carry production defaults (`:783-784`), and the identity screen always passes
     * `onEnableBluetooth` — so this rig leaves both arguments out and the defaults are the code under test. The
     * buttons must still render (otherwise the arm looks broken in a caller that has no controller yet), and
     * tapping either must stay inert rather than falling through to `onViewDetails`. "Turn ON" covers the
     * `onEnableBluetooth` default; the same rig is then moved to the empty `Success` arm, whose "Bluetooth
     * Settings" button is the only place the `onOpenBluetoothSettings` default runs, so neither default can be
     * quietly pointed at the navigation lambda or made to throw.
     */
    @Test
    fun omittedOptionalCallbacksKeepTheButtonsMountedButATapOnThemRaisesNothing() {
        val rig = Rig()
        rig.uiState = BleConnectionsUiState.BluetoothDisabled
        render(rig, supplyOptionalCallbacks = false)

        composeRule.onNodeWithText(resText(R.string.identity_turn_on)).assertIsDisplayed().performClick()

        assertEquals(0, rig.recorder.enableRequests)
        assertEquals(0, rig.recorder.settingsRequests)
        assertEquals(0, rig.recorder.detailsViews)

        // The other default is only reachable from the empty-success arm, so the same composition is moved
        // there rather than rendered again.
        rig.uiState = emptySuccess()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(resText(R.string.identity_bluetooth_settings)).assertIsDisplayed().performClick()

        assertEquals(0, rig.recorder.enableRequests)
        assertEquals(0, rig.recorder.settingsRequests)
        assertEquals(0, rig.recorder.detailsViews)
    }

    // ========== Shared-instance gate ==========

    /**
     * With an online shared Reticulum instance the card must show *only* the explanation: every state arm is
     * behind `bleDisabled`, so even a Success state carrying connections renders no counters and no routes, and
     * `BluetoothDisabled` renders no Turn ON (`:811-816`). Nothing may be raised from either arm — there is no
     * affordance left in the card, and a card that kept the buttons mounted would offer to enable a radio that
     * the shared instance owns.
     */
    @Test
    fun sharedOnlineInstanceReplacesEveryStateWithTheExplanationAndSwallowsAllThreeCallbacks() {
        val rig = Rig()
        rig.isSharedInstance = true
        rig.sharedInstanceOnline = true
        rig.uiState = successWithOneConnection()
        render(rig)

        composeRule.onNodeWithText(resText(R.string.identity_ble_connections)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_ble_shared_disabled)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_total)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_view_details_caps)).assertDoesNotExist()
        assertEquals(0, clickableNodeCount())

        rig.uiState = BleConnectionsUiState.BluetoothDisabled
        composeRule.waitForIdle()
        composeRule.onNodeWithText(resText(R.string.identity_turn_on)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_bluetooth_off)).assertDoesNotExist()

        assertEquals(0, rig.recorder.detailsViews)
        assertEquals(0, rig.recorder.enableRequests)
        assertEquals(0, rig.recorder.settingsRequests)
    }

    /**
     * The gate is a conjunction: a shared instance that went offline means Columba fell back to its own
     * Reticulum instance, so BLE works again and the state must render exactly as it would with
     * `isSharedInstance = false` — counters visible, details route live (`:788-790` comment is the contract,
     * `bleDisabled` the implementation). `||` instead of `&&` hides a working radio behind an explanation that
     * is no longer true.
     */
    @Test
    fun offlineSharedInstanceStillRendersTheStateAndItsRouteStillNavigates() {
        val rig = Rig()
        rig.isSharedInstance = true
        rig.sharedInstanceOnline = false
        rig.uiState = successWithOneConnection()
        render(rig)

        composeRule.onNodeWithText(resText(R.string.identity_ble_shared_disabled)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.identity_total)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.identity_view_details_caps)).performClick()

        assertEquals(1, rig.recorder.detailsViews)
    }

    // ========== Rig ==========

    private fun successWithOneConnection(): BleConnectionsUiState.Success =
        BleConnectionsUiState.Success(
            connections = listOf(BleTestFixtures.createBleConnectionInfo(rssi = BleTestFixtures.Constants.RSSI_EXCELLENT)),
            totalConnections = 1,
            centralConnections = 1,
            peripheralConnections = 0,
        )

    private fun emptySuccess(): BleConnectionsUiState.Success =
        BleConnectionsUiState.Success(
            connections = emptyList(),
            totalConnections = 0,
            centralConnections = 0,
            peripheralConnections = 0,
        )

    private fun render(
        rig: Rig,
        supplyOptionalCallbacks: Boolean = true,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                if (supplyOptionalCallbacks) {
                    BleConnectionsCard(
                        uiState = rig.uiState,
                        onViewDetails = { rig.recorder.detailsViews++ },
                        onEnableBluetooth = { rig.recorder.enableRequests++ },
                        onOpenBluetoothSettings = { rig.recorder.settingsRequests++ },
                        isSharedInstance = rig.isSharedInstance,
                        sharedInstanceOnline = rig.sharedInstanceOnline,
                    )
                } else {
                    // No enable/settings arguments at all, so the production defaults
                    // (`IdentityScreen.kt:783-784`) are what runs; a rig that stood in for them with harness
                    // no-ops would keep passing if those defaults were removed.
                    BleConnectionsCard(
                        uiState = rig.uiState,
                        onViewDetails = { rig.recorder.detailsViews++ },
                        isSharedInstance = rig.isSharedInstance,
                        sharedInstanceOnline = rig.sharedInstanceOnline,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** How many nodes in the composition carry a click action, i.e. how many affordances the card offers. */
    private fun clickableNodeCount(): Int = composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun formatRes(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    companion object {
        /** A summary that cannot be reproduced by counting the loaded list. */
        private const val TOTAL_WITH_ONE_LOADED_ROW = 7
        private const val CENTRAL_OF_SEVEN = 5
        private const val PERIPHERAL_OF_SEVEN = 2
        private const val ONE_LOADED_ROW = 1

        /** Two readings whose average falls in neither endpoint's band. */
        private const val STRADDLING_STRONG_RSSI = -40
        private const val STRADDLING_WEAK_RSSI = -90
        private const val STRADDLING_PAIR = 2
    }
}
