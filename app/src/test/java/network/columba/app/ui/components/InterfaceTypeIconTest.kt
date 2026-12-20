package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import kotlin.math.abs
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [InterfaceTypeIcon] — `PeerCard.kt:361`, issue 175.
 *
 * The icon is how an announce card says *which transport* a peer was heard on, and its whole logic lives
 * in a string it did not produce: the value arrives from a database column or straight from RNS, so one
 * transport reaches it as the canonical storage token (`"TCP_CLIENT"`), as the pre-rename value older
 * rows still carry (`"ANDROID_BLE"`), or as raw runtime output (`"AutoInterfacePeer[wlan0/fe80::…]"`).
 * [InterfaceType.fromName] classifies, `interfaceTypeIconData` supplies icon plus label, and the source
 * comment records two real failure modes, neither visible to a test that renders one input: `valueOf`
 * used to throw on every non-exact value so the icon silently never appeared, and anything
 * unrecognizable must fall through to *no* node rather than a wrong one — a WiFi mark on a LoRa announce
 * is worse than no mark.
 *
 * So the mapping is pinned for every transport across all three input shapes, the fall-through is pinned
 * by counting labeled nodes rather than by looking for one specific label, and the 18dp square is pinned
 * because the card row sizes around it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceTypeIconTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val interfaceType = mutableStateOf<String?>(null)

    @Before
    fun mountIcon() {
        composeRule.setContent {
            MaterialTheme {
                Box { InterfaceTypeIcon(interfaceType = interfaceType.value) }
            }
        }
    }

    @Test
    fun everyTransportCarriesItsOwnAccessibilityLabel() {
        CANONICAL.forEach { (stored, labelRes) ->
            setType(stored)
            composeRule.onAllNodesWithContentDescription(resText(labelRes), substring = false).assertCountEquals(1)
        }
    }

    /**
     * Rows written before the storage rename still classify, which is what let the rename ship without a
     * migration: the legacy token must land on the same label as its canonical successor.
     */
    @Test
    fun legacyStoredValuesStillLandOnTheirTransport() {
        LEGACY.forEach { (stored, labelRes) ->
            setType(stored)
            composeRule.onAllNodesWithContentDescription(resText(labelRes), substring = false).assertCountEquals(1)
        }
    }

    /** Raw `Interface.toString()` output, brackets and addresses and all, is the third shape of the input. */
    @Test
    fun rawRuntimeInterfaceStringsStillLandOnTheirTransport() {
        RAW_RUNTIME.forEach { (stored, labelRes) ->
            setType(stored)
            composeRule.onAllNodesWithContentDescription(resText(labelRes), substring = false).assertCountEquals(1)
        }
    }

    /**
     * The graceful half: null, blank, RNS's own `"None"` and anything unclassifiable draw nothing. Pinned
     * by counting every content-described node, so an icon that appears with the *wrong* label fails
     * here as well as one that appears at all.
     */
    @Test
    fun unclassifiableTypesDrawNoIconAtAll() {
        UNCLASSIFIABLE.forEach { raw ->
            setType(raw)
            val described = SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)
            composeRule.onAllNodes(described).assertCountEquals(0)
        }
    }

    @Test
    fun theIconIsAnEighteenDpSquare() {
        setType("AUTO")

        val bounds =
            composeRule
                .onNodeWithContentDescription(resText(R.string.peer_card_iface_wifi), substring = false)
                .fetchSemanticsNode()
                .boundsInRoot
        val density = ApplicationProvider.getApplicationContext<Application>().resources.displayMetrics.density
        val widthDp = bounds.width / density
        val heightDp = bounds.height / density
        assertTrue(
            "the icon box is $widthDp x $heightDp dp, not the ${ICON_EDGE_DP}dp square the card row sizes around",
            abs(widthDp - ICON_EDGE_DP) <= SIZE_TOLERANCE_DP && abs(heightDp - ICON_EDGE_DP) <= SIZE_TOLERANCE_DP,
        )
    }

    private fun setType(raw: String?) {
        composeRule.runOnIdle { interfaceType.value = raw }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val ICON_EDGE_DP = 18f
        const val SIZE_TOLERANCE_DP = 0.5f

        val CANONICAL =
            listOf(
                "AUTO" to R.string.peer_card_iface_wifi,
                "TCP_CLIENT" to R.string.peer_card_iface_internet,
                "TCP_SERVER" to R.string.peer_card_iface_internet,
                "BLE" to R.string.rnode_wizard_conn_bt,
                "RNODE" to R.string.peer_card_iface_lora_rnode,
                "SHARED_INSTANCE" to R.string.peer_card_iface_shared_instance,
            )

        val LEGACY =
            listOf(
                "AUTO_INTERFACE" to R.string.peer_card_iface_wifi,
                "ANDROID_BLE" to R.string.rnode_wizard_conn_bt,
            )

        val RAW_RUNTIME =
            listOf(
                "AutoInterfacePeer[wlan0/fe80::1]" to R.string.peer_card_iface_wifi,
                "TCPServerInterface[0.0.0.0:4242]" to R.string.peer_card_iface_internet,
                "RNodeInterface[My Radio]" to R.string.peer_card_iface_lora_rnode,
                "AndroidBLE" to R.string.rnode_wizard_conn_bt,
                "Shared Instance (host)" to R.string.peer_card_iface_shared_instance,
            )

        val UNCLASSIFIABLE = listOf(null, "", "   ", "None", "wlan0", "SerialPort[/dev/ttyUSB0]")
    }
}
