package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (interaction contract) for [BlockUserDialog], mounted alone rather than through
 * `AnnounceDetailScreen` or `ChatsScreen` (issue 158, `plan-harness.md` §1).
 *
 * The dialog owns two options and hands them back as a pair, so the pair is pinned by
 * distinguishable state: ticking only the first option must yield `(true, false)`, which is what
 * catches the two arguments being swapped at the call site. Which checkbox is which is proven
 * inside the set rather than assumed — the deferred transport warning is derived from
 * `blackholeEnabled`, so the test that shows it establishes the second node, and the `(true,
 * false)` result then identifies the first. `isTransportEnabled` gates only that warning: the
 * block itself is accepted either way. Cancel and `onDismissRequest` (system back) block nobody.
 *
 * The option labels are not clickable, so the checkboxes are addressed positionally in the tree
 * and each flip is verified before the callback is read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BlockUserDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val blocks = mutableListOf<Pair<Boolean, Boolean>>()
    private var refuseCount = 0

    @Test
    fun openingTheDialog_namesThePeerAndOffersBothOptionsUnticked() {
        mount(isTransportEnabled = false)

        composeRule.onNodeWithText(resText(R.string.chats_block_title, PEER)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.chats_block_delete_messages)).assertExists()
        composeRule.onNodeWithText(resText(R.string.chats_block_blackhole)).assertExists()
        composeRule.onAllNodes(isToggleable())[0].assertIsOff()
        composeRule.onAllNodes(isToggleable())[1].assertIsOff()
        composeRule.onNodeWithText(resText(R.string.chats_block_transport_disabled)).assertDoesNotExist()
    }

    @Test
    fun blockingAnUntouchedDialog_passesNeitherOption() {
        mount(isTransportEnabled = true)

        composeRule.onNodeWithText(resText(R.string.chats_block_confirm)).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(false to false), blocks)
    }

    @Test
    fun tickingTheFirstOptionOnly_passesDeleteMessagesTrueAndBlackholeFalse() {
        mount(isTransportEnabled = true)
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.onAllNodes(isToggleable())[0].assertIsOn()

        composeRule.onNodeWithText(resText(R.string.chats_block_confirm)).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the two flags are distinct actions; swapping them deletes messages the user " +
                "left, or relays announces they asked to blackhole",
            listOf(true to false),
            blocks,
        )
    }

    @Test
    fun tickingBlackholeWhileTransportRuns_needsNoDeferredWarning() {
        mount(isTransportEnabled = true)
        composeRule.onAllNodes(isToggleable())[1].performClick()
        composeRule.onAllNodes(isToggleable())[1].assertIsOn()

        composeRule.onNodeWithText(resText(R.string.chats_block_transport_disabled)).assertDoesNotExist()
    }

    @Test
    fun tickingBlackholeWithTransportOff_warnsThatItTakesEffectLater() {
        mount(isTransportEnabled = false)
        composeRule.onAllNodes(isToggleable())[1].performClick()
        composeRule.onAllNodes(isToggleable())[1].assertIsOn()

        composeRule
            .onNodeWithText(resText(R.string.chats_block_transport_disabled))
            .assertExists()
    }

    @Test
    fun tickingBothOptionsThenUntickingThem_passesFalseAgain() {
        mount(isTransportEnabled = true)
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.onAllNodes(isToggleable())[1].performClick()
        composeRule.onAllNodes(isToggleable())[0].assertIsOn()
        composeRule.onAllNodes(isToggleable())[1].assertIsOn()
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.onAllNodes(isToggleable())[1].performClick()

        composeRule.onAllNodes(isToggleable())[0].assertIsOff()
        composeRule.onAllNodes(isToggleable())[1].assertIsOff()
        composeRule.onNodeWithText(resText(R.string.chats_block_confirm)).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(false to false), blocks)
    }

    @Test
    fun cancelButton_blocksNobody() {
        mount(isTransportEnabled = true)
        composeRule.onAllNodes(isToggleable())[1].performClick()

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()
        composeRule.waitForIdle()

        assertEquals(emptyList<Pair<Boolean, Boolean>>(), blocks)
        assertEquals(1, refuseCount)
    }

    @Test
    fun systemBackPress_blocksNobody() {
        mount(isTransportEnabled = true)
        val dialogWindow =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the dialog must own a platform window"
            }

        dialogWindow.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(emptyList<Pair<Boolean, Boolean>>(), blocks)
        assertEquals(1, refuseCount)
    }

    private fun mount(isTransportEnabled: Boolean) {
        composeRule.setContent {
            MaterialTheme {
                BlockUserDialog(
                    peerName = PEER,
                    isTransportEnabled = isTransportEnabled,
                    onConfirm = { deleteMessages, blackholeEnabled ->
                        blocks += deleteMessages to blackholeEnabled
                    },
                    onDismiss = { refuseCount++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private companion object {
        const val PEER = "Milo"
    }
}
