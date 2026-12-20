package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [SummaryCard]: Robolectric over the real production composable
 * (`BleConnectionStatusScreen.kt:374-414`). The card receives three ints and reads nothing else - no
 * viewmodel, no singleton - so the contract is exactly: each counter reaches the tree as its own decimal
 * string, under its own label, in the order total / central / peripheral.
 *
 * That order is the load-bearing part, and it is what a "the card renders" test cannot see. The three
 * items are positional `SummaryItem` calls (`:397-411`): the labels are resources, the values are bare
 * `toString()`s, and nothing names which slot is which. Handing `centralConnections` to the peripheral
 * item - or the screen's own `state.centralConnections`/`state.peripheralConnections` to the wrong
 * keyword argument at `:297-299` - leaves a card with three labels and three numbers, so every needle
 * a presence test looks for is still on screen while the user is reading the wrong counts. The geometry
 * test therefore pins both halves of the pairing: each number sits entirely above its own label, and the
 * three number columns run left-to-right in the argument order.
 *
 * Zero is pinned on its own because it is the state the BLE status list is opened in, before the first
 * scan result reaches `BleConnectionsUiState.Connected`: three `0`s say "no connections", and a card that
 * collapses them (a `takeIf { it > 0 }` added for tidiness) says nothing at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class SummaryCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Live arguments for the recomposition test; every other test renders constants. */
    private val liveTotal = mutableIntStateOf(6)

    private val liveCentral = mutableIntStateOf(4)

    private val livePeripheral = mutableIntStateOf(2)

    // ========== State in, UI out ==========

    /**
     * Each counter is shown verbatim as a decimal string. Distinct values are used on purpose: with `1, 1, 1`
     * a card that printed one counter three times would pass.
     */
    @Test
    fun everyCounterReachesTheTreeAsItsOwnDecimalString() {
        render(9, 4, 2)

        composeRule.onNodeWithText("9").assertIsDisplayed()
        composeRule.onNodeWithText("4").assertIsDisplayed()
        composeRule.onNodeWithText("2").assertIsDisplayed()
    }

    /**
     * Three labels, three values, and nothing duplicated: each needle matches exactly one node, so a value
     * that was also painted into a second slot, or a label repeated across items, goes red here rather than
     * reading as a plausible card.
     */
    @Test
    fun eachLabelAndEachValueIsShownExactlyOnce() {
        render(9, 4, 2)

        composeRule.onAllNodesWithText("9").assertCountEquals(1)
        composeRule.onAllNodesWithText("4").assertCountEquals(1)
        composeRule.onAllNodesWithText("2").assertCountEquals(1)
        composeRule.onAllNodesWithText(totalLabel).assertCountEquals(1)
        composeRule.onAllNodesWithText(centralLabel).assertCountEquals(1)
        composeRule.onAllNodesWithText(peripheralLabel).assertCountEquals(1)
    }

    /**
     * The empty state, not a blank card: three zeroes. This is the card the BLE status screen draws from the
     * moment it has a `Connected` state and no peers yet.
     */
    @Test
    fun threeZeroCountersRenderThreeZeroesNotAnEmptyCard() {
        render(0, 0, 0)

        composeRule.onAllNodesWithText("0").assertCountEquals(3)
    }

    // ========== Which value belongs to which label ==========

    /**
     * Pairing, in the two ways a layout can be read back: within an item the number is entirely above its
     * label (the `SummaryItem` column is icon/value/label), and across the card the three number columns run
     * in the argument order `total`, `central`, `peripheral` (the `Row` is `SpaceEvenly`).
     *
     * Swapping the two connection-kind arguments at `:297-299` moves the `4` into the rightmost column, which
     * breaks the ordering here even though every value and every label is still present.
     */
    @Test
    fun eachNumberSitsAboveItsOwnLabelAndTheColumnsRunTotalCentralPeripheral() {
        render(9, 4, 2)

        val total = boundsOf("9")
        val central = boundsOf("4")
        val peripheral = boundsOf("2")

        assertTrue(
            "expected the numbers left-to-right as total(9) < central(4) < peripheral(2), " +
                "got ${total.center.x}, ${central.center.x}, ${peripheral.center.x}",
            total.center.x < central.center.x && central.center.x < peripheral.center.x,
        )
        assertTrue(
            "expected total(9) below total-label(${boundsOf(totalLabel).center.x}), " +
                "central(4) below central-label(${boundsOf(centralLabel).center.x}), " +
                "peripheral(2) below peripheral-label(${boundsOf(peripheralLabel).center.x})",
            total.center.x < boundsOf(centralLabel).center.x &&
                central.center.x < boundsOf(peripheralLabel).center.x,
        )
        assertTrue(
            "each number must sit entirely above its label",
            total.bottom <= boundsOf(totalLabel).top &&
                central.bottom <= boundsOf(centralLabel).top &&
                peripheral.bottom <= boundsOf(peripheralLabel).top,
        )
    }

    // ========== Recomposition ==========

    /**
     * The card is the header item of the BLE status `LazyColumn` (`:294-301`) and is rebuilt from the live
     * UI state every time a peer connects or drops. One counter changing must replace exactly that number:
     * a card that kept its first render's values in `remember` would freeze the header while the connection
     * list below it moved.
     */
    @Test
    fun changingOneCounterReplacesOnlyThatNumberInsideOneComposition() {
        liveTotal.intValue = 6
        liveCentral.intValue = 4
        livePeripheral.intValue = 2
        composeRule.setContent {
            MaterialTheme {
                SummaryCard(
                    totalConnections = liveTotal.intValue,
                    centralConnections = liveCentral.intValue,
                    peripheralConnections = livePeripheral.intValue,
                )
            }
        }
        composeRule.waitForIdle()

        liveCentral.intValue = 5

        composeRule.onNodeWithText("5").assertIsDisplayed()
        composeRule.onAllNodesWithText("4").assertCountEquals(0)
        composeRule.onNodeWithText("6").assertIsDisplayed()
        composeRule.onNodeWithText("2").assertIsDisplayed()
    }

    // ========== Rig ==========

    private fun render(
        total: Int,
        central: Int,
        peripheral: Int,
    ) {
        composeRule.setContent {
            MaterialTheme {
                SummaryCard(
                    totalConnections = total,
                    centralConnections = central,
                    peripheralConnections = peripheral,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun boundsOf(text: String): Rect =
        composeRule
            .onNodeWithText(text)
            .fetchSemanticsNode("expected exactly one node showing \"$text\"")
            .boundsInRoot

    private val totalLabel: String get() = context.getString(R.string.identity_total)

    private val centralLabel: String get() = context.getString(R.string.identity_central)

    private val peripheralLabel: String get() = context.getString(R.string.identity_peripheral)
}
