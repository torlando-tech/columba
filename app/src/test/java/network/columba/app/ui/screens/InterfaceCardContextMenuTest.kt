package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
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

/**
 * Layer B (interaction contract) for [InterfaceCardContextMenu]: Robolectric over the real production
 * composable (`InterfaceManagementScreen.kt:1037-1107`), with recorder lambdas for its four callbacks
 * (`onEdit`, `onDelete`, `onCopyConfig`, `onShareConfig`) plus `onDismiss`. The menu holds no state and reads
 * nothing from the environment, so the callbacks and the item set are its entire contract - and the item set
 * is conditional: `InterfaceManagementScreen.kt:419-430` passes the two config-export callbacks only when the
 * export text has been built, so both arms are characterized here rather than assumed.
 *
 * The destructive half matters most: Delete sits directly below Share config in the same column
 * (`:1090-1105`), so a crossed `onClick` in a `:ui` extraction would wipe an interface where the user meant
 * to copy its config. Each item is therefore tapped and its own sink asserted to have fired exactly once
 * while every other sink stayed silent.
 *
 * `expanded = false` renders nothing at all, which is what makes the caller's
 * `contextMenuInterface?.id == iface.id` gating (`:414`) safe with six cards on screen.
 *
 * Dismissal: production hands `onDismiss` to `DropdownMenu(onDismissRequest = ...)` and never invokes it
 * itself - tapping an item leaves the menu open for the caller (`tappingAnItemLeavesTheMenuOpenForTheCaller`)
 * and the outside-touch route into `onDismissRequest` is PopupWindow behaviour Robolectric does not route to
 * the host window, so no test here pretends to exercise it. The caller closing the menu is
 * `InterfaceManagementScreen.kt`'s own state, out of this composable's scope.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceCardContextMenuTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context = ApplicationProvider.getApplicationContext()

    // Resolved per instance: Robolectric's application object exists only once the sandbox is up, which is
    // after the test class has been loaded into it.
    private val editLabel = context.getString(R.string.edit_interface)
    private val copyLabel = context.getString(R.string.copy_interface_config)
    private val shareLabel = context.getString(R.string.share_interface_config)
    private val deleteLabel = context.getString(R.string.delete_interface)

    /**
     * Every click target the expanded menu publishes, counted rather than matched by label: a fifth row
     * wearing a label this file has never heard of still fails the counts, which the label-matched matcher
     * could not see. The per-row `onNodeWithText` assertions in each test keep naming which rows are
     * expected, so this widens the check without loosening what it means.
     */
    private val anyItem: SemanticsMatcher = hasClickAction()

    private class Recorder {
        var dismiss = 0
        var edit = 0
        var delete = 0
        var copyConfig = 0
        var shareConfig = 0
    }

    // ========== Item set ==========

    /** `expanded = false` composes no items, so the caller can render one menu per card harmlessly. */
    @Test
    fun collapsedMenuRendersNoItemsAtAll() {
        render(expanded = false, recorder = Recorder())

        composeRule.onAllNodes(anyItem).assertCountEquals(0)
    }

    /**
     * The default call shape (`onCopyConfig`/`onShareConfig` left at their `null` defaults, `:1042-1043`)
     * offers exactly Edit and Delete - no inert export rows.
     */
    @Test
    fun menuWithoutConfigCallbacksOffersEditAndDeleteOnly() {
        render(expanded = true, recorder = Recorder())

        editItem().assertIsDisplayed()
        deleteItem().assertIsDisplayed()
        composeRule.onNodeWithText(copyLabel).assertDoesNotExist()
        composeRule.onNodeWithText(shareLabel).assertDoesNotExist()
        composeRule.onAllNodes(anyItem).assertCountEquals(2)
    }

    /** With both export callbacks supplied the menu grows to exactly four rows, in the production order. */
    @Test
    fun menuWithBothConfigCallbacksOffersFourItemsAndNoPlaceholderRows() {
        render(expanded = true, recorder = Recorder(), withCopy = true, withShare = true)

        editItem().assertIsDisplayed()
        composeRule.onNodeWithText(copyLabel).assertIsDisplayed()
        composeRule.onNodeWithText(shareLabel).assertIsDisplayed()
        deleteItem().assertIsDisplayed()
        composeRule.onAllNodes(anyItem).assertCountEquals(4)
    }

    /** Each callback is independently optional: copy alone must not drag the share row in, or vice versa. */
    @Test
    fun copyCallbackAloneAddsOnlyTheCopyRow() {
        render(expanded = true, recorder = Recorder(), withCopy = true)

        composeRule.onNodeWithText(copyLabel).assertIsDisplayed()
        composeRule.onNodeWithText(shareLabel).assertDoesNotExist()
        composeRule.onAllNodes(anyItem).assertCountEquals(3)
    }

    /** Mirror of the previous test, so neither optional row can be gated on the wrong parameter. */
    @Test
    fun shareCallbackAloneAddsOnlyTheShareRow() {
        render(expanded = true, recorder = Recorder(), withShare = true)

        composeRule.onNodeWithText(shareLabel).assertIsDisplayed()
        composeRule.onNodeWithText(copyLabel).assertDoesNotExist()
        composeRule.onAllNodes(anyItem).assertCountEquals(3)
    }

    // ========== Callbacks ==========

    /**
     * Edit routes to the type-appropriate wizard in the caller
     * (`InterfaceManagementScreen.kt:415-421`); the menu's job is to raise exactly that one callback.
     */
    @Test
    fun editItemClickRaisesOnlyOnEdit() {
        val recorder = Recorder()
        render(expanded = true, recorder = recorder, withCopy = true, withShare = true)

        editItem().performClick()

        assertEquals(1, recorder.edit)
        assertEquals(0, recorder.delete + recorder.copyConfig + recorder.shareConfig + recorder.dismiss)
    }

    /**
     * The destructive row. Directly below the config-export rows, so this is where a cross-wired `onClick`
     * would cost the user an interface.
     */
    @Test
    fun deleteItemClickRaisesOnlyOnDelete() {
        val recorder = Recorder()
        render(expanded = true, recorder = recorder, withCopy = true, withShare = true)

        deleteItem().performClick()

        assertEquals(1, recorder.delete)
        assertEquals(0, recorder.edit + recorder.copyConfig + recorder.shareConfig + recorder.dismiss)
    }

    @Test
    fun copyConfigItemClickRaisesOnlyOnCopyConfig() {
        val recorder = Recorder()
        render(expanded = true, recorder = recorder, withCopy = true, withShare = true)

        composeRule.onNodeWithText(copyLabel).performClick()

        assertEquals(1, recorder.copyConfig)
        assertEquals(0, recorder.edit + recorder.delete + recorder.shareConfig + recorder.dismiss)
    }

    @Test
    fun shareConfigItemClickRaisesOnlyOnShareConfig() {
        val recorder = Recorder()
        render(expanded = true, recorder = recorder, withCopy = true, withShare = true)

        composeRule.onNodeWithText(shareLabel).performClick()

        assertEquals(1, recorder.shareConfig)
        assertEquals(0, recorder.edit + recorder.delete + recorder.copyConfig + recorder.dismiss)
    }

    /**
     * Tapping an item does not close the menu: `onDismiss` is wired only to `DropdownMenu`'s
     * `onDismissRequest` (`:1047`), and the caller clears its selection inside its own callbacks
     * (`InterfaceManagementScreen.kt:416-418`). A menu that dismissed itself would be harmless here but
     * would hide the fact that the caller's dismissal half is load-bearing, so it is characterized as-is.
     */
    @Test
    fun tappingAnItemLeavesTheMenuOpenForTheCallerToDismiss() {
        val recorder = Recorder()
        render(expanded = true, recorder = recorder)

        editItem().performClick()

        assertEquals(1, recorder.edit)
        assertEquals(0, recorder.dismiss)
        composeRule.onAllNodes(anyItem).assertCountEquals(2)
    }

    // ========== Rig ==========

    private fun render(
        expanded: Boolean,
        recorder: Recorder,
        withCopy: Boolean = false,
        withShare: Boolean = false,
    ) {
        composeRule.setContent {
            MaterialTheme {
                InterfaceCardContextMenu(
                    expanded = expanded,
                    onDismiss = { recorder.dismiss++ },
                    onEdit = { recorder.edit++ },
                    onDelete = { recorder.delete++ },
                    onCopyConfig = if (withCopy) {
                        { recorder.copyConfig++ }
                    } else {
                        null
                    },
                    onShareConfig = if (withShare) {
                        { recorder.shareConfig++ }
                    } else {
                        null
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun editItem() = composeRule.onNodeWithText(editLabel)

    private fun deleteItem() = composeRule.onNodeWithText(deleteLabel)
}
