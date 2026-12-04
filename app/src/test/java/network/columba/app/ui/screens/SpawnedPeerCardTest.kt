package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.TransportInterfaceInfo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [SpawnedPeerCard] (issue 174, `plan-harness.md` §1).
 *
 * This row lists a runtime-spawned transport child (an `RNodeInterface` hanging off a BLE parent, a
 * `TCPClientInterface` off a hub) in the interface list. It has no callbacks, so the contract is the
 * rendering split: the name and the online/offline word come out as text, while the type and the
 * status reason arrive as a single tinted icon with `contentDescription = null`. That split is easy to
 * lose in an extraction — the cheapest way to "improve" this row is to label it with its type or its
 * reason, which would add a line of text the list has never had and duplicate what the parent row
 * already says. So both halves are asserted: the words that must be there, and the strings that must
 * not be, on the same render.
 *
 * The online/offline tint (green vs. dimmed) is paint only, so the status is pinned through its word.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SpawnedPeerCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun anOnlineSpawnedInterface_printsItsNameBesideTheOnlineWord() {
        mount(info = spawned(isOnline = true))

        assertEquals(1, countText(NAME))
        assertEquals(1, countText(resText(R.string.iface_online)))
        assertEquals(
            "the two status words are mutually exclusive — a row showing both is rendering two " +
                "statuses at once",
            0,
            countText(resText(R.string.iface_offline)),
        )
    }

    @Test
    fun anOfflineSpawnedInterface_printsTheOfflineWordAndNotTheOnlineOne() {
        mount(info = spawned(isOnline = false))

        assertEquals(1, countText(resText(R.string.iface_offline)))
        assertEquals(0, countText(resText(R.string.iface_online)))
        assertEquals(1, countText(NAME))
    }

    @Test
    fun theInterfaceTypeAndItsStatusReasonReachTheCardAsAnIconOnly() {
        mount(info = spawned(isOnline = true, type = "TCPClientInterface", statusReason = "handshake pending"))

        assertEquals(
            "the type and the reason are carried by the icon's tint; printing either as text would " +
                "duplicate the parent row's label",
            0,
            countText("TCPClientInterface") + countText("handshake pending"),
        )
        assertEquals("the row still identifies itself", 1, countText(NAME))
        assertEquals(1, countText(resText(R.string.iface_online)))
    }

    @Test
    fun anInterfaceTypeThisBuildDoesNotKnow_stillRendersTheRowWithItsStatus() {
        mount(info = spawned(isOnline = false, type = "SomeFutureInterface"))

        assertEquals(
            "an unparseable type falls back to the default icon; the row's own text must survive it",
            1,
            countText(NAME),
        )
        assertEquals(1, countText(resText(R.string.iface_offline)))
        assertEquals(0, countText("SomeFutureInterface"))
    }

    @Test
    fun theSpawnedRowCarriesNoControlsOfItsOwn() {
        mount(info = spawned(isOnline = true))

        assertEquals(
            "spawned children are informational — enabling, configuring and deleting them belongs to " +
                "the parent row, whose controls must not leak onto the child",
            0,
            composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size,
        )
    }

    private fun spawned(
        isOnline: Boolean,
        type: String = "RNodeInterface",
        statusReason: String? = null,
    ): TransportInterfaceInfo =
        TransportInterfaceInfo(
            name = NAME,
            type = type,
            isOnline = isOnline,
            canSend = isOnline,
            parentName = "ble-parent",
            rxBytes = 1_024L,
            txBytes = 2_048L,
            statusReason = statusReason,
        )

    private fun mount(info: TransportInterfaceInfo) {
        composeRule.setContent {
            MaterialTheme {
                SpawnedPeerCard(info = info)
            }
        }
        composeRule.waitForIdle()
    }

    private fun countText(value: String): Int = composeRule.onAllNodesWithText(value).fetchSemanticsNodes().size

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        const val NAME = "RNode on /dev/ttyACM0"
    }
}
