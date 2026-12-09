package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.model.ConnectionType
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ConnectionTypeBadge]: Robolectric over the real production composable
 * (`BleConnectionStatusScreen.kt:574-595`). The badge has no callbacks, so its entire contract is the
 * `type → resource` mapping in the `when` at `:576-581` plus the fact that it renders that label alone.
 *
 * The mapping is worth its own file because the three strings come from two different sections of
 * `strings.xml`: `BOTH` is BLE-status vocabulary (`ble_status_type_both`), while the two single-role cases
 * deliberately reuse the identity screen's counter words (`identity_central`, `identity_peripheral`) — the
 * coupling that makes `BleConnectionStatusScreenTest` expect "Central" twice on one screen. Reading the expected
 * words from the resources rather than retyping them keeps that coupling visible: repointing an arm at another
 * resource moves the expectation and the assertion together, while repointing it at a *copy* of the same word in
 * a new resource would leave the screen-level duplicate-text expectation stale, which is exactly the drift this
 * ratchet is meant to catch.
 *
 * Two structural properties are pinned because they are the ones a `:ui` extraction can silently change: the
 * badge publishes exactly one text node (a second label, or an appended count, would double the screen's
 * duplicate-text expectations), and it publishes no click action — it is a status chip inside `ConnectionCard`,
 * whose own tap target is the disconnect button, so making the badge interactive would steal taps from it.
 *
 * The rig composes once per test and drives the type through a `MutableState`, because the compose rule's
 * activity accepts exactly one `setContent`: recomposition is also how the badge actually changes in the app, as
 * the ViewModel's connection list swaps roles.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class ConnectionTypeBadgeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The badge's single input, observable so one composition can visit all three `when` arms. */
    private val typeState = mutableStateOf(ConnectionType.BOTH)

    /**
     * Every arm of the `when` renders its own label and none of the other two. Asserted exhaustively rather than
     * per type so that two arms pointing at the same resource, or an arm falling through to a default, shows up
     * as a missing needle instead of a passing test.
     */
    @Test
    fun everyConnectionTypeRendersItsOwnLabelAndNoneOfTheOtherTypesLabels() {
        val arms =
            listOf(
                ConnectionType.BOTH to R.string.ble_status_type_both,
                ConnectionType.CENTRAL to R.string.identity_central,
                ConnectionType.PERIPHERAL to R.string.identity_peripheral,
            )

        renderBadge()
        for ((type, expectedRes) in arms) {
            show(type)

            composeRule.onNodeWithText(resText(expectedRes)).assertIsDisplayed()
            for ((otherType, otherRes) in arms) {
                if (otherType != type) {
                    composeRule.onNodeWithText(resText(otherRes)).assertDoesNotExist()
                }
            }
        }
    }

    /**
     * The badge is a single label: `Surface { Text(...) }` publishes one text node per type, so a variant that
     * grew a second line (an icon's content description, a count, an "active" word) is caught here rather than
     * by whichever screen test happens to count occurrences of the word.
     */
    @Test
    fun badgePublishesExactlyOneTextForEveryConnectionType() {
        renderBadge()
        for (type in ConnectionType.entries) {
            show(type)

            composeRule.onAllNodes(SEMANTICS_HAS_TEXT).assertCountEquals(1)
        }
    }

    /**
     * The label is the resource's text in full, not an abbreviation or a case-folded variant, and the three
     * words are mutually distinct — the pair `Central`/`Peripheral` shares no prefix, and `Both` is not a
     * substring of either, so the mapping is checked as a set of finished strings.
     */
    @Test
    fun theThreeTypeLabelsAreDistinctFinishedStrings() {
        renderBadge()
        val rendered =
            ConnectionType.entries
                .sortedBy { it.name }
                .map { type ->
                    show(type)
                    composeRule
                        .onAllNodes(SEMANTICS_HAS_TEXT)
                        .fetchSemanticsNodes()
                        .flatMap { node -> node.config[SemanticsProperties.Text].map { text -> text.toString() } }
                        .single()
                }

        val expected =
            listOf(
                resText(R.string.ble_status_type_both),
                resText(R.string.identity_central),
                resText(R.string.identity_peripheral),
            ).sorted()

        assertEquals(expected, rendered)
        assertEquals(3, rendered.toSet().size)
    }

    /**
     * The badge must not be a tap target: inside `ConnectionCard` the only action is disconnect, and a badge made
     * `clickable` (or wrapped in a `Surface(onClick = …)`, which the Material 3 overload makes easy to add by
     * accident) would swallow taps intended for the button underneath it.
     */
    @Test
    fun badgeCarriesNoClickActionSoItCannotStealTheCardsDisconnectTap() {
        renderBadge()

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    // ========== Rig ==========

    private fun renderBadge() {
        composeRule.setContent {
            ColumbaTheme {
                ConnectionTypeBadge(type = typeState.value)
            }
        }
        composeRule.waitForIdle()
    }

    private fun show(type: ConnectionType) {
        typeState.value = type
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    companion object {
        private val SEMANTICS_HAS_TEXT = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    }
}
