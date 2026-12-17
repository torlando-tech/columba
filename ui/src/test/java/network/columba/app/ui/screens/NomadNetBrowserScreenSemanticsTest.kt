package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import network.columba.app.ui.R
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.BrowserState
import network.columba.app.viewmodel.RenderingMode
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [NomadNetBrowserScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 089).
 *
 * Eight recorded semantics trees over the real screen and its real ViewModels, one per
 * distinguishable shape of the browser: the idle entry (no destination yet), a loaded micron page,
 * an in-flight load, a failed load, the overflow menu, the identify prompt, that dialog's manage
 * mode once the node is identified, and the same page re-rendered in the wrap rendering mode (the
 * screen's second content path, a `LazyColumn` instead of the scrollable monospace column).
 *
 * Every value in the fixtures is a literal from the rig, so nothing clock- or network-derived can
 * drift a golden. Trees come from [snapshotAllWindows] because the dialog and the dropdown menu
 * host their content in their own windows.
 *
 * The in-flight and failed shapes are rendered with the frame clock parked (`settleToIdle = false`
 * in the rig): both show an indeterminate indicator whose infinite animation means
 * `waitForIdle()` never settles (plan §2.1 note 5), so those two trees - and only those - are
 * recorded one frame after `setContent`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NomadNetBrowserScreenSemanticsTest : NomadNetBrowserScreenHarness() {
    @Test
    fun idleDestination_recordsTitleAndChromeWithoutPageActions() {
        renderBrowser(destinationHash = "")

        assertGolden(
            name = "NomadNetBrowserScreen-idle",
            state = "no destination hash yet: browser title, back + overflow actions only, empty body",
        )
    }

    @Test
    fun loadedPage_recordsAddressBarAndMicronContent() {
        stubCachedPage()
        renderBrowser()

        assertGolden(
            name = "NomadNetBrowserScreen-loadedPage",
            state = "index page served from the page cache: address bar, save/identify/refresh/overflow actions, micron body",
        )
    }

    @Test
    fun loadingPage_recordsStatusAndCancelAction() {
        // The request is in flight (the rig's state holder is parked in Loading): the screen
        // stays in Loading.
        stubCachedPage(source = "")
        browserStateFlow.value =
            BrowserState.Loading(UiMessage.Text(R.string.nomadnet_status_requesting_page))
        renderBrowser(settleToIdle = false)

        awaitNode(hasText(resText(R.string.nomadnet_status_requesting_page)), "loading status text")
        assertGolden(
            name = "NomadNetBrowserScreen-loadingPage",
            state = "page request in flight (parked on the rig gate): status text, progress, cancel button",
        )
    }

    @Test
    fun failedPage_recordsErrorAndRetry() {
        // The fetch failed with a transport error the ViewModel surfaces raw.
        stubCachedPage(source = "")
        browserStateFlow.value = BrowserState.Error(UiMessage.Raw("no route to node"))
        renderBrowser(settleToIdle = false)

        awaitNode(hasText(resText(R.string.nomadnet_failed_to_load_page)), "load-failure heading")
        assertGolden(
            name = "NomadNetBrowserScreen-failedPage",
            state = "page fetch failed with a route error: failure heading, raw error text, retry button",
        )
    }

    @Test
    fun overflowMenu_recordsRenderingImageAndSiteActions() {
        stubCachedPage()
        renderBrowser()
        clickAction(resText(R.string.nomadnet_menu_cd))

        assertGolden(
            name = "NomadNetBrowserScreen-overflowMenu",
            state = "overflow menu open over a loaded page: copy/share/add-to-home, three rendering modes, four image modes, clear cache, close site",
        )
    }

    @Test
    fun identifyDialog_recordsTheConfirmPrompt() {
        stubCachedPage()
        renderBrowser()
        clickAction(resText(R.string.nomadnet_identify_cd))

        assertGolden(
            name = "NomadNetBrowserScreen-identifyDialog",
            state = "identify prompt for an unidentified node: confirm body, always-identify toggle off, Identify/Cancel",
        )
    }

    @Test
    fun identifiedNode_recordsTheManageDialog() {
        stubCachedPage()
        renderBrowser()
        clickAction(resText(R.string.nomadnet_identify_cd))
        clickText(resText(R.string.nomadnet_identify_button))
        // The backend reports the link already identified, so no page refresh follows; the
        // identify action becomes the manage entry point.
        isIdentifiedFlow.value = true
        composeRule.waitForIdle()

        val manageAction =
            awaitNode(
                hasContentDescription(resText(R.string.nomadnet_identify_manage_cd)),
                "manage-identification action",
            )
        manageAction.performClick()
        composeRule.waitForIdle()

        assertGolden(
            name = "NomadNetBrowserScreen-identifyDialogIdentified",
            state = "same node after identification: manage title and body, Done/Cancel, toggle still off",
        )
    }

    @Test
    fun wrapRenderingMode_recordsTheLazyColumnBody() {
        stubCachedPage()
        renderBrowser()
        clickAction(resText(R.string.nomadnet_menu_cd))
        clickText(resText(R.string.nomadnet_rendering_proportional_wrap))
        // The rig's mode holder IS the persisted setting: the body re-renders wrapped.
        assertEquals(RenderingMode.PROPORTIONAL_WRAP, renderingModeFlow.value)

        assertGolden(
            name = "NomadNetBrowserScreen-wrapRenderingMode",
            state = "same index page in Proportional (wrap) mode: body is a LazyColumn, menu closed, radio moved",
        )
    }

    private fun assertGolden(
        name: String,
        state: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${composeRule.snapshotAllWindows().trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }
}
