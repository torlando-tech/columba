package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.screens.EmptyStatePaneRig
import network.columba.app.ui.screens.mountInPane
import network.columba.app.ui.screens.resText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer B (interaction contract) for [EmptyOfflineMapsState] — issue 167, `plan-harness.md` §1.
 *
 * The only pane of this family with three lines of copy, each from a sibling string id and each at a
 * different type size: the title tells you there is nothing here, the subtitle says what belongs
 * here, and the hint says how to get it there. `OfflineMapsScreenTest` checks that all three strings
 * appear, which stays true if they are reordered, duplicated, or promoted to the wrong style — the
 * hint first, for instance, reads as an error. Those are the properties pinned here, plus the
 * negative one: an empty region list is not a download in progress and offers no button.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EmptyOfflineMapsStateTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()
    private val pane = EmptyStatePaneRig(composeRule)

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val title get() = resText(R.string.offline_maps_empty_title)

    private val subtitle get() = resText(R.string.offline_maps_empty_subtitle)

    private val hint get() = resText(R.string.offline_maps_empty_hint)

    @Test
    fun thePaneShowsTitleSubtitleAndHintExactlyOnceEachAndNothingElse() {
        mount()

        pane.assertShowsExactly(title, subtitle, hint)
    }

    @Test
    fun itsThreeLinesReadTopToBottomTitleThenSubtitleThenHint() {
        mount()

        val titleBounds = pane.boundsOf(title)
        val subtitleBounds = pane.boundsOf(subtitle)
        val hintBounds = pane.boundsOf(hint)
        assertTrue(
            "the subtitle ($subtitleBounds) must sit below the title ($titleBounds)",
            subtitleBounds.top >= titleBounds.bottom,
        )
        assertTrue(
            "the hint ($hintBounds) must sit below the subtitle ($subtitleBounds)",
            hintBounds.top >= subtitleBounds.bottom,
        )
    }

    @Test
    fun theTitleIsSetLargerThanTheSubtitleLine() {
        mount()

        val titleHeight = pane.heightOf(title)
        val subtitleHeight = pane.heightOf(subtitle)
        // Both fit one row in a 320 dp-wide pane (subtitle measured 301 px wide), so their heights are
        // pure typography: titleLarge 28 px over bodyMedium 20 px. The hint is excluded because it wraps
        // to two rows, making its height a line count rather than a style.
        assertTrue(
            "`$title` renders $titleHeight px and `$subtitle` $subtitleHeight px: the title is the titleLarge " +
                "line and the subtitle the bodyMedium line, so a tie or inversion means a style changed slots",
            titleHeight > subtitleHeight,
        )
    }

    @Test
    fun anEmptyRegionListIsNotADownloadAndOffersNothingToPress() {
        mount()

        pane.assertNoSpinner()
        pane.assertNothingToInteractWith()
        pane.assertNothingAnnouncedBeyondTheCopy()
    }

    @Test
    fun theCopyIsCentredInTheRectangleTheCallerGivesIt() {
        mount()

        val bounds = pane.paneBounds()
        pane.assertCopyIsCentredIn(bounds, pane.boundsOf(title).top, pane.boundsOf(hint).bottom, title, subtitle, hint)
    }

    private fun mount() {
        composeRule.mountInPane { EmptyOfflineMapsState(modifier = Modifier.fillMaxSize()) }
    }
}
