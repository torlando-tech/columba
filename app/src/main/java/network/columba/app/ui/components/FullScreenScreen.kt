package network.columba.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Spine for top-level full-screen screens: the call screens and other
 * full-content roots that must (a) fill the window and (b) never let a short
 * (landscape / 320 dp) window squash their controls to zero height.
 *
 * Layout (a Column with the controls pinned at the bottom):
 * - [topContent] is declared first and placed in a weighted, scrollable block
 *   that absorbs the space the controls leave. In a short window it shrinks to
 *   a sliver and scrolls instead of squashing the controls.
 * - [centerContent] (optional) renders between the top block and the controls.
 *   If the window is too short to fit it, omit it — it is then simply absent.
 * - [bottomContent] (the controls) is declared last and pinned at the bottom
 *   edge at its natural height, never squashed — the screen remains operable
 *   in a short window.
 *
 * Do not rely on `modifier.padding(bottom = …)` on the bottom block's own
 * Column: the weighted top block then collapses to a sliver and the controls
 * float above the bottom edge. Give the bottom clearance with an inner
 * `Spacer` (or adjust [contentPadding]) instead.
 *
 * The container paints the surface background, applies system-bar padding and
 * the [testTag]; [overlayContent] renders on top of everything (e.g. modal
 * sheets). Height-aware size adaptation (smaller avatars, dropped paddings,
 * PTT removal) stays with the caller, which reads [LocalWindowSize].
 */
@Composable
fun FullScreenScreen(
    testTag: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(24.dp),
    topContent: @Composable () -> Unit,
    centerContent: @Composable () -> Unit = {},
    bottomContent: @Composable () -> Unit,
    overlayContent: @Composable () -> Unit = {},
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .systemBarsPadding()
                .testTag(testTag),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top-most region first: the weighted scrollable block absorbs the
            // space the controls leave and pushes the (unweighted) controls to
            // the bottom edge at their natural height.
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                topContent()
            }
            centerContent()
            bottomContent()
        }
        overlayContent()
    }
}
