package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [IdentityCard] (`.scratch/ui-extraction-harness/plan-harness.md` §1): state in → UI out,
 * and what each touch target really fires.
 *
 * The card's seam is exactly its four parameters (`IdentityCard.kt:25-30`) — no ViewModel, no
 * `LocalCapabilities`, no context lookup — so every one of them is swapped here for a recorder rather
 * than mocked around the edges: the two callbacks append to a list, and a call with the wrong argument, a
 * duplicated call or a missing one fails as an unequal list. The production composable is the real one in
 * every test, including the `CollapsibleSettingsCard` chrome whose two independent click surfaces (the
 * `weight(1f)` header row and the chevron `IconButton`, `CollapsibleSettingsCard.kt:88-124`) both have to
 * report the toggled flag, because `SettingsScreen.kt:373-378` forwards whatever arrives straight into
 * `viewModel.toggleCardExpanded(SettingsCardId.IDENTITY, it)`.
 *
 * The guarded path is the collapsed state: `AnimatedVisibility` composes the body out, so the two action
 * buttons do not exist as nodes at all and no tap can reach `onViewIdentity` or `onManageIdentities`.
 * That absence is asserted, not assumed, and the header tap in the same test proves the only thing a
 * collapsed card can report is the expansion request. The two body actions are additionally pinned apart
 * from each other: each fires its own callback exactly once and neither toggles expansion, which is what
 * separates a body click from one that bubbled into the header's `clickable`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val expandedRequests = mutableListOf<Boolean>()
    private val viewIdentityCalls = mutableListOf<Unit>()
    private val manageIdentitiesCalls = mutableListOf<Unit>()

    @Test
    fun collapsedCard_expandChevronClick_requestsExpansion() {
        renderCard(isExpanded = false)

        clickChevron(R.string.collapsible_card_expand)

        assertEquals(
            "the chevron must request the toggled value, not echo the current one",
            listOf(true),
            expandedRequests,
        )
    }

    @Test
    fun expandedCard_collapseChevronClick_requestsCollapse() {
        renderCard(isExpanded = true)

        clickChevron(R.string.collapsible_card_collapse)

        assertEquals(
            "collapsing must report false: the Settings ViewModel stores this flag verbatim",
            listOf(false),
            expandedRequests,
        )
    }

    @Test
    fun collapsedCard_headerTitleClick_requestsExpansion() {
        renderCard(isExpanded = false)

        composeRule
            .onNode(hasText(res(R.string.settings_identity_title), substring = false))
            .performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the header row is a click surface of its own next to the chevron, and must report the " +
                "same toggled value",
            listOf(true),
            expandedRequests,
        )
        assertEquals("tapping the header is not an action", emptyList<Unit>(), viewIdentityCalls)
        assertEquals("tapping the header is not an action", emptyList<Unit>(), manageIdentitiesCalls)
    }

    @Test
    fun expandedCard_viewIdentityClick_firesOnViewIdentityOnly() {
        renderCard(isExpanded = true)

        clickButton(R.string.settings_identity_view)

        assertEquals(
            "`View My Identity` is the navigation seam to the identity screen, fired once",
            1,
            viewIdentityCalls.size,
        )
        assertEquals(
            "a body tap must not bubble into the header's clickable and toggle the card",
            emptyList<Boolean>(),
            expandedRequests,
        )
        assertEquals(
            "the primary action must not drive the management route",
            emptyList<Unit>(),
            manageIdentitiesCalls,
        )
    }

    @Test
    fun expandedCard_manageIdentitiesClick_firesOnManageIdentitiesOnly() {
        renderCard(isExpanded = true)

        clickButton(R.string.settings_identity_manage)

        assertEquals(
            "`Manage Identities` is the navigation seam to the identity manager, fired once",
            1,
            manageIdentitiesCalls.size,
        )
        assertEquals(
            "a body tap must not bubble into the header's clickable and toggle the card",
            emptyList<Boolean>(),
            expandedRequests,
        )
        assertEquals(
            "the secondary action must not drive the view route",
            emptyList<Unit>(),
            viewIdentityCalls,
        )
    }

    @Test
    fun collapsedCard_composesNoBodyActions_andItsHeaderFiresNothingElse() {
        renderCard(isExpanded = false)

        actionNode(R.string.settings_identity_view).assertDoesNotExist()
        actionNode(R.string.settings_identity_manage).assertDoesNotExist()
        bodyNode(R.string.settings_identity_view_description).assertDoesNotExist()
        bodyNode(R.string.settings_identity_manage_description).assertDoesNotExist()

        clickChevron(R.string.collapsible_card_expand)

        assertEquals(
            "a collapsed card's only reportable event is the expansion request",
            listOf(true),
            expandedRequests,
        )
        assertEquals(emptyList<Unit>(), viewIdentityCalls)
        assertEquals(emptyList<Unit>(), manageIdentitiesCalls)
    }

    @Test
    fun expandedCard_bodyComposesBothDescriptionsBeforeBothActions() {
        renderCard(isExpanded = true)

        val viewButton = actionNode(R.string.settings_identity_view)
        viewButton.scrollIntoView()

        val tops =
            listOf(
                "view description" to bodyNode(R.string.settings_identity_view_description).unclippedTop(),
                "manage description" to bodyNode(R.string.settings_identity_manage_description).unclippedTop(),
                "view action" to viewButton.unclippedTop(),
                "manage action" to actionNode(R.string.settings_identity_manage).unclippedTop(),
            )
        val inversions =
            tops
                .zipWithNext()
                .filter { (lower, higher) -> lower.second > higher.second }
                .map { (lower, higher) -> "${lower.first} (${lower.second}) below ${higher.first} " +
                    "(${higher.second})" }
        assertTrue(
            "the card body must read view-description, view-action, manage-description, manage-action as " +
                "`IdentityCard.kt:36-77` composes it; inversions: $inversions of " +
                tops.map { (label, top) -> "$label=$top" },
            inversions.isEmpty(),
        )
        assertEquals(
            "the paragraphs are copy, not touch targets: the card's click surface is the header, the " +
                "chevron and the two actions",
            0,
            composeRule
                .onAllNodes(
                    hasText(res(R.string.settings_identity_view_description), substring = false) and
                        hasClickAction(),
                ).fetchSemanticsNodes()
                .size,
        )
    }

    /**
     * The band `SettingsScreen` really gives the card (`SettingsScreen.kt:324-332`): the expanded card is
     * taller than the test viewport, and in a bare composition a click aimed at a button lands on nothing.
     */
    private fun renderCard(isExpanded: Boolean) {
        composeRule.setContent {
            ColumbaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    IdentityCard(
                        isExpanded = isExpanded,
                        onExpandedChange = { expandedRequests += it },
                        onViewIdentity = { viewIdentityCalls += Unit },
                        onManageIdentities = { manageIdentitiesCalls += Unit },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun clickChevron(labelRes: Int) {
        composeRule
            .onNode(hasContentDescription(res(labelRes)), useUnmergedTree = true)
            .performClick()
        composeRule.waitForIdle()
    }

    private fun clickButton(labelRes: Int) {
        actionNode(labelRes).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    /** The clickable node carrying [labelRes] — a body action, not the paragraph above it. */
    private fun actionNode(labelRes: Int): SemanticsNodeInteraction =
        composeRule.onNode(hasClickAction() and hasText(res(labelRes), substring = false))

    private fun bodyNode(labelRes: Int): SemanticsNodeInteraction =
        composeRule.onNode(hasText(res(labelRes), substring = false))

    private fun SemanticsNodeInteraction.scrollIntoView(): SemanticsNodeInteraction {
        performScrollTo()
        composeRule.waitForIdle()
        return this
    }

    /** The node's top edge in the composition, for reading the body's order off the rendered layout. */
    private fun SemanticsNodeInteraction.unclippedTop(): Dp = getUnclippedBoundsInRoot().top

    private fun res(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    companion object {
        /** The order the card composes its body in, mirrored in the failure message above. */
        private const val EXPECTED_BODY_ORDER =
            "view description, manage description, view action, manage action"
    }
}
