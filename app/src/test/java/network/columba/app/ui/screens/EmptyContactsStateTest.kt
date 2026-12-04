package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.R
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
 * Layer B (interaction contract) for [EmptyContactsState] — issue 167, `plan-harness.md` §1.
 *
 * [ContactsScreen] has three near-identical "nothing here" panes: this one (address book empty),
 * [LoadingContactsState] (still reading it), and [NoContactsMatchFilterState] (the filters hid
 * every contact, and which offers a Clear-filters button). They differ only in their copy, their
 * type sizes, and whether a control is present, so all three mistakes — rendering the loading
 * spinner, rendering the filter pane, or swapping the two string ids of this one — compile and read
 * plausibly. The tests below are what separates them.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EmptyContactsStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()
    private val pane = EmptyStatePaneRig(composeRule)

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val headline get() = resText(R.string.contacts_empty_title)

    private val body get() = resText(R.string.contacts_empty_body)

    @Test
    fun thePaneShowsItsHeadlineAndBodyExactlyOnceEachAndNothingElse() {
        mount()

        pane.assertShowsExactly(headline, body)
    }

    @Test
    fun anEmptyAddressBookIsNeitherTheLoadingListNorTheFilteredEmptyState() {
        mount()

        pane.assertDoesNotShow(resText(R.string.contacts_loading))
        pane.assertDoesNotShow(resText(R.string.contacts_no_filter_matches))
        pane.assertNoSpinner()
        pane.assertNothingToInteractWith()
        pane.assertNothingAnnouncedBeyondTheCopy()
    }

    @Test
    fun theHeadlineIsTheSingleLineAndTheBodyIsTheExplainerBelowIt() {
        mount()

        val headlineBounds = pane.boundsOf(headline)
        val bodyBounds = pane.boundsOf(body)
        assertTrue(
            "the body must start below the headline, got headline=$headlineBounds body=$bodyBounds",
            bodyBounds.top >= headlineBounds.bottom,
        )
        assertTrue(
            "`$headline` renders ${headlineBounds.height} px and `$body` ${bodyBounds.height} px: the headline is " +
                "one titleLarge line and the body the multi-line bodyMedium explainer, so the relation inverting " +
                "means a style — or one of the two string ids — changed slots",
            bodyBounds.height > headlineBounds.height,
        )
    }

    @Test
    fun theCopyIsCentredInTheRectangleTheCallerGivesIt() {
        mount()

        val bounds = pane.paneBounds()
        pane.assertCopyIsCentredIn(bounds, pane.boundsOf(headline).top, pane.boundsOf(body).bottom, headline, body)
    }

    private fun mount() {
        composeRule.mountInPane { EmptyContactsState(modifier = Modifier.fillMaxSize()) }
    }
}
