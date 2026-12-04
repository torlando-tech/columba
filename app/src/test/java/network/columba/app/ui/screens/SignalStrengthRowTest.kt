package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.model.SignalQuality
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [SignalStrengthRow], mounted alone rather than inside a
 * `BleConnectionInfoCard` (issue 165, `plan-harness.md` §1).
 *
 * The row has no callbacks, so its whole contract is the two ways it can lie about a link: it must
 * map each [SignalQuality] to its own word (four words, never two qualities sharing one), and it
 * must recognize the `-100` RSSI placeholder that peripheral connections report as *no reading*
 * rather than as a measurement. The second is the trap: a peripheral hands over a default quality
 * alongside `-100`, so an off-by-one in the threshold renders "Excellent — -100 dBm" for a link the
 * stack never measured, or hides the number of a real `-99` reading.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SignalStrengthRowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val qualityWords: Map<SignalQuality, Int> =
        mapOf(
            SignalQuality.EXCELLENT to R.string.ble_status_signal_excellent,
            SignalQuality.GOOD to R.string.ble_status_signal_good,
            SignalQuality.FAIR to R.string.ble_status_signal_fair,
            SignalQuality.POOR to R.string.ble_status_signal_poor,
        )

    @Test
    fun everySignalQuality_showsItsOwnWordAndNoOther() {
        qualityWords.forEach { (quality, expectedRes) ->
            mount(rssi = -60, signalQuality = quality)

            assertEquals(
                "$quality must read as its own word, not a neighbour's",
                listOf(resText(expectedRes)),
                renderedQualityWords(),
            )
        }
    }

    @Test
    fun aMeasuredLink_showsTheCaptionAndTheReadingInDecibels() {
        mount(rssi = -67, signalQuality = SignalQuality.GOOD)

        composeRule.onNodeWithText(resText(R.string.message_detail_signal_strength)).assertExists()
        composeRule.onNodeWithText("-67 dBm").assertExists()
        assertEquals(listOf(resText(R.string.ble_status_signal_good)), renderedQualityWords())
    }

    @Test
    fun aPeripheralPlaceholderRssi_reportsNoReadingInsteadOfItsDefaultQuality() {
        mount(rssi = -100, signalQuality = SignalQuality.EXCELLENT)

        assertEquals(
            "-100 is the no-RSSI placeholder for peripheral connections, so the quality word the " +
                "stack defaulted to must not be presented as a measurement",
            listOf(resText(R.string.ble_status_signal_unavailable)),
            renderedQualityWords(),
        )
        composeRule.onNode(hasText("dBm", substring = true)).assertDoesNotExist()
        composeRule.onNodeWithText("—").assertExists()
    }

    @Test
    fun theNoReadingThresholdEndsAtMinusOneHundredDecibels() {
        mount(rssi = -99, signalQuality = SignalQuality.FAIR)
        assertEquals(
            "-99 is a real reading, just above the placeholder",
            listOf(resText(R.string.ble_status_signal_fair)),
            renderedQualityWords(),
        )
        composeRule.onNodeWithText("-99 dBm").assertExists()

        listOf(-100, -101, -127).forEach { placeholder ->
            mount(rssi = placeholder, signalQuality = SignalQuality.FAIR)
            assertEquals(
                "$placeholder must be reported as no reading",
                listOf(resText(R.string.ble_status_signal_unavailable)),
                renderedQualityWords(),
            )
        }
    }

    @Test
    fun theRowOffersNoTapTarget() {
        mount(rssi = -55, signalQuality = SignalQuality.EXCELLENT)

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    /** The five words the row can paint for a quality, which is everything this test reads back. */
    private fun renderedQualityWords(): List<String> =
        (qualityWords.values.toList() + R.string.ble_status_signal_unavailable)
            .map(::resText)
            .filter { composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }

    private fun mount(
        rssi: Int,
        signalQuality: SignalQuality,
    ) {
        composeRule.setContent {
            MaterialTheme {
                SignalStrengthRow(
                    rssi = rssi,
                    signalQuality = signalQuality,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
