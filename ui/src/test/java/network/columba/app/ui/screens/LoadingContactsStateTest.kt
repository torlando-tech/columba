package network.columba.app.ui.screens

import android.app.Application
import androidx.test.core.app.ApplicationProvider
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
 * Layer B (interaction contract) for [LoadingContactsState] — issue 167, `plan-harness.md` §1.
 *
 * The one pane of this family whose whole job is to be visibly *not* finished: an indeterminate
 * spinner over one label. [ContactsScreen] hands it the same rectangle as [EmptyContactsState], so
 * the two mistakes a caller can make are swapping the label for the empty-state copy (the list then
 * reads as empty while it is still loading, which is exactly the lie the sibling panes exist to
 * avoid) and losing the spinner, which turns a waiting list into a blank screen. Both are pinned
 * here, plus the spinner-above-label ordering that distinguishes it from the text-only panes.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LoadingContactsStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()
    private val pane = EmptyStatePaneRig(composeRule)

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val label get() = resText(R.string.contacts_loading)

    @Test
    fun thePaneShowsOneIndeterminateSpinnerAndOneLabelAndNothingElse() {
        mount()

        pane.assertShowsExactly(label)
        pane.assertShowsOneIndeterminateSpinner()
    }

    @Test
    fun waitingForContactsIsNotTheEmptyAddressBook() {
        mount()

        pane.assertDoesNotShow(resText(R.string.contacts_empty_title))
        pane.assertDoesNotShow(resText(R.string.contacts_empty_body))
        pane.assertDoesNotShow(resText(R.string.contacts_no_filter_matches))
        pane.assertNothingToInteractWith()
    }

    @Test
    fun theSpinnerSitsAboveItsLabel() {
        mount()

        val spinner = pane.spinnerBounds()
        val labelBounds = pane.boundsOf(label)
        assertTrue(
            "the spinner ($spinner) must be laid out above its label ($labelBounds)",
            spinner.bottom <= labelBounds.top,
        )
    }

    @Test
    fun theSpinnerAndLabelAreCentredInTheRectangleTheCallerGivesIt() {
        mount()

        val bounds = pane.paneBounds()
        pane.assertCopyIsCentredIn(bounds, pane.spinnerBounds().top, pane.boundsOf(label).bottom, label)
    }

    private fun mount() {
        composeRule.mountInPane { LoadingContactsState(modifier = Modifier.fillMaxSize()) }
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
