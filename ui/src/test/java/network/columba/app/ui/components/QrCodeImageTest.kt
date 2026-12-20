package network.columba.app.ui.components

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [QrCodeImage] (issue 164, `plan-harness.md` §1).
 *
 * `QrCodeComposablesTest` pins the state machine — loading → image, blank → "No data to encode",
 * tap → expanded overlay, tap again → closed. The contracts left unpinned there are exactly the
 * ones a `:ui` extraction is likely to break: the `size` argument is what the frame actually
 * measures (a hardcoded frame silently resizes every dialog that embeds it), the composition must
 * react when `data` *changes* rather than only on first mount, and expanding a code to scan it
 * across a table has to raise the screen to full brightness and hand the host window's own setting
 * back afterwards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QrCodeImageTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun theSizeArgumentIsTheFrameSide() {
        val side: Dp = 120.dp
        composeRule.setContent {
            QrCodeImage(data = QR_DATA, size = side, modifier = Modifier.testTag(FRAME_TAG))
        }
        waitForQrImage()

        val frame = composeRule.onNodeWithTag(FRAME_TAG).fetchSemanticsNode().boundsInRoot
        val sidePx = side.value * density

        assertEquals("The frame must be as wide as the requested size", sidePx, frame.width, TOLERANCE_PX)
        assertEquals("The frame must stay square", sidePx, frame.height, TOLERANCE_PX)
    }

    @Test
    fun emptyingTheDataSwapsTheImageForTheNoDataMessage() {
        val data = mutableStateOf(QR_DATA)
        composeRule.setContent { QrCodeImage(data = data.value) }
        waitForQrImage()

        data.value = "   "
        composeRule.waitUntil(timeoutMillis = WAIT_MILLIS) {
            composeRule.onAllNodesWithText(NO_DATA_ERROR).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodesWithContentDescription(QR_DESCRIPTION).assertCountEquals(0)

        data.value = QR_DATA
        waitForQrImage()
    }

    @Test
    fun aLoadedFrameCarriesNoSpinnerBesideTheImage() {
        composeRule.setContent { QrCodeImage(data = QR_DATA) }
        waitForQrImage()

        composeRule.onAllNodesWithContentDescription(QR_DESCRIPTION).assertCountEquals(1)
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertCountEquals(0)
    }

    @Test
    fun expandingMaxesTheScreenBrightnessAndCollapsingGivesTheWindowBack() {
        var hostContext: Context? = null
        composeRule.setContent {
            hostContext = LocalContext.current
            QrCodeImage(data = QR_DATA)
        }
        waitForQrImage()
        val host = requireNotNull(hostContext).hostActivity()
        // A host window that already carries a custom brightness of its own: handing the window back
        // means restoring *that*, not quietly falling back to the system default.
        host.window.attributes =
            host.window.attributes.also { it.screenBrightness = CUSTOM_BRIGHTNESS }
        val originalBrightness = host.window.attributes.screenBrightness
        assertEquals(
            "The rig has to start from the custom brightness for the restore to mean anything",
            CUSTOM_BRIGHTNESS,
            originalBrightness,
            0f,
        )
        assertFalse(
            "The host window must not already be pinned before the code is expanded",
            keepsScreenOn(host),
        )

        composeRule.onNodeWithContentDescription(QR_DESCRIPTION).performClick()
        composeRule.onNodeWithContentDescription(EXPANDED_DESCRIPTION).assertIsDisplayed()
        assertEquals(
            "An expanded code is scanned from a distance, so the screen has to go to full brightness",
            MAX_BRIGHTNESS,
            host.window.attributes.screenBrightness,
            0f,
        )
        assertTrue("The screen must not fall asleep while a code is on it", keepsScreenOn(host))

        composeRule.onNodeWithContentDescription(EXPANDED_DESCRIPTION).performClick()
        composeRule.onNodeWithContentDescription(EXPANDED_DESCRIPTION).assertDoesNotExist()
        composeRule.waitForIdle()

        assertEquals(
            "Collapsing must hand the brightness setting back to the host window",
            originalBrightness,
            host.window.attributes.screenBrightness,
            0f,
        )
        assertFalse("Collapsing must clear the keep-screen-on flag it borrowed", keepsScreenOn(host))
    }

    private fun waitForQrImage() {
        composeRule.waitUntil(timeoutMillis = WAIT_MILLIS) {
            composeRule.onAllNodesWithContentDescription(QR_DESCRIPTION).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun keepsScreenOn(activity: Activity): Boolean = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    private fun Context.hostActivity(): Activity {
        var context: Context = this
        while (context is ContextWrapper) {
            if (context is Activity) return context
            context = context.baseContext
        }
        error("The QR frame is hosted by an Activity, and nothing in this context chain is one")
    }

    private val density: Float
        get() =
            ApplicationProvider
                .getApplicationContext<Application>()
                .resources.displayMetrics.density

    private companion object {
        const val QR_DATA = "columba:identity:fedcba9876543210"
        const val QR_DESCRIPTION = "QR Code"
        const val EXPANDED_DESCRIPTION = "QR Code (tap to close)"
        const val NO_DATA_ERROR = "No data to encode"
        const val FRAME_TAG = "qr-frame"
        const val MAX_BRIGHTNESS = 1f
        const val WAIT_MILLIS = 10_000L
        const val TOLERANCE_PX = 1f
        const val CUSTOM_BRIGHTNESS = 0.35f
    }
}
