package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivity

/**
 * Shared layer-C rig for [QrScannerScreen] (issue 093): renders the real screen over the strict
 * [ContactsViewModel] seam with the CAMERA permission forced either way, and defines what
 * "reachable" means on this screen.
 *
 * [QrScannerScreen] has no scroll container anywhere - the permission prompt is a centered
 * `Column`, the camera branch a `Box` with a top bar and a bottom-anchored card - so the
 * scroll-then-assert idiom the harness uses on list screens would assert nothing here.
 * Reachability is therefore: the node's bounds intersect the window, and the node is still
 * measured tall enough to press. The height half is what keeps this honest - when a non-scrolling
 * `Column` runs out of room, Compose measures the overflowing children against zero remaining
 * height, so a stranded action stays in the tree and reports `Rect(0,0,0,0)` rather than
 * disappearing, and a bounds-only check would pass on it.
 *
 * The permission state is driven through the application shadow because
 * `CameraPermissionManager.hasPermission` resolves through the composition's context, which
 * delegates to the application's grant table.
 */
abstract class QrScannerScreenReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Floor for a control a thumb is expected to hit; a squeezed-to-zero node fails it. */
    protected val minActionHeight: Dp = 24.dp

    /**
     * Floor for a content row: a squeezed-to-zero child is what a non-scrolling layout produces,
     * while a single bodyMedium line legitimately measures 20dp. Press targets keep
     * [minActionHeight]; text uses this, so the assertion fails on the squeeze and not on type size.
     */
    protected val minContentRowHeight: Dp = 8.dp

    protected fun res(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * The screen takes its CAMERA state as a parameter since the :ui move; the shadow grant
     * is kept so the in-screen permission launcher's runtime context matches the parameter.
     */
    protected var cameraPermissionGranted: Boolean = false
        private set

    protected fun setCameraPermission(granted: Boolean) {
        cameraPermissionGranted = granted
        val application = ApplicationProvider.getApplicationContext<Application>()
        if (granted) {
            shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        } else {
            shadowOf(application).denyPermissions(Manifest.permission.CAMERA)
        }
    }

    /** Inside the user's window, and still measured tall enough to press. */
    protected fun assertReachable(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        try {
            assertWithinWindow(node)
            node.assertHeightIsAtLeast(minActionHeight)
        } catch (failure: AssertionError) {
            throw AssertionError("$label: ${failure.message}", failure)
        }
    }

    /** Inside the user's window, and measured rather than squeezed to zero. */
    protected fun assertContentReachable(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        try {
            assertWithinWindow(node)
            node.assertHeightIsAtLeast(minContentRowHeight)
        } catch (failure: AssertionError) {
            throw AssertionError("$label: ${failure.message}", failure)
        }
    }
}

/**
 * Runtime-permission probe shared by the [QrScannerScreen] harness classes (issue 093).
 *
 * The screen launches a CAMERA request itself during composition, so "a request is pending" is not
 * evidence that a control works. Robolectric's activity shadow keeps only the most recent
 * [ShadowActivity.PermissionsRequest] and replaces it with a fresh instance on every
 * `requestPermissions` call, so object identity is what separates a request a press issued from the
 * one the screen auto-launched.
 */
internal object QrScannerPermissionRequests {
    fun latest(activity: ComponentActivity): ShadowActivity.PermissionsRequest? = shadowOf(activity).lastRequestedPermission

    /** The request [label] must have issued itself, never the one already pending. */
    fun requireIssuedByPress(
        activity: ComponentActivity,
        pendingBeforePress: ShadowActivity.PermissionsRequest?,
        label: String,
    ): ShadowActivity.PermissionsRequest {
        val now = latest(activity)
        if (now == null || now === pendingBeforePress || !now.requestedPermissions.contains(Manifest.permission.CAMERA)) {
            throw AssertionError(
                "$label issued no CAMERA request of its own; the screen auto-requests during composition, " +
                    "so the request already pending (code=${pendingBeforePress?.requestCode}) is not evidence. " +
                    "Pending after the press: ${now?.requestedPermissions?.toList()} (code=${now?.requestCode}).",
            )
        }
        return now
    }
}
