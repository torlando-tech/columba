package network.columba.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable
internal fun ConversationVisibilityEffect(
    destinationHash: String,
    onConversationVisible: (String) -> Unit,
) {
    LifecycleResumeEffect(destinationHash) {
        onConversationVisible(destinationHash)
        onPauseOrDispose { }
    }
}

internal val LocalMessagingImeBottomInsetOverride = staticCompositionLocalOf<Int?> { null }

internal enum class InputPanelMode { NONE, KEYBOARD, PANEL }

internal fun inputPanelModeAfterSend(
    currentMode: InputPanelMode,
    wasVoiceMessage: Boolean,
    imeIsVisible: Boolean,
): InputPanelMode =
    when {
        wasVoiceMessage -> currentMode
        imeIsVisible -> InputPanelMode.KEYBOARD
        else -> InputPanelMode.NONE
    }

/**
 * Whether shared text / images may be consumed for this route yet.
 *
 * Both latch their destination the moment they are consumed - the image batch
 * keeps the thread it will send on, the text lands in the composer of whatever
 * target is showing - so consuming them while the route is still switching to
 * its thread would draft or send them on Main.
 */
internal fun sharedContentMayBeConsumed(
    initialThreadId: String?,
    threadsSettingsLoaded: Boolean,
    threadsEnabled: Boolean,
    activeThread: String?,
    routeThreadHex: String?,
): Boolean =
    when {
        // Plain open: whatever is on screen (Main or a restored target) is right.
        initialThreadId == null -> true
        // A thread is requested and the setting is still loading: wait for it.
        !threadsSettingsLoaded -> false
        // Threads off: Main is the only surface, so the request is moot.
        !threadsEnabled -> true
        // The requested thread must actually be the visible target.
        else -> activeThread == routeThreadHex
    }
