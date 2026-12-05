package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.slot
import io.mockk.verify
import network.columba.app.R
import network.columba.app.micron.MicronDocument
import network.columba.app.micron.MicronElement
import network.columba.app.micron.MicronLine
import network.columba.app.micron.MicronStyle
import network.columba.app.nomadnet.ImageLoadingMode
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.nomadnet.NomadNetShortcutSpec
import network.columba.app.viewmodel.NomadNetBrowserViewModel.BrowserState
import network.columba.app.viewmodel.NomadNetBrowserViewModel.RenderingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Layer B (interaction contract) for `NomadNetBrowserScreen`.
 *
 * The first block pins the two extracted menu composables in isolation. The second block pins the
 * screen itself — unpinned before issue 089 — over the rig's real ViewModels, so every callback and
 * guarded state is exercised through production wiring: a click's effect is asserted either on the
 * `RnsNomadnet` / `SettingsRepository` / `NomadNetPageCache` boundary or on the resulting
 * composition, never on a stubbed ViewModel method.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NomadNetBrowserScreenTest : NomadNetBrowserScreenHarness() {
    private val composeTestRule get() = composeRule

    @Test
    fun browserCloseSiteMenuItem_displaysCloseSiteText() {
        composeTestRule.setContent {
            val expanded = mutableStateOf(true)
            DropdownMenu(
                expanded = expanded.value,
                onDismissRequest = { expanded.value = false },
            ) {
                BrowserCloseSiteMenuItem(onCloseSite = {})
            }
        }

        composeTestRule.onNodeWithText(resText(R.string.nomadnet_close_site)).assertIsDisplayed()
    }

    @Test
    fun browserCloseSiteMenuItem_whenClicked_invokesOnCloseSiteExactlyOnce() {
        var calls = 0

        composeTestRule.setContent {
            val expanded = mutableStateOf(true)
            DropdownMenu(
                expanded = expanded.value,
                onDismissRequest = { expanded.value = false },
            ) {
                BrowserCloseSiteMenuItem(onCloseSite = { calls++ })
            }
        }

        composeTestRule.onNodeWithText(resText(R.string.nomadnet_close_site)).performClick()

        assertEquals(1, calls)
    }

    @Test
    fun browserCloseSiteMenuItem_doesNotRenderIdentifyToNodeText() {
        composeTestRule.setContent {
            val expanded = mutableStateOf(true)
            DropdownMenu(
                expanded = expanded.value,
                onDismissRequest = { expanded.value = false },
            ) {
                BrowserCloseSiteMenuItem(onCloseSite = {})
            }
        }

        composeTestRule.onNodeWithText("Identify to node").assertDoesNotExist()
        composeTestRule.onNodeWithText("Identify to Node").assertDoesNotExist()
    }

    @Test
    fun nomadNetAddToHomeScreenMenuItem_pinsTheDisplayedPage() {
        var pinned: NomadNetShortcutSpec? = null
        val page = loadedPage()

        composeTestRule.setContent {
            val expanded = mutableStateOf(true)
            DropdownMenu(
                expanded = expanded.value,
                onDismissRequest = { expanded.value = false },
            ) {
                NomadNetAddToHomeScreenMenuItem(
                    page = page,
                    onAddToHomeScreen = {
                        pinned = it
                        true
                    },
                    onUnsupportedLauncher = {},
                    onDismissMenu = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Add to home screen").performClick()

        val spec = requireNotNull(pinned)
        assertEquals(NODE_HASH, spec.nodeHash)
        // Label comes from the page heading, not the generic path.
        assertEquals("Columba Test Node", spec.shortLabel)
        // Link fields survive so the shortcut reopens the same var-bearing page.
        assertEquals(
            "nomadnetwork://$NODE_HASH:/page/forum/thread.mu`thread=how-to-rngit|cat=help",
            spec.deepLink,
        )
    }

    @Test
    fun nomadNetAddToHomeScreenMenuItem_reportsUnsupportedLauncher() {
        var unsupported = 0

        composeTestRule.setContent {
            val expanded = mutableStateOf(true)
            DropdownMenu(
                expanded = expanded.value,
                onDismissRequest = { expanded.value = false },
            ) {
                NomadNetAddToHomeScreenMenuItem(
                    page = loadedPage(),
                    onAddToHomeScreen = { false },
                    onUnsupportedLauncher = { unsupported++ },
                    onDismissMenu = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Add to home screen").performClick()

        assertEquals(1, unsupported)
    }

    // ── The screen itself (issue 089) ──

    @Test
    fun browserScreen_withNoInPageHistory_backActionInvokesOnBackClick() {
        var backClicks = 0
        stubCachedPage()
        renderBrowser(onBackClick = { backClicks++ })

        clickAction(resText(R.string.back))

        assertEquals(1, backClicks)
    }

    @Test
    fun browserScreen_afterInPageNavigation_backActionReturnsToTheEarlierPageInsteadOfLeaving() {
        var backClicks = 0
        stubCachedPage()
        stubCachedPage(path = ABOUT_PATH, source = ">About\n$ABOUT_CONTENT")
        renderBrowser(onBackClick = { backClicks++ })

        clickMicronLink("About")
        composeRule.onNodeWithText(ABOUT_CONTENT).assertIsDisplayed()

        clickAction(resText(R.string.back))

        assertEquals("in-page history must swallow Back", 0, backClicks)
        composeRule.onNodeWithText(INDEX_URL).assertIsDisplayed()
    }

    @Test
    fun browserScreen_closeSiteMenuItem_clearsTheSessionAndInvokesOnCloseSite() {
        var closeCalls = 0
        stubCachedPage()
        renderBrowser(onCloseSite = { closeCalls++ })

        clickAction(resText(R.string.nomadnet_menu_cd))
        clickMenuAction(resText(R.string.nomadnet_close_site))

        assertEquals(1, closeCalls)
        verify { pageCache.clearSession() }
        coVerify { settingsRepository.clearNomadNetLastNodeHash() }
        // Back at the empty browser: the title is showing again, no address bar.
        composeRule.onNodeWithText(resText(R.string.nomadnet_browser_title)).assertIsDisplayed()
        composeRule.onNodeWithText(INDEX_URL).assertDoesNotExist()
    }

    @Test
    fun browserScreen_withoutOnCloseSite_closeSiteMenuItemFallsBackToOnBackClick() {
        var backClicks = 0
        stubCachedPage()
        renderBrowser(onBackClick = { backClicks++ })

        clickAction(resText(R.string.nomadnet_menu_cd))
        clickMenuAction(resText(R.string.nomadnet_close_site))

        assertEquals(1, backClicks)
    }

    @Test
    fun browserScreen_lxmfLink_invokesOnOpenConversationWithTheDestinationHash() {
        val conversations = mutableListOf<String>()
        stubCachedPage()
        renderBrowser(onOpenConversation = { conversations.add(it) })

        clickMicronLink("Message host")

        composeRule.waitUntil(timeoutMillis = WAIT_UNTIL_MS) { conversations.isNotEmpty() }
        assertEquals(listOf(LXMF_HASH), conversations)
    }

    @Test
    fun browserScreen_failedLoad_retryReRequestsTheFailedPage() {
        val attempts = AtomicInteger()
        coEvery { protocol.requestNomadnetPage(any(), any(), any(), any()) } answers {
            val attempt = attempts.incrementAndGet()
            Result.failure(IOException(if (attempt == 1) "no route to node" else "still no route"))
        }
        renderBrowser(settleToIdle = false)

        awaitNode(hasText("no route to node"), "first load failure")
        clickText(resText(R.string.nomadnet_retry))
        awaitNode(hasText("still no route"), "failure text of the retried request")

        assertEquals(2, attempts.get())
    }

    @Test
    fun browserScreen_whileLoading_cancelEndsTheRequestAndReportsCancellation() {
        val cancels = AtomicInteger()
        coEvery { protocol.cancelNomadnetPageRequest() } answers { cancels.incrementAndGet() }
        renderBrowser(settleToIdle = false)

        awaitNode(hasText(resText(R.string.nomadnet_status_requesting_page)), "loading status")
        clickText(resText(R.string.cancel))

        awaitNode(hasText(resText(R.string.nomadnet_status_cancelled)), "cancelled state")
        composeRule.waitUntil(timeoutMillis = WAIT_UNTIL_MS) { cancels.get() > 0 }
        assertEquals(1, cancels.get())
    }

    @Test
    fun browserScreen_bookmarkAction_savesTheDisplayedPageUnderItsHeading() {
        stubCachedPage()
        renderBrowser()
        val labelSlot = slot<String>()

        clickAction(resText(R.string.nomadnet_bookmark_add_cd))

        coVerify { settingsRepository.toggleNomadNetSavedSite(NODE_HASH, INDEX_PATH, capture(labelSlot), null) }
        assertEquals("Test Node", labelSlot.captured)
    }

    @Test
    fun browserScreen_alreadySavedPage_bookmarkActionSwitchesToRemove() {
        stubCachedPage()
        renderBrowser()

        savedSitesFlow.value =
            listOf(NomadNetSavedSite(nodeHash = NODE_HASH, persistPath = INDEX_PATH, label = "Test Node", savedAt = 0L))

        // Removing a saved page is a repository write, and the action must follow the saved-sites
        // source rather than latch locally — so the stub drops the entry a real store would.
        coEvery { settingsRepository.toggleNomadNetSavedSite(NODE_HASH, INDEX_PATH, any(), null) } coAnswers {
            savedSitesFlow.value = emptyList()
            true
        }

        awaitNode(
            hasContentDescription(resText(R.string.nomadnet_bookmark_remove_cd)),
            "remove-saved action",
        )
        clickAction(resText(R.string.nomadnet_bookmark_remove_cd))

        coVerify { settingsRepository.toggleNomadNetSavedSite(NODE_HASH, INDEX_PATH, any(), null) }
        awaitNode(
            hasContentDescription(resText(R.string.nomadnet_bookmark_add_cd)),
            "add-saved action after the removal",
        )
        composeRule.onNodeWithContentDescription(resText(R.string.nomadnet_bookmark_add_cd)).assertExists()
    }

    @Test
    fun browserScreen_formFieldValue_reachesTheSubmittedRequest() {
        val submitted = AtomicReference<String?>()
        coEvery {
            protocol.requestNomadnetPage(NODE_HASH, SUBMIT_PATH, any(), any())
        } coAnswers {
            submitted.set(thirdArg())
            pageFetchGate.await()
        }
        stubCachedPage()
        renderBrowser(settleToIdle = false)

        composeRule.onNodeWithText(FIELD_DEFAULT).performTextInput("xyz")
        clickMicronLink("Submit")

        composeRule.waitUntil(timeoutMillis = WAIT_UNTIL_MS) { submitted.get() != null }
        // Cursor placement in the harness is not the contract; what must hold is that the body is
        // exactly the one form field, holding exactly the seeded preset plus the typed text.
        val body = org.json.JSONObject(submitted.get()!!)
        assertTrue(
            "the submitted body must carry the typed field value and nothing else, got $body",
            body.length() == 1 &&
                body.getString(FIELD_NAME) in setOf("xyz$FIELD_DEFAULT", "${FIELD_DEFAULT}xyz"),
        )
    }

    @Test
    fun browserScreen_identifyInProgress_identifyActionIsDisabled() {
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_identify_cd))
        clickText(resText(R.string.nomadnet_identify_button))

        composeRule
            .onNodeWithContentDescription(resText(R.string.nomadnet_identify_cd))
            .assertIsNotEnabled()
    }

    @Test
    fun browserScreen_identifyFailure_surfacesTheReasonAsASnackbar() {
        stubCachedPage()
        renderBrowser()
        identifyGate.complete(Result.failure(IOException("no identified link")))

        clickAction(resText(R.string.nomadnet_identify_cd))
        clickText(resText(R.string.nomadnet_identify_button))

        awaitNode(hasText("no identified link"), "identify failure snackbar")
        // A failed request must not leave the action stuck: clicking it again re-opens the dialog,
        // which a disabled IconButton would not do.
        clickAction(resText(R.string.nomadnet_identify_cd))
        awaitNode(hasText(resText(R.string.nomadnet_identify_dialog_title)), "identify dialog after failure")
    }

    @Test
    fun browserScreen_identifyDialogAlwaysToggle_persistsTheOptInForTheDisplayedNode() {
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_identify_cd))
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitForIdle()

        coVerify { settingsRepository.setNomadNetAutoIdentifyNode(NODE_HASH, true) }
        // The opt-in also confirms itself on screen: that snackbar is the observable half of the write.
        awaitNode(hasText(resText(R.string.nomadnet_auto_identify_enabled_snackbar)), "auto-identify snackbar")
        composeRule.onNodeWithText(resText(R.string.nomadnet_auto_identify_enabled_snackbar)).assertExists()
    }

    @Test
    fun browserScreen_imageLoadingMode_selectionPersistsAndGatesTheBulkActions() {
        // This pins the mode transition and its persistence, plus the menu shape around it. It does
        // NOT pin the positive half (manual mode offering `Load all images` / `Reload all images`):
        // for a page served from `NomadNetPageCache` the loader's `imageStates` stays empty even when
        // the source carries a block-level image (`` `(alt`w=40`:src/x.png) `` — the page renders and
        // the alt text is on screen, yet `hasPageImages` at NomadNetBrowserScreen.kt:614 is false), so
        // the two items cannot appear here. Getting that half needs a protocol-served fixture (or a
        // production fix); the harness could not establish it in this pass.
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_menu_cd))
        clickText(resText(R.string.nomadnet_images_manual))

        coVerify { settingsRepository.saveNomadNetImageLoadingMode(ImageLoadingMode.MANUAL.name) }

        // Re-opened: manual mode offers bulk load/reload only for a page that has images, and this
        // page has none — so those two items stay out of the menu.
        clickAction(resText(R.string.nomadnet_menu_cd))
        composeRule.onNodeWithText(resText(R.string.nomadnet_images_manual)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.nomadnet_load_all_images)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.nomadnet_reload_all_images)).assertDoesNotExist()
    }

    @Test
    fun browserScreen_renderingMode_choicePersistsAndReRendersTheBody() {
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_menu_cd))
        clickText(resText(R.string.nomadnet_rendering_proportional_wrap))

        coVerify { settingsRepository.saveNomadNetRenderingMode(RenderingMode.PROPORTIONAL_WRAP.name) }
        // Only that mode renders the wrapped lazy body (see the `wrapRenderingMode` golden), so the
        // screen really re-read the mode it just persisted.
        composeRule.onNode(hasScrollToIndexAction()).assertExists()
    }

    @Test
    fun browserScreen_menuWithoutLoadedPage_omitsPageSpecificActions() {
        renderBrowser(destinationHash = "")

        clickAction(resText(R.string.nomadnet_menu_cd))

        composeRule.onNodeWithText(resText(R.string.nomadnet_copy_url)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.nomadnet_add_to_home_screen)).assertDoesNotExist()
        // Closing the site is not page-specific: the tab home's Close Site must work from the prompt.
        composeRule.onNodeWithText(resText(R.string.nomadnet_close_site)).assertIsDisplayed()
    }

    private fun loadedPage() =
        BrowserState.PageLoaded(
            document =
                MicronDocument(
                    lines =
                        listOf(
                            MicronLine(
                                elements = listOf(MicronElement.Text("Columba Test Node", MicronStyle())),
                                isHeading = true,
                            ),
                        ),
                ),
            path = "/page/forum/thread.mu",
            nodeHash = NODE_HASH,
            fieldTokens = listOf("thread=how-to-rngit", "cat=help"),
        )

    private companion object {
        const val WAIT_UNTIL_MS = 2_000L
    }
}
