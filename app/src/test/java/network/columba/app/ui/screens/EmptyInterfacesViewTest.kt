package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
 * Layer B (interaction contract) for [EmptyInterfacesView] — issue 167, `plan-harness.md` §1.
 *
 * Unlike the other panes in this family [EmptyInterfacesView] takes no `Modifier`: it owns its own
 * `Box(fillMaxSize, contentAlignment = Center)`, which is the only reason the message lands in the
 * middle of the screen instead of under the top bar, and the only thing here a caller can regress.
 * Its two texts come from sibling string ids, and nothing in the suite rendered this view before.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EmptyInterfacesViewTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()
    private val pane = EmptyStatePaneRig(composeRule)

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val headline get() = resText(R.string.iface_mgmt_empty_title)

    private val hint get() = resText(R.string.iface_mgmt_empty_hint)

    @Test
    fun theViewShowsItsHeadlineAndHintExactlyOnceEachAndNothingElse() {
        mount()

        pane.assertShowsExactly(headline, hint)
    }

    @Test
    fun theEmptyViewOffersNothingToAddAndAnnouncesNothingBeyondItsCopy() {
        mount()

        pane.assertNothingToInteractWith()
        pane.assertNoSpinner()
        pane.assertNothingAnnouncedBeyondTheCopy()
    }

    @Test
    fun theHeadlineIsSetLargerThanTheHintAndSitsAboveIt() {
        mount()

        val headlineBounds = pane.boundsOf(headline)
        val hintBounds = pane.boundsOf(hint)
        assertTrue(
            "the hint must start below the headline, got headline=$headlineBounds hint=$hintBounds",
            hintBounds.top >= headlineBounds.bottom,
        )
        // Both lines render on one row in a 320 dp-wide pane (measured: hint 258 px wide), so their
        // heights are pure typography: titleMedium 24 px over bodyMedium 20 px.
        assertTrue(
            "`$headline` renders ${headlineBounds.height} px and `$hint` ${hintBounds.height} px: the headline is " +
                "the titleMedium line and the hint the smaller bodyMedium line, so a tie or inversion means a " +
                "style changed slots",
            headlineBounds.height > hintBounds.height,
        )
    }

    @Test
    fun theViewCentresItsCopyInTheWindowWithoutBeingToldTo() {
        mount()

        val bounds = pane.paneBounds()
        pane.assertCopyIsCentredIn(bounds, pane.boundsOf(headline).top, pane.boundsOf(hint).bottom, headline, hint)
    }

    private fun mount() {
        composeRule.mountInPane { EmptyInterfacesView() }
    }
}
