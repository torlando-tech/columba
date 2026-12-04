package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Before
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
 * label appears somewhere inside a card whose other text changes over time. What was never pinned is
 * the mapping itself: that the four protocol values stored in `announce.nodeType` each reach their
 * own word, that a value this build has never seen (a newer NomadNet node, a hand-edited row, a
 * lower-cased legacy value) falls back to generic "Node" rather than to "Site", and that no two
 * stored types collapse onto the same word — the last of those is what keeps a mis-typed row
 * distinguishable from a correctly typed one.
 *
 * The badge's per-type tint is color-only and reaches no semantics node, so it is out of reach for
 * this layer (plan §1 Phase 3, gated); it is the `when` arm selection that carries the meaning here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NodeTypeBadgeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val nodeTypeState = mutableStateOf("PEER")

    /** The stored `announce.nodeType` values the production `when` names explicitly. */
    private val mappedTypes: Map<String, Int> =
        mapOf(
            "NODE" to R.string.peer_card_node_type_site,
            "PEER" to R.string.peer_card_node_type_peer,
            "PROPAGATION_NODE" to R.string.peer_card_node_type_relay,
            "PHONE" to R.string.peer_card_node_type_phone,
        )

    private val fallbackRes = R.string.peer_card_node_type_node

    @Before
    fun mountBadge() {
        composeRule.setContent {
            MaterialTheme {
                NodeTypeBadge(nodeType = nodeTypeState.value)
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun everyNamedNodeType_rendersItsOwnWordAndNothingElse() {
        mappedTypes.forEach { (stored, expectedRes) ->
            showNodeType(stored)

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
                "node", // lower-cased: the protocol value is upper-case and the match is exact
                "PROPAGATION", // an abbreviated legacy value
                "GATEWAY", // a type this build has never seen
                "PHONE_NODE",
            )
        unmapped.forEach { stored ->
            showNodeType(stored)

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
                showNodeType(stored)
                val shown = renderedBadgeWords()
                assertEquals("\"$stored\" rendered more than one badge word", 1, shown.size)
                stored to shown.single()
            }

        val collisions =
            words
                .groupBy { (_, word) -> word }
                .filterValues { it.size > 1 }
                .map { (word, pairs) -> "$word <- ${pairs.joinToString { it.first }}" }

        assertEquals(
            "two stored node types share one word, so a mis-typed row is indistinguishable from a " +
                "correctly typed one",
            emptyList<String>(),
            collisions,
        )
    }

    /** Every word the badge can produce, read from the app's own strings, that is on screen now. */
    private fun renderedBadgeWords(): List<String> =
        (mappedTypes.values.toList() + fallbackRes)
            .map(::resText)
            .filter { composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        /** The mounted badge's input; written instead of re-setting content, which the rule allows once. */
        val nodeTypeState = mutableStateOf("PEER")
    }
}
