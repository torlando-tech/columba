package network.columba.app.ui.screens

import androidx.test.core.app.ApplicationProvider
import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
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
 * Layer B (interaction contract) for [EmptyAnnounceState] — issue 167, `plan-harness.md` §1.
 *
 * [AnnounceStreamScreen] shows this pane when the stream holds no announces, and shows the sibling
 * loading pane while the network is still being read. Both are `Column(icon, headline, line)` with
 * nothing but a `Modifier`, so the only thing a caller can regress is which copy and which type
 * style lands in which slot: the two string ids here (`announce_empty_title`, `announce_listening`)
 * are siblings too, and swapping them — or falling back to the loading pane's copy — compiles and
 * reads plausibly. `AnnounceStreamScreenTest` only checks that the two texts appear, which stays
 * true for all three of those mistakes.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EmptyAnnounceStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()
    private val pane = EmptyStatePaneRig(composeRule)

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<android.app.Application>().getString(id)

    private val headline get() = resText(R.string.announce_empty_title)

    private val listeningLine get() = resText(R.string.announce_listening)

    @Test
    fun thePaneShowsItsHeadlineAndListeningLineExactlyOnceEachAndNothingElse() {
        mount()

        pane.assertShowsExactly(headline, listeningLine)
    }

    @Test
    fun anEmptyStreamIsNotTheLoadingPaneAndHasNothingToPressOrAnnounce() {
        mount()

        pane.assertDoesNotShow(resText(R.string.announce_loading_network))
        pane.assertNoSpinner()
        pane.assertNothingToInteractWith()
        pane.assertNothingAnnouncedBeyondTheCopy()
    }

    @Test
    fun theHeadlineIsSetLargerThanTheListeningLine() {
        mount()

        val headlineHeight = pane.heightOf(headline)
        val listeningHeight = pane.heightOf(listeningLine)
        assertTrue(
            "`$headline` renders $headlineHeight px tall and `$listeningLine` $listeningHeight px; the headline " +
                "is the titleMedium line and the listening hint the bodySmall line, so a tie or inversion means " +
                "a style — or one of the two string ids — changed slots",
            headlineHeight > listeningHeight,
        )
    }

    @Test
    fun theCopyIsCentredInTheRectangleTheCallerGivesIt() {
        mount()

        val bounds = pane.paneBounds()
        pane.assertCopyIsCentredIn(bounds, pane.boundsOf(headline).top, pane.boundsOf(listeningLine).bottom, headline, listeningLine)
    }

    private fun mount() {
        composeRule.mountInPane { EmptyAnnounceState(modifier = Modifier.fillMaxSize()) }
    }
}

// MIGRATED-COPY of ui/src/test/java/network/columba/app/ui/screens/NewCallHashEntryScreenHarness.kt
// (top-level resText helper); the harness moved to :ui with the NewCallHashEntryScreen family,
// but sibling :app screen tests still reach this helper. Dedupe in the cleanup wave.
internal fun resText(id: Int): String =
    ApplicationProvider.getApplicationContext<Application>().getString(id)
