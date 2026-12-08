package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.TransportInterfaceInfo
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [SharedInstanceHostCard] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 171).
 *
 * The card has no callbacks — it is the state→UI half of the contract, and the state it renders comes
 * straight from the spawned runtime interface rather than a DB row ([InterfaceCard] is not used for it).
 * The pins are the ones a user reads as fact: the status line follows `isOnline` and never shows both
 * labels, the connected-app count takes the plural form matching the count it was given (0 and 3 are
 * `other`, 1 is `one`, and passing the count as the quantity argument is what selects between them), and
 * the accessibility label is the card's own `Shared Instance host` string — independent of whether the
 * interface-type icon resolved, since an unrecognized runtime type string must fall back to a generic icon
 * and still be announced correctly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SharedInstanceHostCardTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun host(
        name: String = "Shared Instance (host)",
        type: String = "Shared Instance (host)",
        isOnline: Boolean = true,
    ) = TransportInterfaceInfo(
        name = name,
        type = type,
        isOnline = isOnline,
        canSend = true,
        parentName = null,
    )

    @Test
    fun sharedInstanceHostCard_onlineHost_showsOnlineAndNotOffline() {
        composeRule.setContent { SharedInstanceHostCard(host = host(isOnline = true), clientCount = 1) }

        composeRule.onNodeWithText("Shared Instance (host)").assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.iface_online)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.iface_offline)).assertDoesNotExist()
    }

    @Test
    fun sharedInstanceHostCard_offlineHost_showsOfflineAndNotOnline() {
        composeRule.setContent { SharedInstanceHostCard(host = host(isOnline = false), clientCount = 0) }

        composeRule.onNodeWithText(res(R.string.iface_offline)).assertIsDisplayed()
        composeRule.onNodeWithText(res(R.string.iface_online)).assertDoesNotExist()
    }

    @Test
    fun sharedInstanceHostCard_oneConnectedApp_usesTheSingularForm() {
        composeRule.setContent { SharedInstanceHostCard(host = host(), clientCount = 1) }

        composeRule
            .onNodeWithText(
                context.resources.getQuantityString(R.plurals.iface_apps_connected, 1, 1),
            ).assertIsDisplayed()
    }

    @Test
    fun sharedInstanceHostCard_zeroAndManyApps_useThePluralForm() {
        // Two cards in one composition, with distinct names, so each count is asserted in the same frame.
        composeRule.setContent {
            Column {
                SharedInstanceHostCard(host = host(name = "Host zero", isOnline = false), clientCount = 0)
                SharedInstanceHostCard(host = host(name = "Host many", isOnline = true), clientCount = 3)
            }
        }

        composeRule
            .onNodeWithText(context.resources.getQuantityString(R.plurals.iface_apps_connected, 0, 0))
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(context.resources.getQuantityString(R.plurals.iface_apps_connected, 3, 3))
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(context.resources.getQuantityString(R.plurals.iface_apps_connected, 1, 1))
            .assertDoesNotExist()
    }

    @Test
    fun sharedInstanceHostCard_labelsItsIconOnceWithTheHostString() {
        composeRule.setContent { SharedInstanceHostCard(host = host(), clientCount = 2) }

        val label = res(R.string.iface_shared_instance_host)
        composeRule.onNodeWithText(label).assertDoesNotExist()
        composeRule.onAllNodesWithContentDescription(label).assertCountEquals(1)
        composeRule.onNodeWithContentDescription(label).assertIsDisplayed()
    }

    @Test
    fun sharedInstanceHostCard_unrecognizedInterfaceType_stillAnnouncesTheHostLabel() {
        // `interfaceTypeIconData` returns null for UNKNOWN, so the card falls back to a generic icon; the
        // announced label must not depend on that lookup.
        composeRule.setContent {
            SharedInstanceHostCard(host = host(name = "Reticulum", type = "FutureInterface[x]"), clientCount = 1)
        }

        composeRule
            .onNodeWithText(res(R.string.iface_shared_instance_host))
            .assertDoesNotExist()
        composeRule.onAllNodesWithContentDescription(res(R.string.iface_shared_instance_host)).assertCountEquals(1)
        composeRule.onNodeWithText("Reticulum").assertIsDisplayed()
    }

    private fun res(id: Int): String = context.getString(id)
}
