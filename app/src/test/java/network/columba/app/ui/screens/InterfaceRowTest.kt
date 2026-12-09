package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.InterfaceInfo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [InterfaceRow]: Robolectric over the real production composable
 * (`IdentityScreen.kt:500-571`). The row receives an [InterfaceInfo] plus two caller decisions - `onClick`
 * (nullable) and `showChevron` - and its observable surface is two text lines, one status icon whose content
 * description is the accessibility sentence for the state, and an optional detail chevron.
 *
 * The status icon is the only thing that tells a screen-reader user whether the interface is up, so the
 * three-way `when` at `:549-554` is pinned per state, including the precedence case: `online` is tested
 * before `error != null`, so an interface that is up but carries a stale error still announces "Online".
 * That ordering matches `InterfaceInfo.getIconType()` (`DebugViewModel.kt:81-86`), which
 * `InterfacesCardLogicTest.kt` pins at the data level - pinning it again here binds the *rendered*
 * description, not just the enum, so the two cannot drift apart unnoticed.
 *
 * `onClick` is nullable because the caller decides reachability: `InterfacesCard` passes `null` for an online
 * non-RNode interface (`:428`), so the row must offer no click target at all rather than a target that
 * swallows the tap. `showChevron` is likewise the caller's hint that tapping leads somewhere (`:430` passes
 * `isRNode`), and its description is pinned so the affordance is announced rather than merely painted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceRowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Live argument for the recomposition test; the other tests render constants. */
    private val liveInfo = mutableStateOf(ONLINE_RNODE)

    private class Recorder {
        var clicks = 0
    }

    // ========== Content ==========

    /** Type and name are two nodes, each matched exactly, so neither can be concatenated into the other. */
    @Test
    fun rowShowsTheInterfaceTypeAndItsNameAsSeparateLines() {
        renderRow(ONLINE_RNODE, Recorder())

        composeRule.onNodeWithText(ONLINE_RNODE.type).assertIsDisplayed()
        composeRule.onNodeWithText(ONLINE_RNODE.name).assertIsDisplayed()
    }

    // ========== Status icon ==========

    @Test
    fun onlineInterfaceAnnouncesOnlineAndNotOneOfTheProblemDescriptions() {
        renderRow(ONLINE_RNODE, Recorder())

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_online)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_failed_details))
            .assertDoesNotExist()
        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_offline_details))
            .assertDoesNotExist()
    }

    /** The failed state is the one the tap exists for: the description invites the detail dialog. */
    @Test
    fun failedInterfaceAnnouncesThatItFailedToStart() {
        renderRow(FAILED_RNODE, Recorder())

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_failed_details))
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_offline_details))
            .assertDoesNotExist()
    }

    /** No error and no link: the warning sentence, which is neither of the other two. */
    @Test
    fun offlineInterfaceAnnouncesOfflineDetails() {
        renderRow(OFFLINE_TCP, Recorder())

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_offline_details))
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_online))
            .assertDoesNotExist()
    }

    /**
     * Precedence: `online` wins over `error != null` (`:544-548`). The Identity list is rebuilt from a live
     * debug snapshot, so a row can still carry an error from a previous attempt while the interface reports
     * itself up; the announcement must not claim a failure the icon contradicts.
     */
    @Test
    fun onlineInterfaceCarryingAnErrorStillAnnouncesOnline() {
        renderRow(ONLINE_RNODE.copy(error = "EADDRINUSE"), Recorder())

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_online)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_failed_details))
            .assertDoesNotExist()
    }

    // ========== Chevron ==========

    /** Without the caller's hint there is no second icon, so nothing announces a destination. */
    @Test
    fun rowWithoutTheChevronAnnouncesNoDetailDestination() {
        renderRow(ONLINE_RNODE, Recorder())

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_view_details)).assertDoesNotExist()
    }

    /** With it, the chevron's description is the destination hint a screen reader announces. */
    @Test
    fun chevronAddsAnAnnouncedDetailDestination() {
        renderRow(ONLINE_RNODE, Recorder(), showChevron = true)

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_view_details)).assertIsDisplayed()
    }

    // ========== onClick ==========

    /**
     * `InterfacesCard` passes `onClick = null` for an online non-RNode interface (`IdentityScreen.kt:428`),
     * and then the row has no click target at all - not a target that does nothing.
     */
    @Test
    fun rowWithoutAnOnClickCallbackOffersNoClickTarget() {
        renderRow(OFFLINE_TCP, Recorder(), withClick = false)

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    /** With the callback the row is one click target, and tapping it (here via the name line) raises it once. */
    @Test
    fun tappingTheRowRaisesOnClickOnce() {
        val recorder = Recorder()
        renderRow(FAILED_RNODE, recorder)

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        composeRule.onNodeWithText(FAILED_RNODE.name).performClick()

        assertEquals(1, recorder.clicks)
    }

    // ========== Recomposition ==========

    /**
     * The announcement follows the [InterfaceInfo] the caller passes, inside one composition: the Identity
     * screen rebuilds this list from a live debug snapshot, and a row that kept its first render's icon would
     * keep saying "Online" for an interface that has since failed to restart.
     */
    @Test
    fun interfaceStateChangeMovesTheAnnouncementInsideOneComposition() {
        liveInfo.value = ONLINE_RNODE
        composeRule.setContent {
            MaterialTheme {
                InterfaceRow(iface = liveInfo.value)
            }
        }

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_online)).assertIsDisplayed()

        liveInfo.value = FAILED_RNODE

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_failed_details))
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_iface_online)).assertDoesNotExist()
    }

    // ========== Rig ==========

    private fun renderRow(
        iface: InterfaceInfo,
        recorder: Recorder,
        withClick: Boolean = true,
        showChevron: Boolean = false,
    ) {
        composeRule.setContent {
            MaterialTheme {
                InterfaceRow(
                    iface = iface,
                    onClick = if (withClick) {
                        { recorder.clicks++ }
                    } else {
                        null
                    },
                    showChevron = showChevron,
                )
            }
        }
        composeRule.waitForIdle()
    }

    companion object {
        private val ONLINE_RNODE = InterfaceInfo(name = "RNode E517", type = "RNodeInterface", online = true)

        private val FAILED_RNODE = ONLINE_RNODE.copy(online = false, error = "Failed to bind /dev/ttyUSB0")

        private val OFFLINE_TCP = InterfaceInfo(name = "Laptop Tunnel", type = "TCPClientInterface", online = false)
    }
}
