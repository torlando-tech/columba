package network.columba.app.ui.screens

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Height of the app's bottom Material 3 [androidx.compose.material3.NavigationBar]
 * overlaying tab screens, including the system navigation-bar strip the bar
 * paints over.
 *
 * Scrollable content passes this as bottom `contentPadding` (or trailing
 * scroll-inner padding): content stays flush under the bar while the last
 * item still scrolls fully clear of the overlay.
 *
 * The bar's footprint is its 80.dp container height (NavigationBarTokens
 * value; material3 1.4.0 exposes no public constant) plus the raw system
 * navigation-bar inset. The inset is the larger of Compose
 * `WindowInsets.navigationBars` and the view's root window insets read via
 * [ViewCompat]: Compose supplies a reactive value at the app root where the
 * host has not consumed it (a ViewCompat-only read could return 0 on first
 * composition and leave the FAB behind the bar until an unrelated tap
 * recomposed), while [ViewCompat] supplies the raw value inside screens
 * whose host Scaffold consumed the Compose insets (a Compose-only read
 * returns 0 inside screens and made every list end ~135px behind the bar).
 */
@Composable
fun bottomBarClearance(): Dp {
    val density = LocalDensity.current
    val composeNavPx = WindowInsets.navigationBars.getBottom(density)
    val rootNavPx = ViewCompat.getRootWindowInsets(LocalView.current)
        ?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom
        ?: 0
    return with(density) { (80.dp.toPx().toInt() + maxOf(composeNavPx, rootNavPx)).toDp() }
}
