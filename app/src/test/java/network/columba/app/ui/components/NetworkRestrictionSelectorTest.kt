package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [NetworkRestrictionSelector]: Robolectric over the real production
 * composable, recorder at its single seam (`onRestrictionChange`, `InterfaceConfigDialog.kt:824-827`). The
 * three segment values are not display strings — they are the on-disk JSON form of `NetworkRestriction.value`
 * (`:840-847`), so every report here is asserted against the literal token (`any`, `wifi_only`,
 * `cellular_only`) that the save path round-trips through `configStateToInterfaceConfig`; a selector that
 * reported its label, a title-cased variant, or an enum name would silently persist an interface the network
 * filter cannot parse.
 *
 * Pinned per path: exactly the segment named by `selectedRestriction` is selected — and, for a value the
 * option list does not contain, none of them is, which is what makes the caller's `effectiveNetworkRestriction`
 * resolution (`InterfaceConfigDialog.kt:191`) visible rather than papered over; each untapped segment reports
 * its own token exactly once; re-tapping the selected segment repeats the token instead of clearing the
 * choice, because `onClick` is a bare `onRestrictionChange(value)` with no comparison (`:852`); and the
 * section keeps the content description the accessibility label supplies (`:828-833`), so a container that
 * dropped it is caught here rather than by a screen reader.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetworkRestrictionSelectorTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every restriction token the selector reported, in call order. */
    private class Recorder {
        val restrictions = mutableListOf<String>()
    }

    /**
     * Selection is a straight equality read against the state (`:851`): one token in, one segment selected,
     * the other two explicitly not.
     */
    @Test
    fun restrictionState_marksOnlyTheMatchingSegmentSelected() {
        renderSelector("wifi_only", Recorder())

        segment(R.string.interface_restriction_wifi_only).assertIsSelected()
        segment(R.string.iface_cfg_restriction_any).assertIsNotSelected()
        segment(R.string.interface_restriction_cellular_only).assertIsNotSelected()
    }

    /**
     * A value the option list does not contain leaves all three unselected: the selector invents no default,
     * which is why the dialog hands it `effectiveNetworkRestriction` rather than the raw nullable field.
     */
    @Test
    fun unrecognizedRestrictionValue_selectsNoSegmentAtAll() {
        renderSelector("blueprint", Recorder())

        segment(R.string.iface_cfg_restriction_any).assertIsNotSelected()
        segment(R.string.interface_restriction_wifi_only).assertIsNotSelected()
        segment(R.string.interface_restriction_cellular_only).assertIsNotSelected()
    }

    /** Tapping Wi-Fi reports `wifi_only` — the wire token, not the "Wi-Fi only" label — and nothing else. */
    @Test
    fun tappingWifiOnly_reportsTheWireTokenWifiOnlyOnce() {
        val recorder = Recorder()
        renderSelector("any", recorder)

        segment(R.string.interface_restriction_wifi_only).performScrollTo().performClick()

        assertEquals(listOf("wifi_only"), recorder.restrictions)
    }

    /** And cellular reports its own token, proving the two are not both wired to one value. */
    @Test
    fun tappingCellularOnly_reportsTheWireTokenCellularOnlyOnce() {
        val recorder = Recorder()
        renderSelector("any", recorder)

        segment(R.string.interface_restriction_cellular_only).performScrollTo().performClick()

        assertEquals(listOf("cellular_only"), recorder.restrictions)
    }

    /**
     * Re-tapping the segment that is already selected re-reports its token: `onClick` never compares against
     * `selectedRestriction` (`:852`), so the control has no de-select gesture. With the caller's report fed
     * back in, the same segment is still selected afterwards — a migration that turned the row into a
     * toggle-off control would fail here, and the interface would silently lose its restriction.
     */
    @Test
    fun tappingTheSelectedSegment_repeatsItsTokenInsteadOfClearingTheChoice() {
        val recorder = Recorder()
        renderSelector("cellular_only", recorder)

        segment(R.string.interface_restriction_cellular_only).performScrollTo().performClick()

        assertEquals(listOf("cellular_only"), recorder.restrictions)
        segment(R.string.interface_restriction_cellular_only).assertIsSelected()
    }

    /**
     * The heading, the options and the explanation are all on screen for a state that selects nothing, so the
     * row cannot collapse into a bare button strip.
     */
    @Test
    fun anyState_framesTheSegmentsWithItsHeadingAndExplanation() {
        renderSelector("any", Recorder())

        composeRule.onNodeWithText(resText(R.string.iface_cfg_active_on_network)).assertExists()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_restriction_support)).assertExists()
    }

    /**
     * The container publishes `iface_cfg_network_restriction_desc` as its content description
     * (`:828-833`) — the only thing that names this row to a screen reader, since the segmented buttons
     * themselves only say "Any"/"Wi-Fi only". Asserted as an exact property of the owning node, not as text
     * somewhere in the tree.
     */
    @Test
    fun container_publishesTheFieldNameAsItsContentDescription() {
        renderSelector("any", Recorder())

        composeRule
            .onNode(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription,
                    listOf(resText(R.string.iface_cfg_network_restriction_desc)),
                ),
            ).assertExists()
    }

    // ========== Rig ==========

    /**
     * The selector inside a caller that feeds each report back as `selectedRestriction`, exactly as
     * `InterfaceConfigDialog.kt:190-195` does through `configState.networkRestriction`, so a report is
     * observable both as a token and as a re-rendered selection.
     */
    private fun renderSelector(
        initialRestriction: String,
        recorder: Recorder,
    ) {
        composeRule.setContent {
            var restriction by remember { mutableStateOf(initialRestriction) }
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                NetworkRestrictionSelector(
                    selectedRestriction = restriction,
                    onRestrictionChange = { reported ->
                        recorder.restrictions += reported
                        restriction = reported
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun segment(labelRes: Int) = composeRule.onNodeWithText(resText(labelRes))

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
