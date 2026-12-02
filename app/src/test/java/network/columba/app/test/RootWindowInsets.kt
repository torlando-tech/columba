package network.columba.app.test

import android.app.Activity
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.robolectric.util.ReflectionHelpers

// Publishing system-window insets to a JVM window, for tests that measure something the
// framework's root-window-insets record feeds. Test-only: nothing here may be referenced
// from `app/src/main`.

/**
 * Records the given system insets as the window's root window insets, so code reading them
 * through [ViewCompat.getRootWindowInsets] sees the device shape the test describes.
 *
 * `View.getRootWindowInsets()` on API 34 returns `mAttachInfo.mViewRootImpl.getWindowInsets(false)`,
 * and that returns the cached `mLastWindowInsets` whenever one exists. Robolectric's JVM window
 * holds an all-zero record there — no `WindowManager` ever tells it about a navigation strip —
 * and the public seams do not help: dispatching insets down the view tree leaves that cache
 * alone, and `ShadowViewRootImpl` exposes no insets API. So the test replaces the cache with
 * the same kind of object the framework holds, built through androidx so the inset sources
 * survive the conversion, which is what `getInsets(Type)` reads.
 *
 * Anything published here is readable back through [readRootNavigationInset], so a test that
 * would silently measure the inset-free case fails instead.
 *
 * Every parameter is the *bottom* component of that inset type, because that is the edge the
 * tests probe; a test can give a type a bottom component it would not have on a real device in
 * order to make "the production code read the wrong type" change the measured value.
 */
fun Activity.publishRootWindowInsets(
    navigationBarsPx: Int = 0,
    statusBarsPx: Int = 0,
    captionBarPx: Int = 0,
    displayCutoutPx: Int = 0,
) {
    val insets =
        WindowInsetsCompat
            .Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigationBarsPx))
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 0, 0, statusBarsPx))
            .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 0, 0, captionBarPx))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, 0, 0, displayCutoutPx))
            .build()
    val attachInfo: Any? = ReflectionHelpers.getField(window.decorView, "mAttachInfo")
    val viewRootImpl: Any? = attachInfo?.let { ReflectionHelpers.getField<Any?>(it, "mViewRootImpl") }
    if (viewRootImpl == null) {
        throw AssertionError(
            "the test window is not attached to a ViewRootImpl yet, so there is no insets record " +
                "to publish to (a Compose test rule launches it before the test body runs)",
        )
    }
    ReflectionHelpers.setField(viewRootImpl, "mLastWindowInsets", insets.toWindowInsets())
}

/** What [ViewCompat.getRootWindowInsets] reports for the navigation strip, in pixels. */
fun Activity.readRootNavigationInset(): Int? =
    ViewCompat
        .getRootWindowInsets(window.decorView)
        ?.getInsets(WindowInsetsCompat.Type.navigationBars())
        ?.bottom
