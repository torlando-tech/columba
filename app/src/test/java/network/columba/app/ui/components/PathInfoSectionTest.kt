package network.columba.app.ui.components

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.service.ConversationLinkManager
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [PathInfoSection]: Robolectric over the real production composable
 * (`QualitySelectionDialog.kt:196-252`). There is nothing to tap - the section is the one-line answer to "what
 * is this link doing" inside the quality dialog - so its whole contract is the `when` at `:201-225`, which
 * turns a `LinkState` plus an `isProbing` flag into at most one line of text.
 *
 * `DialogTextGoldenTest` records what each of six states renders as text. This file pins the *decisions* that
 * made those recordings, because they are the parts a later edit moves:
 *
 * - The precedence ladder. `isProbing` is tested first (`:205`) so the dialog can show a spinner the instant it
 *   opens, before any link state arrives; `isActive` is tested before `error != null` (`:208`/`:223`) so a link
 *   that recovered from a failed establishment does not keep announcing the failure. Both orderings are one
 *   reordered branch away from a plausible-looking lie, and only the paired assertions here can tell them apart.
 * - The separator logic. The metric line is built by `buildString` with `" • "` appended only between parts
 *   (`:210-221`), so one metric alone must have no bullet and three together must have exactly two.
 * - The two ways the section disappears entirely: no link state and no probe (`linkState == null -> null`), and
 *   an active link whose metrics are all unknown (`ifEmpty { null }`). Rendering an empty tinted card in front
 *   of a quality dialog is a visible defect, and "the text is empty" is not how a golden test would describe it
 *   if a future edit dropped the `null` - hence asserting zero text nodes and zero spinners.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PathInfoSectionTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Live argument for the recomposition test; the other tests render constants. */
    private val liveLinkState = mutableStateOf<ConversationLinkManager.LinkState?>(null)

    private val probingText: String get() = context.getString(R.string.quality_path_probing)

    private val connectingText: String get() = context.getString(R.string.quality_path_connecting)

    private val failedText: String get() = context.getString(R.string.quality_path_failed)

    private val noLinkText: String get() = context.getString(R.string.quality_path_no_link)

    // ========== Nothing rendered ==========

    /** No link, no probe: the section contributes no text and no card to the dialog. */
    @Test
    fun withNoLinkStateAndNoProbeTheSectionRendersNothingAtAll() {
        renderSection(linkState = null, isProbing = false)

        assertNothingRendered()
    }

    /**
     * An active link with nothing measured yet (`hops`, rate and MTU all null) is not a line of prose: the
     * `ifEmpty { null }` at `:221` keeps the empty string from becoming a bare tinted card.
     */
    @Test
    fun anActiveLinkWithNoKnownMetricsRendersNothingAtAll() {
        renderSection(
            linkState = ConversationLinkManager.LinkState(isActive = true),
            isProbing = false,
        )

        assertNothingRendered()
    }

    // ========== Transient states ==========

    /**
     * The probing card is shown from the first frame, with a spinner: the dialog opens before
     * `ConversationLinkManager` has a link state, and a section that waited for `linkState` would show nothing
     * while the user decides.
     */
    @Test
    fun aProbeShowsTheProbingLineAndASpinnerEvenWithoutAnyLinkState() {
        renderSection(linkState = null, isProbing = true)

        composeRule.onAllNodesWithText(probingText).assertCountEquals(1)
        composeRule.onAllNodes(PROGRESS_NODE).assertCountEquals(1)
    }

    /**
     * `isProbing` outranks a fully measured active link: while a fresh probe is running, the stale numbers are
     * not what the line should be claiming.
     */
    @Test
    fun aProbeWinsOverAFullyMeasuredActiveLink() {
        renderSection(linkState = MEASURED_LINK, isProbing = true)

        assertEquals(listOf(probingText), renderedTexts())
    }

    /** Establishing is a different sentence from probing, and it gets no spinner (the dialog already has one). */
    @Test
    fun anEstablishingLinkSaysConnectingAndAddsNoSpinner() {
        renderSection(
            linkState = ConversationLinkManager.LinkState(isActive = false, isEstablishing = true),
            isProbing = false,
        )

        assertEquals(listOf(connectingText), renderedTexts())
        composeRule.onAllNodes(PROGRESS_NODE).assertCountEquals(0)
    }

    // ========== Active link metrics ==========

    /**
     * The whole path summary is one node: hops, the best rate, and the MTU, joined by exactly two ` • `
     * separators. Asserting the single composed string is what pins the separator logic - a bullet before the
     * first part or a missing one between two parts changes the text, not just its spacing.
     */
    @Test
    fun anActiveLinkComposesHopsRateAndMtuIntoOneLine() {
        renderSection(linkState = MEASURED_LINK, isProbing = false)

        val expected = "3 hops • 12.5 kbps • " + context.getString(R.string.quality_path_mtu, 400)
        assertEquals(listOf(expected), renderedTexts())
    }

    /** One hop is announced in the singular plural form, and alone it carries no separator at all. */
    @Test
    fun aSingleHopIsAnnouncedInSingularAndWithoutAnySeparator() {
        renderSection(
            linkState = ConversationLinkManager.LinkState(isActive = true, hops = 1),
            isProbing = false,
        )

        assertEquals(listOf("1 hop"), renderedTexts())
    }

    /**
     * `isActive` is tested before `error != null` (`:208`, `:223`). Link establishment that failed and then
     * succeeded leaves the error on the last-known state, and a link carrying one while it is up must still show
     * its metrics instead of "Connection failed".
     */
    @Test
    fun anActiveLinkStillShowsItsMetricsEvenWhenItCarriesAnEarlierError() {
        renderSection(
            linkState = MEASURED_LINK.copy(error = "Link establishment timed out"),
            isProbing = false,
        )

        assertEquals(listOf(renderedMetricLine()), renderedTexts())
        composeRule.onAllNodesWithText(failedText).assertCountEquals(0)
    }

    // ========== Inactive states ==========

    /** An inactive link that failed says so, and does not fall through to the bland "no link" wording. */
    @Test
    fun aFailedInactiveLinkSaysConnectionFailedRatherThanNoActiveLink() {
        renderSection(
            linkState =
                ConversationLinkManager.LinkState(
                    isActive = false,
                    error = "Link establishment timed out",
                ),
            isProbing = false,
        )

        assertEquals(listOf(failedText), renderedTexts())
        composeRule.onAllNodesWithText(noLinkText).assertCountEquals(0)
    }

    /** Inactive, no error, no probe: the neutral line. */
    @Test
    fun anIdleInactiveLinkSaysThereIsNoActiveLink() {
        renderSection(
            linkState = ConversationLinkManager.LinkState(isActive = false),
            isProbing = false,
        )

        assertEquals(listOf(noLinkText), renderedTexts())
    }

    // ========== Recomposition ==========

    /**
     * The quality dialog keeps this section mounted while the link comes up, so the line must move from
     * "Connecting..." to the measured path inside one composition; a value captured in `remember` at first
     * composition would strand the dialog on the transient sentence.
     */
    @Test
    fun aLinkStateChangeMovesTheLineInsideOneComposition() {
        liveLinkState.value = ConversationLinkManager.LinkState(isActive = false, isEstablishing = true)
        composeRule.setContent {
            MaterialTheme {
                PathInfoSection(linkState = liveLinkState.value)
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText(connectingText).assertCountEquals(1)

        liveLinkState.value = MEASURED_LINK

        assertEquals(listOf(renderedMetricLine()), renderedTexts())
        composeRule.onAllNodesWithText(connectingText).assertCountEquals(0)
    }

    // ========== Rig ==========

    private fun renderSection(
        linkState: ConversationLinkManager.LinkState?,
        isProbing: Boolean,
    ) {
        composeRule.setContent {
            MaterialTheme {
                PathInfoSection(
                    linkState = linkState,
                    isProbing = isProbing,
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** Every string the section put on screen, in tree order - empty means the section rendered nothing. */
    private fun renderedTexts(): List<String> =
        composeRule
            .onAllNodes(TEXT_NODE)
            .fetchSemanticsNodes()
            .flatMap { node -> node.config[SemanticsProperties.Text].map { value -> value.text } }

    private fun assertNothingRendered() {
        assertEquals("the section must not render any text", emptyList<String>(), renderedTexts())
        composeRule.onAllNodes(PROGRESS_NODE).assertCountEquals(0)
    }

    /** The line a [MEASURED_LINK] must produce, spelled the way the user reads it. */
    private fun renderedMetricLine(): String = "3 hops • 12.5 kbps • " + context.getString(R.string.quality_path_mtu, 400)

    companion object {
        private val MEASURED_LINK =
            ConversationLinkManager.LinkState(
                isActive = true,
                expectedRateBps = 12_500,
                hops = 3,
                linkMtu = 400,
            )

        private val TEXT_NODE = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

        /** The indeterminate `CircularProgressIndicator` the probing state draws. */
        private val PROGRESS_NODE = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
    }
}
