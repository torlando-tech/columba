package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.mockk.every
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.R
import network.columba.app.test.InterfaceStatsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.InterfaceStatsState
import network.columba.app.viewmodel.InterfaceStatsViewModel
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [InterfaceStatsScreen]: which callbacks the screen issues, with what arguments, and
 * which surfaces it deliberately withholds. The screen has no tests of its own, so before this file
 * nothing pinned that the back arrow or the error screen's `Go Back` leaves, that the status switch
 * routes to `toggleEnabled`, that `Edit Configuration` carries the interface id *and* type the
 * editor needs, that the editor is absent for types it cannot edit, or that the USB-permission
 * prompt appears only for an enabled, offline, permission-less interface.
 *
 * Command tests assert the resulting UI, not only the call: the pinned state flow is advanced in the
 * command's stub, so a screen that calls the ViewModel but renders stale state still fails.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceStatsScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun backArrowLeavesTheScreen() {
        var navigated = false
        setContent(InterfaceStatsTestFixtures.rnodeState(), onNavigateBack = { navigated = true })

        composeRule.onNodeWithContentDescription("Back").performClick()

        assertTrue("The top bar arrow must leave the stats screen", navigated)
    }

    @Test
    fun errorScreenOffersOnlyTheWayOut() {
        var navigated = false
        setContent(
            InterfaceStatsState(
                isLoading = false,
                errorMessage = UiMessage.Text(R.string.iface_stats_not_found),
            ),
            onNavigateBack = { navigated = true },
        )

        composeRule.onNodeWithText("Interface not found").assertIsDisplayed()
        composeRule.onNodeWithText("Go Back").performClick()

        assertTrue("The error branch must offer a way out", navigated)
    }

    @Test
    fun statusSwitchTurnsTheInterfaceOffThroughTheViewModel() {
        val states = MutableStateFlow(InterfaceStatsTestFixtures.rnodeState())
        var toggles = 0
        setContent(
            stateFlow = states,
            onToggleEnabled = {
                toggles++
                states.value = states.value.copy(interfaceEnabled = false, isOnline = false)
            },
        )

        composeRule.onNodeWithText("ENABLED").assertIsDisplayed()
        composeRule.onNode(isToggleable()).performClick()
        composeRule.waitForIdle()

        assertEquals(1, toggles)
        composeRule.onNodeWithText("DISABLED").assertIsDisplayed()
        composeRule.onNodeWithText("ENABLED").assertDoesNotExist()
    }

    @Test
    fun editActionCarriesTheInterfaceIdAndType() {
        var editedId: Long? = null
        var editedType: String? = null
        // A frame tall enough to hold the whole column: this test is about the routing arguments,
        // and the action it taps is the column's last row.
        setContent(
            InterfaceStatsTestFixtures.tcpState(),
            onNavigateToEdit = { id, type ->
                editedId = id
                editedType = type
            },
            windowHeightDp = TALL_WINDOW_DP,
        )

        composeRule.onNodeWithText("Edit Configuration").performClick()

        assertEquals(
            "The editor must receive the interface id it is editing",
            InterfaceStatsTestFixtures.INTERFACE_ID,
            editedId,
        )
        assertEquals(
            "The editor must receive the interface type to pick its form",
            InterfaceStatsTestFixtures.EDITABLE_TYPE,
            editedType,
        )
    }

    @Test
    fun typesWithoutAnEditorOfferNoEditAction() {
        setContent(
            InterfaceStatsTestFixtures.tcpState(
                isOnline = true,
                isConnecting = false,
                type = InterfaceStatsTestFixtures.NON_EDITABLE_TYPE,
            ),
        )

        composeRule.onNodeWithText("ONLINE").assertIsDisplayed()
        composeRule.onNodeWithText("Edit Configuration").assertDoesNotExist()
    }

    @Test
    fun grantUsbPermissionRoutesAndClearsThePrompt() {
        val states =
            MutableStateFlow(
                InterfaceStatsTestFixtures.tcpState(
                    isOnline = false,
                    isConnecting = false,
                    needsUsbPermission = true,
                ),
            )
        var requests = 0
        setContent(
            stateFlow = states,
            onRequestUsbPermission = {
                requests++
                states.value = states.value.copy(needsUsbPermission = false)
            },
        )

        composeRule.onNodeWithText("USB permission required").assertIsDisplayed()
        composeRule.onNodeWithText("Grant USB Permission").performClick()
        composeRule.waitForIdle()

        assertEquals(1, requests)
        composeRule.onNodeWithText("USB permission required").assertDoesNotExist()
    }

    @Test
    fun onlineInterfaceIsNotAskedForUsbPermission() {
        setContent(
            InterfaceStatsTestFixtures.tcpState(
                isOnline = true,
                isConnecting = false,
                needsUsbPermission = true,
            ),
        )

        composeRule.onNodeWithText("ONLINE").assertIsDisplayed()
        composeRule.onNodeWithText("USB permission required").assertDoesNotExist()
    }

    @Test
    fun disabledInterfaceIsNotAskedForUsbPermission() {
        setContent(
            InterfaceStatsTestFixtures.tcpState(
                enabled = false,
                isOnline = false,
                isConnecting = false,
                needsUsbPermission = true,
            ),
        )

        composeRule.onNodeWithText("DISABLED").assertIsDisplayed()
        composeRule.onNodeWithText("USB permission required").assertDoesNotExist()
    }

    @Test
    fun enabledOfflineInterfaceReportsOfflineRatherThanNothing() {
        setContent(InterfaceStatsTestFixtures.tcpState(isConnecting = false))

        composeRule.onNodeWithText("ENABLED").assertIsDisplayed()
        composeRule.onNodeWithText("OFFLINE").assertIsDisplayed()
    }

    @Test
    fun radioSettingsAreOnlyShownForRNodeInterfaces() {
        setContent(InterfaceStatsTestFixtures.tcpState())

        composeRule.onNodeWithText("Traffic Statistics").assertIsDisplayed()
        composeRule.onNodeWithText("Radio Settings").assertDoesNotExist()
    }

    private fun setContent(
        state: InterfaceStatsState,
        onNavigateBack: () -> Unit = {},
        onNavigateToEdit: (Long, String) -> Unit = { _, _ -> },
        windowHeightDp: Int? = null,
    ) {
        setContent(
            stateFlow = null,
            staticState = state,
            onNavigateBack = onNavigateBack,
            onNavigateToEdit = onNavigateToEdit,
            windowHeightDp = windowHeightDp,
        )
    }

    private fun setContent(
        stateFlow: MutableStateFlow<InterfaceStatsState>,
        onNavigateBack: () -> Unit = {},
        onNavigateToEdit: (Long, String) -> Unit = { _, _ -> },
        onToggleEnabled: () -> Unit = {},
        onRequestUsbPermission: () -> Unit = {},
        windowHeightDp: Int? = null,
    ) {
        setContent(
            stateFlow = stateFlow,
            staticState = null,
            onNavigateBack = onNavigateBack,
            onNavigateToEdit = onNavigateToEdit,
            onToggleEnabled = onToggleEnabled,
            onRequestUsbPermission = onRequestUsbPermission,
            windowHeightDp = windowHeightDp,
        )
    }

    private fun setContent(
        stateFlow: MutableStateFlow<InterfaceStatsState>?,
        staticState: InterfaceStatsState?,
        onNavigateBack: () -> Unit = {},
        onNavigateToEdit: (Long, String) -> Unit = { _, _ -> },
        onToggleEnabled: () -> Unit = {},
        onRequestUsbPermission: () -> Unit = {},
        windowHeightDp: Int? = null,
    ) {
        val screen: @Composable () -> Unit = {
            MaterialTheme {
                val collected = stateFlow?.collectAsState()?.value
                InterfaceStatsScreen(
                    onNavigateBack = onNavigateBack,
                    onNavigateToEdit = onNavigateToEdit,
                    state = collected ?: staticState ?: InterfaceStatsState(),
                    onToggleEnabled = onToggleEnabled,
                    onRequestUsbPermission = onRequestUsbPermission,
                )
            }
        }
        composeRule.setContent {
            if (windowHeightDp == null) {
                screen()
            } else {
                withWindowHeightDp(windowHeightDp, screen)
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        /** Tall enough that the stats column's last row sits inside the frame. */
        const val TALL_WINDOW_DP = 1400
    }
}
