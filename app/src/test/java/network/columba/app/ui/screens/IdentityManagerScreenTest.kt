package network.columba.app.ui.screens

import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.IdentityManagerUiState
import network.columba.app.viewmodel.IdentityManagerViewModel
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for [IdentityManagerScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §5):
 * the callback contract and every guarded path, rendered against a ViewModel seam pinned to
 * identities that exercise both `isActive` menu branches and both last-used label branches.
 *
 * [IdentityManagerScreenExportTest] already pins the two document-picker fallbacks (Sentry
 * COLUMBA-EG), so nothing here re-covers them; this file owns create / switch / rename /
 * delete / export / paste-key plus the transient UI states. Each guard is its own case, so
 * dropping one conjunct turns a test red instead of leaving the suite green (the greploop P2
 * lesson from issue 071).
 *
 * Cards are addressed as "clickable node whose merged text carries this name": an
 * `ElevatedCard(onClick = …)` merges its descendants, so the row's `Text` nodes are not the
 * click target and an exact-text lookup of the display name alone is not stable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityManagerScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val identitiesFlow = MutableStateFlow<List<LocalIdentityEntity>>(emptyList())
    private val activeIdentityFlow = MutableStateFlow<LocalIdentityEntity?>(null)
    private val uiStateFlow = MutableStateFlow<IdentityManagerUiState>(IdentityManagerUiState.Idle)

    private val viewModel = mockk<IdentityManagerViewModel>()

    private fun render(
        identities: List<LocalIdentityEntity> = IDENTITIES,
        active: LocalIdentityEntity? = HOME,
        uiState: IdentityManagerUiState = IdentityManagerUiState.Idle,
        prefilledBase32Key: String? = null,
        onNavigateBack: () -> Unit = {},
        windowHeightDp: Int? = 800,
    ) {
        identitiesFlow.value = identities
        activeIdentityFlow.value = active
        uiStateFlow.value = uiState
        every { viewModel.identities } returns identitiesFlow
        every { viewModel.activeIdentity } returns activeIdentityFlow
        every { viewModel.uiState } returns uiStateFlow
        every { viewModel.resetUiState() } just Runs
        composeRule.setContent {
            MaterialTheme {
                val screen: @Composable () -> Unit = {
                    IdentityManagerScreen(
                        onNavigateBack = onNavigateBack,
                        prefilledBase32Key = prefilledBase32Key,
                        viewModel = viewModel,
                    )
                }
                // Frame choice per plan §2.1 note 4. The tall frame is for interactions that need
                // a lower row: at the default ~470x320dp host viewport the third card sits on the
                // bottom edge and an overflow menu anchored there composes no items. It must not be
                // used for the transient snackbar states: the frame is centred in the host
                // viewport, so content near its bottom edge is clipped there and assertIsDisplayed
                // would fail a snackbar that is genuinely shown.
                val height = windowHeightDp
                if (height == null) {
                    screen()
                } else {
                    withWindowHeightDp(height) { screen() }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun cardOf(identity: LocalIdentityEntity) =
        composeRule
            .onAllNodes(hasClickAction() and hasText(identity.displayName, substring = true))
            .onFirst()

    /** Opens the overflow menu of the card at [index]; the lists used here are short enough that every row is composed. */
    private fun openMenu(index: Int) {
        composeRule.onAllNodesWithContentDescription("More options")[index].performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `top bar back action is the navigation callback`() {
        var navigated = 0
        render(onNavigateBack = { navigated++ })
        composeRule.onNodeWithContentDescription("Navigate back").performClick()
        assertEquals(1, navigated)
    }

    @Test
    fun `floating action button opens the create dialog`() {
        render()
        composeRule.onNodeWithContentDescription("Create identity").performClick()
        composeRule
            .onNodeWithText("Enter a display name for this identity. You can use this to manage different personas or use cases.")
            .assertIsDisplayed()
    }

    @Test
    fun `create is disabled until a display name is typed`() {
        render()
        composeRule.onNodeWithContentDescription("Create identity").performClick()
        composeRule.onNodeWithText("CREATE").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("   ")
        composeRule.onNodeWithText("CREATE").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("Field Node")
        composeRule.onNodeWithText("CREATE").assertIsEnabled()
    }

    @Test
    fun `creating an identity reports the typed name and closes the dialog`() {
        every { viewModel.createNewIdentity("Field Node") } just Runs
        render()
        composeRule.onNodeWithContentDescription("Create identity").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("Field Node")
        composeRule.onNodeWithText("CREATE").performClick()
        verify(exactly = 1) { viewModel.createNewIdentity("Field Node") }
        composeRule
            .onNodeWithText("Enter a display name for this identity. You can use this to manage different personas or use cases.")
            .assertDoesNotExist()
    }

    @Test
    fun `empty state entry points each open their own dialog`() {
        render(identities = emptyList(), active = null)
        composeRule.onNodeWithText("No Identities Yet").assertIsDisplayed()

        composeRule.onNodeWithText("Create New Identity").performClick()
        composeRule
            .onNodeWithText("Enter a display name for this identity. You can use this to manage different personas or use cases.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("CANCEL").performClick()
        composeRule
            .onNodeWithText("Enter a display name for this identity. You can use this to manage different personas or use cases.")
            .assertDoesNotExist()

        composeRule.onNodeWithText("Import from File").performClick()
        composeRule.onNodeWithText("Choose how to import your identity:").assertIsDisplayed()
        composeRule.onNodeWithText("Paste Base32 Key").performClick()
        composeRule
            .onNodeWithText("Paste a Base32-encoded identity key (e.g., from Sideband).")
            .assertIsDisplayed()
        composeRule.onNodeWithText("CANCEL").performClick()
        composeRule
            .onNodeWithText("Paste a Base32-encoded identity key (e.g., from Sideband).")
            .assertDoesNotExist()

        composeRule.onNodeWithText("Paste Key").performClick()
        composeRule
            .onNodeWithText("Paste a Base32-encoded identity key (e.g., from Sideband).")
            .assertIsDisplayed()
        composeRule.onNodeWithText("CANCEL").performClick()
        composeRule
            .onNodeWithText("Paste a Base32-encoded identity key (e.g., from Sideband).")
            .assertDoesNotExist()
    }

    @Test
    fun `top bar import action opens the same import chooser`() {
        render()
        composeRule.onNodeWithContentDescription("Import identity").performClick()
        composeRule.onNodeWithText("From Identity File").assertIsDisplayed()
        composeRule.onNodeWithText("From Sideband Backup").assertIsDisplayed()
    }

    @Test
    fun `tapping the active card does not offer a switch`() {
        render()
        cardOf(HOME).performClick()
        composeRule.onNodeWithText("Switch Identity?").assertDoesNotExist()
        verify(exactly = 0) { viewModel.switchToIdentity(any()) }
    }

    @Test
    fun `tapping an inactive card offers the switch naming both identities`() {
        render()
        cardOf(WORK).performClick()
        composeRule.onNodeWithText("Switch Identity?").assertIsDisplayed()
        composeRule.onNodeWithText("Switching to \"Work Node\" will restart the network service.").assertIsDisplayed()
        composeRule.onNodeWithText("Current: Home Node").assertIsDisplayed()
        composeRule.onNodeWithText("New: Work Node").assertIsDisplayed()
    }

    @Test
    fun `confirming the switch asks for that identity hash only`() {
        every { viewModel.switchToIdentity(WORK.identityHash) } just Runs
        render()
        cardOf(WORK).performClick()
        composeRule.onNodeWithText("SWITCH").performClick()
        verify(exactly = 1) { viewModel.switchToIdentity(WORK.identityHash) }
        verify(exactly = 0) { viewModel.switchToIdentity(HOME.identityHash) }
        composeRule.onNodeWithText("Switch Identity?").assertDoesNotExist()
    }

    @Test
    fun `cancelling the switch asks for nothing`() {
        render()
        cardOf(WORK).performClick()
        composeRule.onNodeWithText("CANCEL").performClick()
        composeRule.onNodeWithText("Switch Identity?").assertDoesNotExist()
        verify(exactly = 0) { viewModel.switchToIdentity(any()) }
    }

    @Test
    fun `the active card menu offers neither switch nor delete`() {
        render(identities = listOf(HOME))
        openMenu(0)
        composeRule.onNodeWithText("Rename").assertIsDisplayed()
        composeRule.onNodeWithText("Export as File").assertIsDisplayed()
        composeRule.onNodeWithText("Copy Key as Text").assertIsDisplayed()
        composeRule.onNodeWithText("Switch to").assertDoesNotExist()
        composeRule.onNodeWithText("Delete").assertDoesNotExist()
    }

    @Test
    fun `an inactive card menu offers switch and delete`() {
        render(identities = listOf(WORK))
        openMenu(0)
        composeRule.onNodeWithText("Switch to").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").assertIsDisplayed()
    }

    @Test
    fun `deleting asks for confirmation naming the identity and its losses`() {
        render(identities = listOf(WORK))
        openMenu(0)
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete Identity?").assertIsDisplayed()
        composeRule.onNodeWithText("This action cannot be undone").assertIsDisplayed()
        composeRule.onNodeWithText("Deleting \"Work Node\" will permanently remove:").assertIsDisplayed()
    }

    @Test
    fun `confirming the deletion asks for exactly that identity`() {
        every { viewModel.deleteIdentity(WORK.identityHash) } just Runs
        render(identities = listOf(WORK))
        openMenu(0)
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("DELETE").performClick()
        verify(exactly = 1) { viewModel.deleteIdentity(WORK.identityHash) }
        verify(exactly = 0) { viewModel.deleteIdentity(HOME.identityHash) }
        composeRule.onNodeWithText("Delete Identity?").assertDoesNotExist()
    }

    @Test
    fun `cancelling the deletion asks for nothing`() {
        render(identities = listOf(WORK))
        openMenu(0)
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("CANCEL").performClick()
        composeRule.onNodeWithText("Delete Identity?").assertDoesNotExist()
        verify(exactly = 0) { viewModel.deleteIdentity(any()) }
    }

    @Test
    fun `rename save needs a different non-blank name and then reports it`() {
        every { viewModel.renameIdentity(WORK.identityHash, "Field Node") } just Runs
        render(identities = listOf(WORK))
        openMenu(0)
        composeRule.onNodeWithText("Rename").performClick()
        composeRule.onNodeWithText("Rename Identity").assertIsDisplayed()
        composeRule.onNodeWithText("Identity: ${WORK.identityHash.take(16)}...").assertIsDisplayed()
        composeRule.onNodeWithText("SAVE").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextClearance()
        composeRule.onNodeWithText("SAVE").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("Field Node")
        composeRule.onNodeWithText("SAVE").assertIsEnabled()
        composeRule.onNodeWithText("SAVE").performClick()
        verify(exactly = 1) { viewModel.renameIdentity(WORK.identityHash, "Field Node") }
    }

    @Test
    fun `export as file is asked for the tapped identity`() {
        every { viewModel.requestExport(any(), any(), any()) } just Runs
        render()
        openMenu(2)
        composeRule.onNodeWithText("Export as File").performClick()
        verify(exactly = 1) { viewModel.requestExport(ANON.identityHash, ANON.filePath, asText = false) }
        verify(exactly = 0) { viewModel.requestExport(WORK.identityHash, WORK.filePath, asText = false) }
        // the tapped card's menu is gone, so the request came from ANON's row
        composeRule.onNodeWithText("Export as File").assertDoesNotExist()
    }

    @Test
    fun `copy key as text is asked for the tapped identity`() {
        every { viewModel.requestExport(any(), any(), any()) } just Runs
        render()
        openMenu(2)
        composeRule.onNodeWithText("Copy Key as Text").performClick()
        verify(exactly = 1) { viewModel.requestExport(ANON.identityHash, ANON.filePath, asText = true) }
        verify(exactly = 0) { viewModel.requestExport(WORK.identityHash, WORK.filePath, asText = true) }
        // the tapped card's menu is gone, so the request came from ANON's row
        composeRule.onNodeWithText("Copy Key as Text").assertDoesNotExist()
    }

    @Test
    fun `a duplicated identity hash renders one card`() {
        render(identities = listOf(HOME, WORK, WORK, ANON))
        composeRule
            .onAllNodes(hasClickAction() and hasText(WORK.displayName, substring = true))
            .assertCountEquals(1)
    }

    @Test
    fun `paste key import needs both a key and a display name`() {
        every { viewModel.importIdentityFromBase32("GEZGDERY7GNXMRPC", "Pasted Node") } just Runs
        render()
        composeRule.onNodeWithContentDescription("Paste key").performClick()
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("GEZGDERY7GNXMRPC")
        composeRule.onNodeWithText("IMPORT").assertIsNotEnabled()
        fields[1].performTextInput("Pasted Node")
        composeRule.onNodeWithText("IMPORT").assertIsEnabled()
        composeRule.onNodeWithText("IMPORT").performClick()
        verify(exactly = 1) { viewModel.importIdentityFromBase32("GEZGDERY7GNXMRPC", "Pasted Node") }
    }

    @Test
    fun `paste key import stays disabled while the key is blank`() {
        render()
        composeRule.onNodeWithContentDescription("Paste key").performClick()
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("   ")
        fields[1].performTextInput("Pasted Node")
        composeRule.onNodeWithText("IMPORT").assertIsNotEnabled()
        fields[0].performTextClearance()
        fields[0].performTextInput("GEZGDERY7GNXMRPC")
        composeRule.onNodeWithText("IMPORT").assertIsEnabled()
    }

    @Test
    fun `a prefilled key opens the paste dialog with the key but still needs a name`() {
        render(prefilledBase32Key = "GEZGDERY7GNXMRPC")
        composeRule
            .onNodeWithText("Paste a Base32-encoded identity key (e.g., from Sideband).")
            .assertIsDisplayed()
        composeRule.onNodeWithText("GEZGDERY7GNXMRPC").assertIsDisplayed()
        composeRule.onNodeWithText("IMPORT").assertIsNotEnabled()
    }

    @Test
    fun `a loading state blocks with no way to dismiss it`() {
        composeRule.mainClock.autoAdvance = false
        render(uiState = IdentityManagerUiState.Loading(UiMessage.Raw("Switching identities")), windowHeightDp = null)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("Switching identities").assertIsDisplayed()
        composeRule.onNodeWithText("Restarting network service...").assertIsDisplayed()
        composeRule.onNodeWithText("This may take a few seconds").assertIsDisplayed()
        composeRule.onNodeWithText("CANCEL").assertDoesNotExist()
    }

    @Test
    fun `a success message is surfaced and then reset by the screen`() {
        composeRule.mainClock.autoAdvance = false
        render(uiState = IdentityManagerUiState.Success(UiMessage.Raw("Identity created")), windowHeightDp = null)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("Identity created").assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(6_000)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        verify(exactly = 1) { viewModel.resetUiState() }
    }

    @Test
    fun `an error message is surfaced and then reset by the screen`() {
        composeRule.mainClock.autoAdvance = false
        render(uiState = IdentityManagerUiState.Error(UiMessage.Raw("Import failed: bad key")), windowHeightDp = null)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("Import failed: bad key").assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(6_000)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        verify(exactly = 1) { viewModel.resetUiState() }
    }

    @Test
    fun `a text export shows the key with copy and share until dismissed`() {
        render(uiState = IdentityManagerUiState.ExportTextReady("GEZGDERY7GNXMRPC2ZRW"))
        composeRule.onNodeWithText("Identity Key").assertIsDisplayed()
        composeRule
            .onNodeWithText("This key can be imported in Sideband or another Columba instance.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("GEZGDERY7GNXMRPC2ZRW").assertIsDisplayed()

        // Copy puts exactly the displayed key on the system clipboard.
        composeRule.onNodeWithText("Copy").performClick()
        val hostActivity =
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                .first() as Activity
        val clipboard = hostActivity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(
            "GEZGDERY7GNXMRPC2ZRW",
            clipboard.primaryClip?.getItemAt(0)?.text?.toString(),
        )

        // Share hands the chooser a text/plain SEND carrying the same key.
        composeRule.onNodeWithText("Share").performClick()
        val chooser = shadowOf(hostActivity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser?.action)
        val shareIntent = chooser?.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertEquals(Intent.ACTION_SEND, shareIntent?.action)
        assertEquals("text/plain", shareIntent?.type)
        assertEquals("GEZGDERY7GNXMRPC2ZRW", shareIntent?.getStringExtra(Intent.EXTRA_TEXT))

        composeRule.onNodeWithText("DONE").performClick()
        composeRule.onNodeWithText("Identity Key").assertDoesNotExist()
    }

    companion object {
        private val HOME =
            LocalIdentityEntity(
                identityHash = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
                displayName = "Home Node",
                destinationHash = "0f1e2d3c4b5a697887695a4b3c2d1e0f",
                filePath = "/data/user/0/network.columba.app/files/identities/home.identity",
                createdTimestamp = 1735689600000L,
                lastUsedTimestamp = 1764601200000L,
                isActive = true,
            )

        private val WORK =
            LocalIdentityEntity(
                identityHash = "0badc0ffee0ddf00d123456789abcdef",
                displayName = "Work Node",
                destinationHash = "1f1e2d3c4b5a697887695a4b3c2d1e0f",
                filePath = "/data/user/0/network.columba.app/files/identities/work.identity",
                createdTimestamp = 1738368000000L,
                lastUsedTimestamp = 0L,
                isActive = false,
            )

        private val ANON =
            LocalIdentityEntity(
                identityHash = "cafebabe0123456789abcdef01234567",
                displayName = "Anonymous",
                destinationHash = "2f1e2d3c4b5a697887695a4b3c2d1e0f",
                filePath = "/data/user/0/network.columba.app/files/identities/anon.identity",
                createdTimestamp = 1740787200000L,
                lastUsedTimestamp = 0L,
                isActive = false,
            )

        private val IDENTITIES = listOf(HOME, WORK, ANON)
    }
}
