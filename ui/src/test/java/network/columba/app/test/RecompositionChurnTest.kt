package network.columba.app.test

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import network.columba.app.data.repository.Conversation
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Demonstrates and pins the recomposition-churn mechanism [RecompositionChurn]
 * provides, with a test-only scratch composable rather than any production
 * screen: a deliberately unstable effect key (a fresh object per recomposition)
 * whose cleanup counter must move when churn forces a recomposition, and must
 * not move for a stable key. This validates the churn trigger itself — churn
 * genuinely re-enters composable bodies and re-runs keyed effects — without
 * depending on the #1568 bug class being present in production code.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RecompositionChurnTest {

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private lateinit var churn: RecompositionChurn

    @Before
    fun setup() {
        churn = RecompositionChurn()
    }

    @Test
    fun churn_exposesUnstableEffectKeyCleanupRerun() {
        val cleanupRuns = mutableIntStateOf(0)
        composeRule.setContent {
            UnstableEffectScratch(churn = churn, cleanupRuns = cleanupRuns)
        }
        composeRule.waitForIdle()
        assertEquals(0, cleanupRuns.intValue)

        // One ordinary recomposition: the scratch's effect keys on an object
        // rebuilt every composition, so churn must expose its cleanup re-run.
        composeRule.churn(churn)
        assertEquals(1, cleanupRuns.intValue)

        composeRule.churn(churn)
        assertEquals(2, cleanupRuns.intValue)
    }

    @Test
    fun churn_isObservationallySilentForStableEffectKeys() {
        val cleanupRuns = mutableIntStateOf(0)
        composeRule.setContent {
            StableEffectScratch(churn = churn, cleanupRuns = cleanupRuns)
        }
        composeRule.waitForIdle()

        // The transparency half of the contract: with stable keys, recomposition
        // must not re-run (or dispose) the effect at all.
        composeRule.churn(churn)
        composeRule.churn(churn)
        assertEquals(0, cleanupRuns.intValue)
    }

    @Test
    fun fixtureChurn_recomposesScreenWithoutChangingWhatItShows() {
        val fixture =
            ChatsScreenFixture(conversations = listOf(TestFactories.createConversation(displayName = "Alice")))
        composeRule.setContent { fixture.Render() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Alice").assertIsDisplayed()

        // Churn between interactions: the screen must render identically.
        fixture.churn(composeRule)
        composeRule.onNodeWithText("Alice").assertIsDisplayed()

        // And the opt-out really suppresses the bump for tests asserting
        // intermediate states churn itself would disturb — on the fixture's
        // own churn object, which is what fixture.churn() consults.
        fixture.churn.withoutChurn {
            fixture.churn(composeRule)
        }
        assertEquals(1, fixture.churn.tick)
        assertEquals(2, fixture.renderRuns) // initial composition + the one churn

        // And it resumes once the block exits.
        fixture.churn(composeRule)
        assertEquals(2, fixture.churn.tick)
        assertEquals(3, fixture.renderRuns)
    }

    @Test
    fun fixtureChurn_exposesUnstableEffectKeyInContactsScreenFixture() {
        val fixture = ContactsScreenFixture()
        composeRule.setContent { fixture.Render() }
        composeRule.waitForIdle()
        assertEquals(1, fixture.renderRuns)

        // The fixture's own churn helper: one call, bump + settle — and the
        // Render body provably re-ran (the copy()-of-unstable-state parameter
        // guarantees the screen's body re-entered with it).
        fixture.churn(composeRule)
        assertEquals(1, fixture.churn.tick)
        assertEquals(2, fixture.renderRuns)
    }
}

/**
 * Test-only scratch composable whose effect keys on an object rebuilt every
 * recomposition — the unstable-key shape that made #1568's effects re-run
 * their cleanup on ordinary state changes. [churn] is read in composition so
 * a churn bump recomposes this body, exactly as the fixtures' `Render` reads it.
 */
@Composable
private fun UnstableEffectScratch(
    churn: RecompositionChurn,
    cleanupRuns: androidx.compose.runtime.MutableIntState,
) {
    @Suppress("UNUSED_EXPRESSION")
    churn.tick
    // Deliberately unstable: a new instance per composition, like an actions
    // object rebuilt from state during every recomposition.
    val actions = Any()
    DisposableEffect(actions) {
        onDispose { cleanupRuns.intValue++ }
    }
    Text("unstable-scratch")
}

/**
 * The stable-key control: same effect shape, but the key is remembered, so no
 * amount of recomposition may re-run its cleanup.
 */
@Composable
private fun StableEffectScratch(
    churn: RecompositionChurn,
    cleanupRuns: androidx.compose.runtime.MutableIntState,
) {
    @Suppress("UNUSED_EXPRESSION")
    churn.tick
    val actions = remember { Any() }
    DisposableEffect(actions) {
        onDispose { cleanupRuns.intValue++ }
    }
    Text("stable-scratch")
}
