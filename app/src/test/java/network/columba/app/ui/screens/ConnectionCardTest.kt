package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import network.columba.app.R
import network.columba.app.data.model.BleConnectionInfo
import network.columba.app.data.model.ConnectionType
import network.columba.app.test.BleTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ConnectionCard]: Robolectric over the real production composable
 * (`BleConnectionStatusScreen.kt:444-572`), with a recorder for its single callback `onDisconnect` and the
 * existing `BleTestFixtures` factory for the `BleConnectionInfo` argument — the model is real, so its derived
 * `signalQuality` and `connectionDurationMs` (`BleConnectionInfo.kt:61-77`) are computed by production code
 * rather than stubbed.
 *
 * What is pinned beyond "the fields show up": which row a value lands in (label and value are paired by
 * geometry, so a swapped `firstSeen`/`lastSeen` argument or a value slid under the neighbouring heading
 * fails), the plural forms of the MTU row (`R.plurals.ble_status_bytes` has a real `one` arm, and "%d bytes"
 * for a single byte is invisible to a substring-only assertion), the two visibility gates (`Performance` only
 * when bytes moved, `Success Rate` only above zero), the byte scaling and the percentage truncation the card
 * prints, and the RSSI placeholder contract: a reading of -100 or below means "no reading" on peripheral
 * links, so the row must say N/A with a dash rather than "-100 dBm" and a "Poor" verdict the radio never made.
 *
 * The duration row is characterized rather than pinned to digits: the card recomputes from
 * `System.currentTimeMillis()` once a second (`:450-457`), so the assertions require the `formatDuration`
 * *shape* — minutes plus seconds for a live `connectedAt`, days plus hours when `connectedAt` is unset and the
 * model's derived duration takes over (`:460-465`) — and require that no raw epoch-millisecond number is
 * painted anywhere. Asserting the digits of a wall-clock-derived value would only make the test age into a flake.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class ConnectionCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The card's only callback. */
    private class Recorder {
        var disconnects = 0
    }

    // ========== Header and identity ==========

    /**
     * The header prints the peer name and the *full* `identityHash`, not `shortIdentityHash` (`:488-499`): a BLE
     * peer is identified to the user by the hash the rest of the app quotes, and abbreviating it here would make
     * two peers sharing a prefix indistinguishable on the one screen that lists them. The badge is the
     * connection's own type, so `BOTH` renders "Both" rather than the central/peripheral words.
     */
    @Test
    fun headerShowsThePeerNameTheFullIdentityHashAndTheConnectionsOwnTypeBadge() {
        val connection =
            BleTestFixtures.createBleConnectionInfo(
                peerName = "RNS-PeerAlpha",
                identityHash = FULL_HASH,
                connectionType = ConnectionType.BOTH,
            )

        renderCard(connection, Recorder())

        composeRule.onNodeWithText("RNS-PeerAlpha").assertIsDisplayed()
        composeRule.onNodeWithText(FULL_HASH).assertIsDisplayed()
        composeRule.onNodeWithText(FULL_HASH.take(SHORT_HASH_PREFIX)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.ble_status_type_both)).assertIsDisplayed()
    }

    // ========== Labelled detail rows ==========

    /**
     * The MAC row is the card's identity anchor: the heading, then the address verbatim — and the card's test tag
     * is built from that same address (`:471`), because the status screen's list and its disconnect tests look
     * the row up by it. Both halves are asserted together so a tag derived from a different field than the
     * printed address cannot pass.
     */
    @Test
    fun macRowCarriesTheAddressVerbatimAndTheCardTagIsBuiltFromThatSameAddress() {
        renderCard(BleTestFixtures.createBleConnectionInfo(currentMac = MAC), Recorder())

        composeRule.onNodeWithText(resText(R.string.ble_status_mac_address)).assertIsDisplayed()
        composeRule.onNodeWithText(MAC).assertIsDisplayed()
        composeRule.onNodeWithTag("connection_card_$MAC").assertIsDisplayed()
    }

    /**
     * Each detail row is a heading plus the value the card passes for it, so pairing is checked by position: the
     * text right of "MTU" is the MTU, the text right of the MAC heading is the address, and the two timestamps
     * beside "First Seen" / "Last Seen" differ from each other. The five rows sit adjacent, so a card that reused
     * `firstSeen` for both rows, or shifted one value under the next heading, still paints five plausible strings
     * while pairing them wrongly.
     */
    @Test
    fun eachDetailRowPrintsItsOwnValueBesideItsHeading() {
        val firstSeen = System.currentTimeMillis() - FIVE_MINUTES_MS
        val connection =
            BleTestFixtures.createBleConnectionInfo(
                currentMac = MAC,
                mtu = BleTestFixtures.Constants.TEST_MTU,
                firstSeen = firstSeen,
                lastSeen = firstSeen + ONE_MINUTE_MS,
            )

        renderCard(connection, Recorder())

        assertEquals(resPlural(R.plurals.ble_status_bytes, EXPECTED_MTU), valueBeside("MTU"))
        assertEquals(MAC, valueBeside(resText(R.string.ble_status_mac_address)))
        assertEquals(timestampLabel(firstSeen), valueBeside(resText(R.string.map_first_seen)))
        assertEquals(timestampLabel(firstSeen + ONE_MINUTE_MS), valueBeside(resText(R.string.announce_last_seen)))
    }

    /**
     * `R.plurals.ble_status_bytes` has a real `one` arm, so MTU 1 must read "1 byte" and MTU 512 "512 bytes".
     * Both directions are asserted, including the absence of the wrong form: a card switched to a plain
     * "%d bytes" string, or handed the wrong plural quantity, passes a substring check on "bytes" while
     * mislabeling the single-byte case.
     */
    @Test
    fun mtuRowUsesTheSingularFormForOneAndThePluralFormForMany() {
        renderCard(BleTestFixtures.createBleConnectionInfo(mtu = 1), Recorder())
        composeRule.onNodeWithText("1 byte").assertIsDisplayed()
        composeRule.onNodeWithText("1 bytes").assertDoesNotExist()

        feed(BleTestFixtures.createBleConnectionInfo(mtu = EXPECTED_MTU))
        composeRule.onNodeWithText("$EXPECTED_MTU bytes").assertIsDisplayed()
        composeRule.onNodeWithText("$EXPECTED_MTU byte").assertDoesNotExist()
    }

    // ========== Performance section gate ==========

    /**
     * The whole performance block sits behind `bytesReceived > 0 || bytesSent > 0` (`:530`): with no traffic the
     * heading, both rows and the success-rate row must be gone rather than showing a wall of zeroes, and the
     * per-address tag the status screen scrolls to must be absent with them.
     */
    @Test
    fun performanceSectionIsAbsentWhenNoBytesWereTransferred() {
        renderCard(
            BleTestFixtures.createBleConnectionInfo(currentMac = MAC, bytesSent = 0L, bytesReceived = 0L, successRate = 1.0),
            Recorder(),
        )

        composeRule.onNodeWithText(resText(R.string.iface_cfg_preset_performance)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.ble_status_data_sent)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.ble_status_data_received)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.ble_status_success_rate)).assertDoesNotExist()
        composeRule.onAllNodesWithTag("performance_section_$MAC").assertCountEquals(0)
    }

    /**
     * Both counts are scaled by the decimal thresholds in `formatBytes` (`:729-734`): 2048 → "2.05 KB",
     * 1024 → "1.02 KB", 1500000 → "1.50 MB", and anything under a thousand keeps the raw count with a " B"
     * suffix. Re-rendering inside the same test with only those two fields changed proves the strings come from
     * them rather than from a constant the fixture happens to travel with them.
     */
    @Test
    fun performanceRowsPrintBothCountsScaledThroughTheByteThresholds() {
        renderCard(
            BleTestFixtures.createBleConnectionInfo(bytesSent = BYTES_SENT_TWO_KB, bytesReceived = BYTES_RECEIVED_ONE_KB),
            Recorder(),
        )
        composeRule.onNodeWithText(resText(R.string.iface_cfg_preset_performance)).assertIsDisplayed()
        composeRule.onNodeWithText("2.05 KB").assertIsDisplayed()
        composeRule.onNodeWithText("1.02 KB").assertIsDisplayed()

        feed(
            BleTestFixtures.createBleConnectionInfo(bytesSent = BYTES_ONE_POINT_FIVE_MB, bytesReceived = BYTES_BELOW_THOUSAND),
        )
        composeRule.onNodeWithText("1.50 MB").assertIsDisplayed()
        composeRule.onNodeWithText("$BYTES_BELOW_THOUSAND B").assertIsDisplayed()
    }

    /**
     * The success-rate row is gated separately from the section (`:546`): traffic alone keeps the section
     * mounted, but a rate of zero must hide the row — "0%" and "no rate data yet" are different claims. Above
     * zero the card truncates instead of rounding, so 87.5% reads "87%" and a switch to rounding or to a
     * `%.0f` format is visible here.
     */
    @Test
    fun successRateRowNeedsAPositiveRateAndTruncatesThePercentage() {
        renderCard(
            BleTestFixtures.createBleConnectionInfo(bytesSent = BYTES_SENT_TWO_KB, bytesReceived = 0L, successRate = 0.0),
            Recorder(),
        )
        composeRule.onNodeWithText(resText(R.string.iface_cfg_preset_performance)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.ble_status_data_sent)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.ble_status_success_rate)).assertDoesNotExist()

        feed(
            BleTestFixtures.createBleConnectionInfo(
                bytesSent = BYTES_SENT_TWO_KB,
                bytesReceived = 0L,
                successRate = TRUNCATING_SUCCESS_RATE,
            ),
        )
        composeRule.onNodeWithText(resText(R.string.ble_status_success_rate)).assertIsDisplayed()
        composeRule.onNodeWithText(TRUNCATED_RATE_PERCENT).assertIsDisplayed()
    }

    // ========== Signal row ==========

    /**
     * The signal row pairs its heading with the quality word and, on the opposite edge, the reading itself
     * (`:676-681`). The quality word must be the one the model derived from *this* RSSI and the number must be
     * this reading with its sign, so a card that printed a fixed word or dropped the minus sign fails.
     */
    @Test
    fun signalRowShowsTheHeadingTheDerivedQualityWordAndTheReadingItself() {
        renderCard(BleTestFixtures.createBleConnectionInfo(rssi = BleTestFixtures.Constants.RSSI_GOOD), Recorder())

        composeRule.onNodeWithText(resText(R.string.message_detail_signal_strength)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.ble_status_signal_good)).assertIsDisplayed()
        composeRule.onNodeWithText("${BleTestFixtures.Constants.RSSI_GOOD} dBm").assertIsDisplayed()
    }

    /**
     * `BleConnectionInfo.signalQuality` buckets at `> -50 / > -70 / > -85` and the card renders whatever comes
     * back. Every band edge is rendered — `BleTestFixtures.Constants` supplies both the interior and the
     * boundary RSSIs — so turning one comparison into `>=`, or reordering the buckets, turns one of these
     * seven renders red.
     */
    @Test
    fun signalQualityWordFollowsEveryBandBoundaryOfTheModelThresholds() {
        val bands =
            listOf(
                BleTestFixtures.Constants.RSSI_EXCELLENT to R.string.ble_status_signal_excellent,
                BleTestFixtures.Constants.RSSI_EXCELLENT_BOUNDARY to R.string.ble_status_signal_good,
                BleTestFixtures.Constants.RSSI_GOOD to R.string.ble_status_signal_good,
                BleTestFixtures.Constants.RSSI_GOOD_BOUNDARY to R.string.ble_status_signal_fair,
                BleTestFixtures.Constants.RSSI_FAIR to R.string.ble_status_signal_fair,
                BleTestFixtures.Constants.RSSI_FAIR_BOUNDARY to R.string.ble_status_signal_poor,
                BleTestFixtures.Constants.RSSI_POOR to R.string.ble_status_signal_poor,
            )

        renderCard(BleTestFixtures.createBleConnectionInfo(rssi = bands.first().first), Recorder())
        for ((rssi, expectedWordRes) in bands) {
            feed(BleTestFixtures.createBleConnectionInfo(rssi = rssi))

            composeRule.onNodeWithText(resText(expectedWordRes)).assertIsDisplayed()
            composeRule.onNodeWithText("$rssi dBm").assertIsDisplayed()
        }
    }

    /**
     * An RSSI of -100 is the documented "no reading" placeholder for peripheral links (`:602-603`), so the row
     * falls back to the unavailable word and a dash instead of a quality verdict plus a number. Without that
     * guard the user is told a peripheral link has "Poor" signal — a claim the radio never made.
     */
    @Test
    fun placeholderReadingIsReportedAsUnavailableRatherThanAsPoorSignalWithANumber() {
        renderCard(BleTestFixtures.createBleConnectionInfo(rssi = PLACEHOLDER_RSSI), Recorder())

        composeRule.onNodeWithText(resText(R.string.ble_status_signal_unavailable)).assertIsDisplayed()
        composeRule.onNodeWithText(EM_DASH).assertIsDisplayed()
        composeRule.onNodeWithText("$PLACEHOLDER_RSSI dBm").assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.ble_status_signal_poor)).assertDoesNotExist()
    }

    // ========== Duration ==========

    /**
     * With `connectedAt` set the row is `formatDuration(now - connectedAt)` (`:460-465`), which for a
     * connection a minute and a half old has a minutes-plus-seconds shape. Nothing in the card may paint the raw
     * millisecond value, so every rendered string is scanned for a bare epoch number — the failure mode of an
     * extraction that drops the formatter while still "showing a duration".
     */
    @Test
    fun connectedRowFormatsTheLiveDurationInsteadOfPaintingRawMilliseconds() {
        val connection = BleTestFixtures.createBleConnectionInfo(connectedAt = System.currentTimeMillis() - CONNECTED_FOR_MS)

        renderCard(connection, Recorder())

        val durationValue = valueBeside(resText(R.string.iface_disc_connected))
        assertTrue(
            "Expected a minutes+seconds duration beside \"Connected\", got: $durationValue",
            MINUTE_DURATION_SHAPE.matches(durationValue),
        )
        assertFalse(
            "A raw millisecond value leaked into the card: ${allRenderedTexts()}",
            allRenderedTexts().any { RAW_EPOCH_MILLIS.matches(it) },
        )
    }

    /**
     * When `connectedAt` is unset the card takes `connection.connectionDurationMs`, which the model derives from
     * the epoch, so the value lands in the days+hours band (`formatDuration`'s first arm). Characterized by shape
     * because the number depends on when the test runs; what must not change is that the fallback branch runs at
     * all rather than rendering zero seconds or the raw timestamp.
     */
    @Test
    fun connectedRowFallsBackToTheDerivedDurationWhenConnectedAtIsUnset() {
        renderCard(BleTestFixtures.createBleConnectionInfo(connectedAt = 0L), Recorder())

        val durationValue = valueBeside(resText(R.string.iface_disc_connected))
        assertTrue(
            "Expected the derived-duration fallback (days+hours) beside \"Connected\", got: $durationValue",
            DAY_DURATION_SHAPE.matches(durationValue),
        )
    }

    // ========== Disconnect ==========

    /**
     * The button raises `onDisconnect` once per tap — and because the card recomposes every second from its own
     * duration ticker, "once per tap" is a property rather than a formality: a callback fired from composition,
     * or swallowed by it, shows up as a count that disagrees with the number of taps. The per-address tag the
     * status screen taps through (`:560`) is the click target here.
     */
    @Test
    fun disconnectButtonRaisesTheCallbackOncePerTapOnItsTaggedTarget() {
        val recorder = Recorder()
        renderCard(BleTestFixtures.createBleConnectionInfo(currentMac = MAC), recorder)

        composeRule.onNodeWithTag("disconnect_button_$MAC").performClick()
        assertEquals(1, recorder.disconnects)

        composeRule.onNodeWithTag("disconnect_button_$MAC").performClick()
        assertEquals(2, recorder.disconnects)
    }

    // ========== Rig ==========

    /**
     * The card's data argument, observable: the compose rule's activity accepts exactly one `setContent`, so the
     * tests that compare two fixtures (the plural arms, the byte thresholds, the rate gate, the RSSI bands) hand
     * a new `BleConnectionInfo` to the same composition instead of building a second one — which is also how the
     * status screen changes a card, as the ViewModel republishes the connection.
     */
    private val connectionState = mutableStateOf(BleTestFixtures.createBleConnectionInfo())

    private fun renderCard(
        connection: BleConnectionInfo,
        recorder: Recorder,
    ) {
        connectionState.value = connection
        composeRule.setContent {
            ColumbaTheme {
                ConnectionCard(
                    connection = connectionState.value,
                    onDisconnect = { recorder.disconnects++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun feed(connection: BleConnectionInfo) {
        connectionState.value = connection
        composeRule.waitForIdle()
    }

    /**
     * The card formats both timestamps with `SimpleDateFormat("MMM dd, HH:mm:ss", Locale.getDefault())`
     * (`BleConnectionStatusScreen.kt:724-727`). Restating the pattern here is deliberate: the assertion being
     * made is *which* formatted value sits beside *which* heading, and comparing the two rendered strings to
     * each other is satisfied by a card that swapped the two arguments.
     */
    private fun timestampLabel(millis: Long): String = SimpleDateFormat("MMM dd, HH:mm:ss", Locale.getDefault()).format(Date(millis))

    /** Every text the composition publishes, deduplicated. */
    private fun allRenderedTexts(): List<String> =
        composeRule
            .onAllNodes(SEMANTICS_HAS_TEXT, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { node -> node.config[SemanticsProperties.Text].map { text -> text.toString() } }
            .distinct()

    /**
     * The text painted on the same line as [heading] and to its right — the value half of a
     * `ConnectionDetailRow`. Rows are separated by 12dp of vertical spacing (`:479`), so matching on the
     * vertical centre with a tolerance well below that identifies the row without depending on the exact tree
     * shape an extraction happens to produce.
     */
    private fun valueBeside(heading: String): String {
        val labelNode = composeRule.onNode(hasText(heading), useUnmergedTree = true).fetchSemanticsNode()
        val tolerancePx = ROW_TOLERANCE_DP * ApplicationProvider.getApplicationContext<Application>().resources.displayMetrics.density
        val candidates =
            composeRule
                .onAllNodes(SEMANTICS_HAS_TEXT, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .filter { node ->
                    node.id != labelNode.id &&
                        abs(node.boundsInRoot.center.y - labelNode.boundsInRoot.center.y) < tolerancePx &&
                        node.boundsInRoot.left >= labelNode.boundsInRoot.left
                }
                .flatMap { node -> node.config[SemanticsProperties.Text].map { text -> text.toString() } }
        return candidates.last()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun resPlural(
        id: Int,
        quantity: Int,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources
            .getQuantityString(id, quantity, quantity)

    companion object {
        private const val MAC = "12:34:56:78:9A:BC"
        private const val FULL_HASH = "abcd1234efgh5678ijkl9012mnop3456"
        private const val SHORT_HASH_PREFIX = 8
        private const val EXPECTED_MTU = BleTestFixtures.Constants.TEST_MTU
        private const val FIVE_MINUTES_MS = 300_000L
        private const val ONE_MINUTE_MS = 60_000L
        private const val CONNECTED_FOR_MS = 90_000L
        private const val PLACEHOLDER_RSSI = -100
        private const val BYTES_SENT_TWO_KB = 2_048L
        private const val BYTES_RECEIVED_ONE_KB = 1_024L
        private const val BYTES_ONE_POINT_FIVE_MB = 1_500_000L
        private const val BYTES_BELOW_THOUSAND = 512L
        private const val TRUNCATING_SUCCESS_RATE = 0.875
        private const val TRUNCATED_RATE_PERCENT = "87%"
        private const val EM_DASH = "—"

        /** Well inside one detail row, well below the 12dp gap to the next. */
        private const val ROW_TOLERANCE_DP = 4f

        private val MINUTE_DURATION_SHAPE = Regex("""\d+m \d+s""")
        private val DAY_DURATION_SHAPE = Regex("""\d+d \d+h""")
        private val RAW_EPOCH_MILLIS = Regex("""\d{10,}""")

        private val SEMANTICS_HAS_TEXT = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    }
}
