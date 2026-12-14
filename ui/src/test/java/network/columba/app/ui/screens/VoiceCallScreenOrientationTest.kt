package network.columba.app.ui.screens

import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import network.columba.app.ui.components.findActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The call screen locks the host activity to portrait while it is on screen and restores the
 * activity's previous orientation when it leaves composition. A landscape window cannot keep the
 * PTT button whole (the short-window branch drops it), so the screen refuses to compose sideways
 * instead of leaving a remote HDX switch with no on-screen transmit path.
 *
 * The lock rides on composition, not the activity lifecycle: the restore step below uncomposes
 * the screen through a captured visibility flag, which runs the effect's `onDispose`. The host
 * activity is captured through the fixture's [VoiceCallScreenReachabilityFixture.renderActiveCall]
 * wrapper seam, during composition — before the screen's effect applies the lock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceCallScreenOrientationTest : VoiceCallScreenReachabilityFixture() {

    @Test
    fun callScreen_locksActivityToPortrait_andRestoresPreviousOnExit() {
        var host: Activity? = null
        val visible = mutableStateOf(true)
        renderActiveCall(windowHeightDp = 800) { content ->
            if (host == null) {
                host = LocalContext.current.findActivity()
            }
            if (visible.value) {
                content()
            }
        }
        val activity = requireNotNull(host)

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)

        // Leaving the call screen uncomposes it; the activity's default (unspecified)
        // orientation returns.
        visible.value = false
        composeRule.waitForIdle()

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation)
    }
}
