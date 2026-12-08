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
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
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
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §5): at the largest supported font
 * scale the screen's primary actions must still be reachable.
 *
 * The screen is one tall `verticalScroll` column - status icon, header, QR code, URL card, size
 * line, an instructions card, then the `Share via…` button - and the QR alone is 280 dp. At
 * font scale 2 every text line grows too, so the share button and the final instruction step
 * move far past the fold. Nothing in Layers A or B notices: both run at the default scale, and
 * `assertExists()` passes for content that no gesture can bring on screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ApkSharingScreenFontScaleTest {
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
    fun fontScale2_shareActionAndLastInstructionStayReachable() {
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
            WithFontScale(2f) {
                ApkSharingScreen(
                    onNavigateBack = {},
                    viewModel = viewModel,
                )
            }
        }
        composeTestRule.waitForIdle()

        val page = composeTestRule.onNode(hasScrollAction())
        val share = resText(R.string.apk_sharing_share_via)

        // The back arrow is the only way out of the screen: it must stay inside the window
        // without scrolling at all.
        assertWithinWindow(
            composeTestRule.onNodeWithContentDescription(resText(R.string.back)),
        ).assertIsDisplayed()

        // Everything below the QR has to be reachable by scrolling, and the primary share
        // action must actually land inside the window, not merely exist in the tree.
        page.performScrollToNode(hasText(share))
        assertWithinWindow(composeTestRule.onNodeWithText(share)).assertIsDisplayed()

        // Last content row: the fourth instruction step sits under the share button's section.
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
