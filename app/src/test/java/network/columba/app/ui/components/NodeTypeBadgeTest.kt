package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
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
 * Layer B (interaction contract) for [NodeTypeBadge], mounted alone rather than through the
 * `PeerCard` / `AnnounceCard` chrome it usually sits in (issue 165, `plan-harness.md` §1).
 *
 * `PeerTextGoldenTest` prints the badge as part of a whole-card text golden, so it only proves the
 * label appears somewhere in a card whose other text changes over time. What was never pinned is
 * the mapping itself: that the four protocol values stored in `announce.nodeType` each reach their
 * own word, that a value the app has never seen (a newer NomadNet build, a hand-edited row, a
 * lower-cased legacy value) falls back to the generic "Node" rather than to "Site", and that no two
 * stored types collapse onto the same word — the last of those is what keeps a mis-typed row
 * distinguishable from a correctly typed one.
 *
 * The badge's per-type tint is color-only and reaches no semantics node, so it is out of reach for
 * this layer (plan §1 Phase 3, gated). It is the `when` arm selection, not the color, that carries
 * the user-visible meaning here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NodeTypeBadgeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The stored `announce.nodeType` values the production `when` names explicitly. */
    private val mappedTypes: Map<String, Int>
        get() =
            mapOf(
                "NODE" to R.string.peer_card_node_type_site,
                "PEER" to R.string.peer_card_node_type_peer,
                "PROPAGATION_NODE" to R.string.peer_card_node_type_relay,
                "PHONE" to R.string.peer_card_node_type_phone,
            )

    private val fallbackRes = R.string.peer_card_node_type_node

    @Test
    fun everyNamedNodeType_rendersItsOwnWordAndNothingElse() {
        mappedTypes.forEach { (stored, expectedRes) ->
            mountNodeBadge(stored)

            assertEquals(
                "\"$stored\" must render exactly the badge named for it",
                listOf(resText(expectedRes)),
                renderedBadgeWords(),
            )
        }
    }

    @Test
    fun anUnrecognisedOrReCaseNodeType_fallsBackToTheGenericNodeWord() {
        val unmapped =
            listOf(
                "", // a row written before the column existed
                "node", // lower-cased: the protocol value is upper-case, the match is exact
                "PROPAGATION", // an abbreviated legacy value
                "GATEWAY", // a type this build has never seen
                "PHONE_NODE",
            )
        unmapped.forEach { stored ->
            mountNodeBadge(stored)

            assertEquals(
                "\"$stored\" is not a type this build names, so it must read as a generic node",
                listOf(resText(fallbackRes)),
                renderedBadgeWords(),
            )
        }
    }

    @Test
    fun distinctStoredTypes_neverCollapseOntoTheSameWord() {
        val words =
            (mappedTypes.keys.toList() + "GATEWAY").map { stored ->
                mountNodeBadge(stored)
                val shown = renderedBadgeWords()
                assertEquals(
                    "\"$stored\" rendered more than one badge word",
                    1,
                    shown.size,
                )
                shown.single() to stored
            }

        val collisions =
            words
                .groupBy { (word, _) -> word }
                .filterValues { it.size > 1 }
                .map { (word, pairs) -> "$word <- ${pairs.joinToString { it.second }}" }

        assertEquals(
            "two stored node types share one word, so a mis-typed row is indistinguishable from a " +
                "correctly typed one",
            emptyList<String>(),
            collisions,
        )
    }

    /**
     * Every word the badge can produce, resolved from the app's own strings so a rename in
     * `strings.xml` cannot quietly make an assertion vacuous.
     */
    private fun badgeWords(): List<String> = mappedTypes.values.map { resText(it) } + resText(fallbackRes)

    private fun renderedBadgeWords(): List<String> =
        badgeWords().filter { composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }

    private fun mountNodeBadge(nodeType: String) {
        composeRule.setContent {
            MaterialTheme {
                NodeTypeBadge(nodeType = nodeType)
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
