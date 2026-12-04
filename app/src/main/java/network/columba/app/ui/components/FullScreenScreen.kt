package network.columba.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
 * Layout:
 * - [topContent] sits in a flexibly-sized, scrollable block at the top of the
 *   container. It absorbs the space the controls leave, and in a short window it
 *   shrinks to a sliver and scrolls instead of squashing the controls.
 * - [centerContent] (optional) is pinned between the top block and the controls.
 *   If the window is too short to fit it, omit it — it is then clipped above
 *   the window edge and simply ignored.
 * - [bottomContent] (the controls) is pinned at the bottom edge at its natural
 *   height, never squashed — the screen remains operable in a short window.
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
            verticalArrangement = Arrangement.Bottom,
        ) {
            // Bottom-most region first in the list: the bottom block is measured
            // at its natural size and pinned to the bottom edge, and the weighted
            // top block — the last child — is measured with whatever space
            // remains after the center/bottom blocks are laid out.
            bottomContent()
            centerContent()
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                topContent()
            }
        }
        overlayContent()
    }
}
