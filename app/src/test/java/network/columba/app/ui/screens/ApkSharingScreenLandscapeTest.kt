package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.ApkSharingState
import network.columba.app.viewmodel.ApkSharingViewModel
import network.columba.app.viewmodel.SharingMode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C of the UI extraction harness for [ApkSharingScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §5): on a short, wide window - the
 * landscape phone shape - the screen's primary actions must still be reachable.
 *
 * The screen is one tall `verticalScroll` column and its QR code alone is 280 dp, which is most
 * of a 320 dp-tall window. In landscape the URL card, the APK size line, the instruction card
 * and the `Share via…` button all start below the fold, and only the last two are inside the
 * scroll range the QR leaves behind. Layers A and B cannot see this: they run at the default
 * viewport, where the same content fits without any scrolling, so a layout change that eats the
 * remaining scroll range would leave them green while the share button becomes unreachable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
class ApkSharingScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private fun resText(id: Int, vararg args: Any): String =
        androidx.test.core.app.ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    @Test
    fun shortLandscape_shareActionAndLastInstructionStayReachable() {
        val viewModel =
            mockk<ApkSharingViewModel>().apply {
                every { state } returns
                    MutableStateFlow(
                        ApkSharingState(
                            isServerRunning = true,
                            downloadUrl = "http://192.168.1.100:8080",
                            apkSizeBytes = 15_728_640,
                            sharingMode = SharingMode.WIFI,
                        ),
                    )
                every { createShareIntent() } returns null
            }

        composeTestRule.setContent {
            withWindowHeightDp(320) {
                ApkSharingScreen(
                    onNavigateBack = {},
                    viewModel = viewModel,
                )
            }
        }
        composeTestRule.waitForIdle()

        val page = composeTestRule.onNode(hasScrollAction())
        val share = resText(R.string.apk_sharing_share_via)

        // Out of the screen there is only the back arrow, and in landscape the top bar is the
        // one row that never moves: it has to be inside the window without any scrolling.
        assertWithinWindow(
            composeTestRule.onNodeWithContentDescription(resText(R.string.back)),
        ).assertIsDisplayed()

        page.performScrollToNode(hasText(share))
        assertWithinWindow(composeTestRule.onNodeWithText(share)).assertIsDisplayed()

        val lastStep =
            resText(
                R.string.apk_sharing_instruction_step,
                4,
                resText(R.string.apk_sharing_instr_download_install),
            )
        page.performScrollToNode(hasText(lastStep, substring = true))
        assertWithinWindow(
            composeTestRule.onNodeWithText(lastStep, substring = true),
        ).assertIsDisplayed()
    }
}
