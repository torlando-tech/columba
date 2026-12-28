package network.columba.app.ui.screens
import android.app.Application
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import network.columba.app.ui.R
import network.columba.app.micron.MicronDocument
import network.columba.app.micron.MicronElement
import network.columba.app.micron.MicronLine
import network.columba.app.micron.MicronStyle
import network.columba.app.nomadnet.ImageLoadingMode
import network.columba.app.nomadnet.NomadNetShortcutSpec
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.BrowserState
import network.columba.app.viewmodel.RenderingMode
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [NomadNetBrowserScreen] (issue 089), fixture-driven: the screen takes state +
 * callbacks only, so every interaction records the action it fires and the state holders model
 * the ViewModel responses a real session produces. The ViewModel-internal half of a flow (page
 * history transitions, session clearing, repository writes) is pinned by
 * `NomadNetBrowserViewModelTest` in :app; what is characterized here is that the screen renders
 * the state it is handed and routes every user action to exactly the right callback.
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
        // The toolbar always asks in-page history first; with none, history answers no and the
        // screen leaves.
        assertEquals(1, goBackCalls.size)
    }

    @Test
    fun browserScreen_withInPageHistory_backActionDrivesHistoryInsteadOfLeaving() {
        var backClicks = 0
        stubCachedPage()
        canGoBackFlow.value = true
        renderBrowser(onBackClick = { backClicks++ })

        clickAction(resText(R.string.back))

        assertEquals("in-page history must swallow Back", 0, backClicks)
        assertEquals(1, goBackCalls.size)
    }

    @Test
    fun browserScreen_closeSiteMenuItem_invokesTheCloseSiteActionOnce() {
        stubCachedPage()
        var closeSiteDismissals = 0
        renderBrowser(onCloseSite = { closeSiteDismissals++ })

        clickAction(resText(R.string.nomadnet_menu_cd))
        clickMenuAction(resText(R.string.nomadnet_close_site))

        assertEquals(1, closeSiteCalls.size)
        // the menu action must also dismiss the site UI, not only run the action
        assertEquals("onCloseSite must fire exactly once", 1, closeSiteDismissals)
        // Back at the empty browser: the title is showing again, no address bar.
        composeTestRule.onNodeWithText(resText(R.string.nomadnet_browser_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(INDEX_URL).assertDoesNotExist()
    }

    @Test
    fun browserScreen_withoutOnCloseSite_closeSiteMenuItemFallsBackToOnBackClick() {
        var backClicks = 0
        stubCachedPage()
        renderBrowser(onBackClick = { backClicks++ })

        clickAction(resText(R.string.nomadnet_menu_cd))
        clickMenuAction(resText(R.string.nomadnet_close_site))

        assertEquals(1, backClicks)
        assertEquals(1, closeSiteCalls.size)
    }

    @Test
    fun browserScreen_lxmfLink_invokesOnOpenConversationWithTheDestinationHash() {
        val conversations = mutableListOf<String>()
        stubCachedPage()
        renderBrowser(onOpenConversation = { conversations.add(it) })

        clickMicronLink("Message host")

        assertEquals(listOf(LXMF_HASH), conversations)
        // The screen hands the lxmf destination to the navigation action; the ViewModel answers
        // with a conversation event instead of a page load, so no page navigation is recorded.
        assertEquals(listOf("lxmf@$LXMF_HASH" to emptyList<String>()), navigateToLinkCalls)
    }

    @Test
    fun browserScreen_httpLink_invokesOnOpenUrlWithTheDestination() {
        val opened = mutableListOf<String>()
        stubCachedPage(source = "`[Open site`http://example.com]")
        renderBrowser(onOpenUrl = { opened.add(it) })

        clickMicronLink("Open site")

        assertEquals(listOf("http://example.com"), opened)
        // The screen hands the http destination to the navigation action; the ViewModel answers
        // with an OpenUrl event instead of a page load, so no page navigation is recorded.
        assertEquals(listOf("http://example.com" to emptyList<String>()), navigateToLinkCalls)
    }

    @Test
    fun browserScreen_failedLoad_retryReRequestsTheFailedPage() {
        stubCachedPage(source = "")
        browserStateFlow.value = BrowserState.Error(UiMessage.Raw("no route to node"))
        renderBrowser(settleToIdle = false)

        awaitNode(hasText("no route to node"), "first load failure")
        clickText(resText(R.string.nomadnet_retry))
        assertEquals(1, retryCalls.size)

        // The retried request lands on a different transport failure: the state holder is the
        // ViewModel's stand-in, so the new message renders.
        browserStateFlow.value = BrowserState.Error(UiMessage.Raw("still no route"))
        awaitNode(hasText("still no route"), "failure text of the retried request")
    }

    @Test
    fun browserScreen_whileLoading_cancelEndsTheRequest() {
        stubCachedPage(source = "")
        browserStateFlow.value = BrowserState.Loading(UiMessage.Text(R.string.nomadnet_status_requesting_page))
        renderBrowser(settleToIdle = false)

        awaitNode(hasText(resText(R.string.nomadnet_status_requesting_page)), "loading status")
        clickText(resText(R.string.cancel))

        assertEquals(1, cancelLoadingCalls.size)
        // The ViewModel answers cancellation with the cancelled status; the screen renders it.
        browserStateFlow.value = BrowserState.Loading(UiMessage.Text(R.string.nomadnet_status_cancelled))
        awaitNode(hasText(resText(R.string.nomadnet_status_cancelled)), "cancelled state")
    }

    @Test
    fun browserScreen_bookmarkAction_savesTheDisplayedPageUnderItsHeading() {
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_bookmark_add_cd))

        val call = toggleSavedCalls.single()
        assertEquals(NODE_HASH, call.nodeHash)
        assertEquals(INDEX_PATH, call.persistPath)
        assertEquals("Test Node", call.label)
        assertEquals(null, call.requestData)
    }

    @Test
    fun browserScreen_alreadySavedPage_bookmarkActionSwitchesToRemove() {
        stubCachedPage()
        renderBrowser()

        savedPageKeysFlow.value =
            setOf(
                network.columba.app.nomadnet.NomadNetSavedSites.key(NODE_HASH, INDEX_PATH, null),
            )

        awaitNode(
            androidx.compose.ui.test.hasContentDescription(resText(R.string.nomadnet_bookmark_remove_cd)),
            "remove-saved action",
        )
        clickAction(resText(R.string.nomadnet_bookmark_remove_cd))

        assertEquals(1, toggleSavedCalls.size)

        // The saved-pages source is the state holder: dropping the key flips the action back.
        savedPageKeysFlow.value = emptySet()
        awaitNode(
            androidx.compose.ui.test.hasContentDescription(resText(R.string.nomadnet_bookmark_add_cd)),
            "add-saved action after the removal",
        )
        composeTestRule.onNodeWithContentDescription(resText(R.string.nomadnet_bookmark_add_cd)).assertExists()
    }

    @Test
    fun browserScreen_formFieldValue_reachesTheSubmittedRequest() {
        stubCachedPage()
        renderBrowser(settleToIdle = false)

        awaitNode(hasText(FIELD_DEFAULT), "the seeded form field")
        composeTestRule.onNodeWithText(FIELD_DEFAULT).performTextInput("xyz")
        clickMicronLink("Submit")

        val destination = navigateToLinkCalls.single().first
        assertEquals(SUBMIT_PATH, destination.substringBefore('`'))
        // Cursor placement in the harness is not the contract; what must hold is that the form
        // state at submit time is exactly the one field, seeded preset plus the typed text.
        val value = requireNotNull(formFieldsFlow.value[FIELD_NAME])
        assertTrue(
            "the submitted form state must carry the typed field value, got $value",
            value in setOf("xyz$FIELD_DEFAULT", "${FIELD_DEFAULT}xyz"),
        )
    }

    @Test
    fun browserScreen_identifyInProgress_identifyActionIsDisabled() {
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_identify_cd))
        clickText(resText(R.string.nomadnet_identify_button))
        assertEquals(1, identifyToNodeCalls.size)
        // The ViewModel flips identifyInProgress while the request is in flight.
        identifyInProgressFlow.value = true

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.nomadnet_identify_cd))
            .assertIsNotEnabled()
    }

    @Test
    fun browserScreen_identifyFailure_surfacesTheReasonAsASnackbar() {
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_identify_cd))
        clickText(resText(R.string.nomadnet_identify_button))
        assertEquals(1, identifyToNodeCalls.size)
        // The ViewModel reports the failure through identifyError; the screen must clear it
        // after showing the snackbar.
        identifyErrorFlow.value = UiMessage.Raw("no identified link")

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
        composeTestRule.onAllNodes(isToggleable())[0].performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf(NODE_HASH to true), setAutoIdentifyCalls)
        // The opt-in also confirms itself on screen: that snackbar is the observable half of the write.
        awaitNode(hasText(resText(R.string.nomadnet_auto_identify_enabled_snackbar)), "auto-identify snackbar")
        composeTestRule.onNodeWithText(resText(R.string.nomadnet_auto_identify_enabled_snackbar)).assertExists()
    }

    @Test
    fun browserScreen_imageLoadingMode_selectionPersistsAndGatesTheBulkActions() {
        // This pins the mode transition callback plus the menu shape around it. It does NOT pin
        // the positive half (manual mode offering `Load all images` / `Reload all images`): for a
        // page served from `NomadNetPageCache` the `imageStates` map stays empty even when the
        // source carries a block-level image (`` `(alt`w=40`:src/x.png) `` — the page renders and
        // the alt text is on screen, yet the map the caller passes is empty), so the two items
        // cannot appear here. Getting that half needs an image-state fixture (or a production
        // fix); the harness could not establish it in this pass.
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_menu_cd))
        clickText(resText(R.string.nomadnet_images_manual))

        assertEquals(listOf(ImageLoadingMode.MANUAL), setImageLoadingModeCalls)

        // Re-opened: manual mode offers bulk load/reload only for a page that has images, and this
        // page has none — so those two items stay out of the menu.
        clickAction(resText(R.string.nomadnet_menu_cd))
        composeTestRule.onNodeWithText(resText(R.string.nomadnet_images_manual)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.nomadnet_load_all_images)).assertDoesNotExist()
        composeTestRule.onNodeWithText(resText(R.string.nomadnet_reload_all_images)).assertDoesNotExist()
    }

    @Test
    fun browserScreen_renderingMode_choicePersistsAndReRendersTheBody() {
        stubCachedPage()
        renderBrowser()

        clickAction(resText(R.string.nomadnet_menu_cd))
        clickText(resText(R.string.nomadnet_rendering_proportional_wrap))

        assertEquals(listOf(RenderingMode.PROPORTIONAL_WRAP), setRenderingModeCalls)
        // Only that mode renders the wrapped lazy body (see the `wrapRenderingMode` golden), so the
        // screen really re-read the mode it just handed back.
        composeTestRule.onNode(hasScrollToIndexAction()).assertExists()
    }

    @Test
    fun browserScreen_menuWithoutLoadedPage_omitsPageSpecificActions() {
        renderBrowser(destinationHash = "")

        clickAction(resText(R.string.nomadnet_menu_cd))

        composeTestRule.onNodeWithText(resText(R.string.nomadnet_copy_url)).assertDoesNotExist()
        composeTestRule.onNodeWithText(resText(R.string.nomadnet_add_to_home_screen)).assertDoesNotExist()
        // Closing the site is not page-specific: the tab home's Close Site must work from the prompt.
        composeTestRule.onNodeWithText(resText(R.string.nomadnet_close_site)).assertIsDisplayed()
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
}
