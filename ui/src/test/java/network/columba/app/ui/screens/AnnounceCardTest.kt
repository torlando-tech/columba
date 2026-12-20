package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.repository.Announce
import network.columba.app.test.AnnounceStreamTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [AnnounceCard]: Robolectric over the real production composable
 * (`AnnounceStreamScreen.kt:463-486`) with a recorder for each of its three callbacks. `AnnounceCard` is a thin
 * specialization of `PeerCard` (`ui/components/PeerCard.kt:67-225`) whose only added logic is the `badgeContent`
 * lambda, so the two things this file owns are that mapping and that the three callbacks reach the card without
 * crossing into one another. The card itself is the production one; the only fixture is the `Announce` model
 * built by `AnnounceStreamTestFixtures.announce`, which is why nothing here mocks.
 *
 * The badge mapping is pinned on both sides. Every aspect the production `when` treats as "a node-type row" —
 * `lxmf.delivery`, `lxmf.propagation`, `nomadnetwork.node`, `lxst.telephony`, and the null aspect of announces
 * that never declared one — must render `NodeTypeBadge` for *that row's* `nodeType`, so two rows sharing one
 * aspect still differ. Anything else (an app-defined aspect, an audio mesh) must fall to `OtherBadge`, whose
 * absence of a protocol word is the point: labelling a `custom.audio` peer "Site" would put NomadNet vocabulary
 * on a peer that is not one, which is the mislabel the `else` arm exists to prevent.
 *
 * The callback trio is a `combinedClickable` card plus a star `IconButton` stacked in one `Box`, which is exactly
 * where taps get crossed: click, long-press and favourite are each asserted to raise one sink and leave the other
 * two at zero, including the star sitting *inside* the clickable card (its tap must not also open the peer) and
 * the two callbacks the caller may omit entirely (`:467-469` defaults) staying inert instead of falling through
 * to the card's click.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class AnnounceCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The card's three callbacks, counted per sink. */
    private class Recorder {
        var opens = 0
        var favorites = 0
        var longPresses = 0
    }

    /**
     * The card's `announce` argument, observable so one composition can be shown several rows: the compose rule's
     * activity accepts exactly one `setContent`, and swapping the row is also how the announce list changes a
     * card as paging republishes items.
     */
    private val announceState = mutableStateOf(AnnounceStreamTestFixtures.announce(peerName = "Placeholder"))

    // ========== Badge mapping ==========

    /**
     * Each aspect the `when` classifies as a node-type row (`:478-484`) renders the row's own node-type badge and
     * never the generic one. `nodeType = "NODE"` is used so the expected word is "Site": a card that fell through
     * to `OtherBadge`, or that rendered the aspect string itself, matches nothing here.
     */
    @Test
    fun everyKnownAspectRowShowsTheNodeTypeBadgeRatherThanTheGenericBadge() {
        val knownAspects = listOf("lxmf.delivery", "lxmf.propagation", "nomadnetwork.node", "lxst.telephony", null)

        renderCard(AnnounceStreamTestFixtures.announce(peerName = "Site Peer", aspect = knownAspects.first(), nodeType = "NODE"))
        for (aspect in knownAspects) {
            feed(AnnounceStreamTestFixtures.announce(peerName = "Site Peer", aspect = aspect, nodeType = "NODE"))

            composeRule.onNodeWithText(resText(R.string.peer_card_node_type_site)).assertIsDisplayed()
            composeRule.onNodeWithText(resText(R.string.discovered_filter_other)).assertDoesNotExist()
        }
    }

    /**
     * An aspect outside the known set falls to `OtherBadge`, and the node-type word for that same row must be
     * gone rather than merely accompanied. Both node types are exercised: a `when` whose `else` arm had been
     * dropped would quietly label an `audio.mesh` peer "Peer" or "Site".
     */
    @Test
    fun unknownAspectRowShowsTheGenericBadgeAndNotThatRowsNodeTypeWord() {
        renderCard(AnnounceStreamTestFixtures.announce(peerName = "Audio Peer", aspect = "audio.mesh", nodeType = "PEER"))
        composeRule.onNodeWithText(resText(R.string.discovered_filter_other)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.peer_card_node_type_peer)).assertDoesNotExist()

        feed(AnnounceStreamTestFixtures.announce(peerName = "Custom Peer", aspect = "custom.telemetry", nodeType = "NODE"))
        composeRule.onNodeWithText(resText(R.string.discovered_filter_other)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.peer_card_node_type_site)).assertDoesNotExist()
    }

    /**
     * Within the known aspects the badge reads the *row's* `nodeType`: two rows sharing `lxmf.delivery` render
     * "Peer" and "Relay" respectively, and each render lacks the other's word. This is the property that makes
     * the badge information rather than decoration, and a `badgeContent` lambda that ignored its `announce`
     * argument would show the same chip for both.
     */
    @Test
    fun badgeTracksEachRowsNodeTypeWithinOneKnownAspect() {
        renderCard(AnnounceStreamTestFixtures.announce(peerName = "Mesh Peer", aspect = "lxmf.delivery", nodeType = "PEER"))
        composeRule.onNodeWithText(resText(R.string.peer_card_node_type_peer)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.peer_card_node_type_relay)).assertDoesNotExist()

        feed(
            AnnounceStreamTestFixtures.announce(peerName = "Mesh Relay", aspect = "lxmf.delivery", nodeType = "PROPAGATION_NODE"),
        )
        composeRule.onNodeWithText(resText(R.string.peer_card_node_type_relay)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.peer_card_node_type_peer)).assertDoesNotExist()
    }

    // ========== Callback routing ==========

    /**
     * A tap on the card body raises `onClick` once and must not also favourite the peer or raise the long-press
     * menu — all three callbacks are attached to the same card, so a mis-wired `combinedClickable` pair is the
     * failure this catches.
     */
    @Test
    fun tappingTheCardBodyOpensThePeerOnceWithoutFavouritingOrContextMenu() {
        val recorder = Recorder()
        renderCard(AnnounceStreamTestFixtures.announce(peerName = "Alice Delivery"), recorder = recorder)

        composeRule.onNodeWithText("Alice Delivery").performClick()

        assertEquals(1, recorder.opens)
        assertEquals(0, recorder.favorites)
        assertEquals(0, recorder.longPresses)
    }

    /**
     * The star sits inside the clickable card, so its tap must raise `onFavoriteClick` alone: opening the peer
     * details as well would throw the user out of the stream every time they saved a contact, and dropping the
     * favourite is the other half of the same wiring bug.
     */
    @Test
    fun tappingTheStarFavouritesThePeerWithoutOpeningItOrRaisingTheMenu() {
        val recorder = Recorder()
        renderCard(AnnounceStreamTestFixtures.announce(peerName = "Star Target", isFavorite = false), recorder = recorder)

        composeRule.onNodeWithContentDescription(resText(R.string.star_toggle_save)).performClick()

        assertEquals(1, recorder.favorites)
        assertEquals(0, recorder.opens)
        assertEquals(0, recorder.longPresses)
    }

    /**
     * An already-saved peer offers the *remove* label instead of the save one (`StarToggleButton.kt:54-61`), which
     * is the only affordance distinguishing the two states, and tapping it still raises only `onFavoriteClick`.
     */
    @Test
    fun favouritedRowOffersTheRemoveAffordanceAndStillRaisesOnlyTheFavouriteCallback() {
        val recorder = Recorder()
        renderCard(AnnounceStreamTestFixtures.announce(peerName = "Saved Peer", isFavorite = true), recorder = recorder)

        composeRule.onNodeWithContentDescription(resText(R.string.star_toggle_remove)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(resText(R.string.star_toggle_save)).assertDoesNotExist()

        composeRule.onNodeWithContentDescription(resText(R.string.star_toggle_remove)).performClick()

        assertEquals(1, recorder.favorites)
        assertEquals(0, recorder.opens)
    }

    /**
     * A long press raises the context menu callback and must not also count as a click — `combinedClickable`
     * decides between the two, and a card whose long-press also fired `onClick` would open the detail screen
     * behind the menu the user was trying to summon.
     */
    @Test
    fun longPressingTheCardRaisesTheContextMenuCallbackAlone() {
        val recorder = Recorder()
        renderCard(AnnounceStreamTestFixtures.announce(peerName = "Menu Peer"), recorder = recorder)

        composeRule.onNodeWithText("Menu Peer").performTouchInput { longClick() }

        assertEquals(1, recorder.longPresses)
        assertEquals(0, recorder.opens)
        assertEquals(0, recorder.favorites)
    }

    /**
     * `onFavoriteClick` and `onLongPress` carry defaults (`:468-469`) and some hosts omit them, so this rig
     * leaves both out and the production defaults are the code under test. Both gestures must stay inert with
     * respect to the *only* callback that was supplied: a default that was wired to `onClick` — or a host-side
     * refactor that routed an omitted callback through the open path — fires here.
     */
    @Test
    fun omittedFavouriteAndLongPressDefaultsStayInertInsteadOfFallingThroughToTheCardClick() {
        var opens = 0
        composeRule.setContent {
            ColumbaTheme {
                AnnounceCard(
                    announce = AnnounceStreamTestFixtures.announce(peerName = "Defaults Peer"),
                    onClick = { opens++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(resText(R.string.star_toggle_save)).performClick()
        assertEquals(0, opens)

        composeRule.onNodeWithText("Defaults Peer").performTouchInput { longClick() }
        assertEquals(0, opens)
    }

    // ========== Rig ==========

    private fun renderCard(
        announce: Announce,
        recorder: Recorder = Recorder(),
    ) {
        announceState.value = announce
        composeRule.setContent {
            ColumbaTheme {
                AnnounceCard(
                    announce = announceState.value,
                    onClick = { recorder.opens++ },
                    onFavoriteClick = { recorder.favorites++ },
                    onLongPress = { recorder.longPresses++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun feed(announce: Announce) {
        announceState.value = announce
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
