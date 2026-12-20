package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer B (interaction contract) for [EmptyChatsState] — issue 167, `plan-harness.md` §1.
 *
 * [ChatsScreen] swaps this pane in when the conversation list is empty, so everything a caller can
 * regress is what the pane renders for a given state: the two lines of copy coming from sibling
 * string ids (swapping them compiles silently), the type style that tells them apart, the fact that
 * an empty inbox is a statement rather than a control, and the centring that keeps the message in
 * the middle of the space the Scaffold hands over. `ChatsScreenTest` walks the screen with seeded
 * conversations and only asserts this pane is *absent*, so none of it was observed.
 *
 * Mounted the way [ChatsScreen] mounts it: filling the pane rectangle, with the inset padding left
 * out because that belongs to the Scaffold, not to the pane.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EmptyChatsStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()
    private val pane = EmptyStatePaneRig(composeRule)

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val headline get() = resText(R.string.chats_empty_title)

    private val body get() = resText(R.string.chats_empty_body)

    @Test
    fun thePaneShowsItsHeadlineAndBodyExactlyOnceEachAndNothingElse() {
        mount()

        pane.assertShowsExactly(headline, body)
    }

    @Test
    fun anEmptyInboxIsNotTheLoadingPaneAndHasNothingToPressOrAnnounce() {
        mount()

        pane.assertDoesNotShow(resText(R.string.chats_loading_conversations))
        pane.assertNoSpinner()
        pane.assertNothingToInteractWith()
        pane.assertNothingAnnouncedBeyondTheCopy()
    }

    @Test
    fun theHeadlineIsSetLargerThanTheBodyLine() {
        mount()

        val headlineHeight = pane.heightOf(headline)
        val bodyHeight = pane.heightOf(body)
        assertTrue(
            "`$headline` renders $headlineHeight px tall and `$body` $bodyHeight px; the headline is the " +
                "titleMedium line and the body the bodySmall line, so a height tie or inversion means one of " +
                "the two styles — or the two string ids — changed slots",
            headlineHeight > bodyHeight,
        )
    }

    @Test
    fun theCopyIsCentredInTheRectangleTheCallerGivesIt() {
        mount()

        val bounds = pane.paneBounds()
        pane.assertCopyIsCentredIn(bounds, pane.boundsOf(headline).top, pane.boundsOf(body).bottom, headline, body)
    }

    private fun mount() {
        composeRule.mountInPane { EmptyChatsState(modifier = Modifier.fillMaxSize()) }
    }

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)
}
