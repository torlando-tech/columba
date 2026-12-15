package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.data.model.InterfaceType
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [interfaceTypeIconData]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the canonical
 * interface-type → icon+label mapping consumed by the announce cards and the
 * Interface Management screen. One composition renders every type's mapped
 * label; each case asserts the exact accessibility string the card publishes,
 * plus the `UNKNOWN → null` short-circuit the announce overlay relies on to
 * render nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceTypeIconDataTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** All mapped results, rendered in a single composition. */
    private fun labels(): Map<InterfaceType, String?> {
        val captured = mutableMapOf<InterfaceType, String?>()
        composeRule.setContent {
            MaterialTheme {
                for (type in InterfaceType.entries) {
                    val data = interfaceTypeIconData(type)
                    captured[type] = data?.contentDescription
                    Text(
                        text = "${type.name}=${data?.contentDescription ?: "<none>"}",
                    )
                }
            }
        }
        return captured
    }

    @Test
    fun autoInterfaceMapsToWifi() {
        assertEquals("WiFi", labels()[InterfaceType.AUTO])
    }

    @Test
    fun tcpClientAndServerMapToInternet() {
        val rendered = labels()
        assertEquals("Internet", rendered[InterfaceType.TCP_CLIENT])
        assertEquals("Internet", rendered[InterfaceType.TCP_SERVER])
    }

    @Test
    fun bleMapsToBluetooth() {
        assertEquals("Bluetooth", labels()[InterfaceType.BLE])
    }

    @Test
    fun rnodeMapsToLora() {
        assertEquals("LoRa/RNode", labels()[InterfaceType.RNODE])
    }

    @Test
    fun sharedInstanceMapsToSharedInstance() {
        assertEquals("Shared Instance", labels()[InterfaceType.SHARED_INSTANCE])
    }

    @Test
    fun unknownTypeShortCircuitsToNull() {
        assertNull(labels()[InterfaceType.UNKNOWN])
    }

    @Test
    fun everyMappedTypeCarriesAnIcon() {
        val rendered = labels()
        for (type in listOf(
            InterfaceType.AUTO,
            InterfaceType.TCP_CLIENT,
            InterfaceType.TCP_SERVER,
            InterfaceType.BLE,
            InterfaceType.RNODE,
            InterfaceType.SHARED_INSTANCE,
        )) {
            assertNotNull("type $type lost its icon mapping", rendered[type])
        }
    }
}
