package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer B (interaction contract) for [EmptyMessagesState] — issue 167, `plan-harness.md` §1.
 *
 * This pane fills the message list area of [MessagingScreen] before the first message of a
 * conversation exists. It sits directly above the composer, so the property that matters most here
 * is a negative one: the pane is an explanation, not a second send affordance — no click action, no
 * text input, and a decorative send icon that must not be announced by a screen reader next to the
 * copy that already says it. Nothing in the suite rendered it before.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EmptyMessagesStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()
    private val pane = EmptyStatePaneRig(composeRule)

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private val headline get() = resText(R.string.messaging_no_messages_yet)

    private val body get() = resText(R.string.messaging_start_conversation)

    @Test
    fun thePaneShowsItsHeadlineAndBodyExactlyOnceEachAndNothingElse() {
        mount()

        pane.assertShowsExactly(headline, body)
    }

    @Test
    fun thePaneIsAnExplanationNotASendAffordance() {
        mount()

        pane.assertNothingToInteractWith()
        pane.assertNoSpinner()
        pane.assertNothingAnnouncedBeyondTheCopy()
    }

    @Test
    fun theHeadlineIsSetLargerThanTheBodyAndSitsAboveIt() {
        mount()

        val headlineBounds = pane.boundsOf(headline)
        val bodyBounds = pane.boundsOf(body)
        assertTrue(
            "the body must start below the headline, got headline=$headlineBounds body=$bodyBounds",
            bodyBounds.top >= headlineBounds.bottom,
        )
        // Both lines render on one row in a 320 dp-wide pane (measured: body 267 px wide), so their
        // heights are pure typography: titleMedium 24 px over bodyMedium 20 px.
        assertTrue(
            "`$headline` renders ${headlineBounds.height} px and `$body` ${bodyBounds.height} px: the headline is " +
                "the titleMedium line and the body the smaller bodyMedium line, so a tie or inversion means a " +
                "style changed slots",
            headlineBounds.height > bodyBounds.height,
        )
    }

    @Test
    fun theViewCentresItsCopyInTheWindowWithoutBeingToldTo() {
        mount()

        val bounds = pane.paneBounds()
        pane.assertCopyIsCentredIn(bounds, pane.boundsOf(headline).top, pane.boundsOf(body).bottom, headline, body)
    }

    private fun mount() {
        composeRule.mountInPane { EmptyMessagesState() }
    }
}
