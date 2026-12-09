package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [OtherBadge], mounted alone (issue 165, `plan-harness.md` §1).
 *
 * `AnnounceCard` swaps in this badge for any announce whose aspect is not one of the five it
 * understands, so the badge is what the user sees for traffic the app half-knows about. Two things
 * matter and neither was pinned: that it renders the stream filter's "Other" word (the badge has to
 * match the filter chip a user would tap to narrow to these rows), and that its vocabulary stays
 * disjoint from [NodeTypeBadge]'s — if "Other" ever aliased onto a node-type word, an unsupported
 * aspect would claim to be a Relay or a Phone with nothing on screen to say so.
 *
 * It is also a pure label: it takes no callback and must not swallow the peer card's tap, which is
 * asserted rather than assumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OtherBadgeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun theBadgeRendersTheStreamFiltersOtherWordAndNothingElse() {
        mountOtherBadge()

        assertEquals(
            "the badge must read exactly like the filter chip that narrows to these announces",
            listOf(resText(R.string.discovered_filter_other)),
            renderedWords(),
        )
    }

    @Test
    fun theOtherBadgeSharesNoWordWithAnyNodeTypeBadge() {
        mountOtherBadge()

        val nodeTypeWords =
            listOf(
                R.string.peer_card_node_type_site,
                R.string.peer_card_node_type_peer,
                R.string.peer_card_node_type_relay,
                R.string.peer_card_node_type_phone,
                R.string.peer_card_node_type_node,
            ).map(::resText)

        val claimed = nodeTypeWords.filter { composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }

        assertEquals(
            "an unsupported aspect must not be presented as a known node type",
            emptyList<String>(),
            claimed,
        )
    }

    @Test
    fun theBadgeTakesNoClickSoThePeerCardKeepsItsTap() {
        mountOtherBadge()

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    private fun renderedWords(): List<String> =
        (
            listOf(R.string.discovered_filter_other) +
                listOf(
                    R.string.peer_card_node_type_site,
                    R.string.peer_card_node_type_peer,
                    R.string.peer_card_node_type_relay,
                    R.string.peer_card_node_type_phone,
                    R.string.peer_card_node_type_node,
                )
        ).map(::resText)
            .filter { composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }

    private fun mountOtherBadge() {
        composeRule.setContent {
            MaterialTheme {
                OtherBadge()
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
