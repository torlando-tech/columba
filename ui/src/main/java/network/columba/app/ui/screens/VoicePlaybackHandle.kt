package network.columba.app.ui.screens

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import network.columba.app.audio.VoiceMessageFormat
import network.columba.app.audio.VoiceMessageMetadata
import network.columba.app.audio.VoiceMessagePlayerState
import network.columba.app.ui.model.AudioAttachmentUi

/**
 * Playback handle the screen drives voice-message playback through.
 *
 * VoiceMessagePlayer itself is :app-resident (it is wired to the audio
 * recorder engines in the audio package); the call site constructs the player
 * and wraps its public surface in this handle, so the screen owns *when*
 * playback happens without seeing the :app machinery.
 */
class VoicePlaybackHandle(
    val state: StateFlow<VoiceMessagePlayerState>,
    val metadata: StateFlow<Map<String, VoiceMessageMetadata>>,
    val close: () -> Unit,
    val prepareMetadata: (messageKey: String, attachment: AudioAttachmentUi) -> Unit,
    val cancelMetadata: (messageKey: String) -> Unit,
    val toggle: (messageKey: String, attachment: AudioAttachmentUi) -> Unit,
    val toggleFile: (messageKey: String, file: File, format: VoiceMessageFormat) -> Unit,
) {
    companion object {
        /** Inert handle for previews and harness fixtures. */
        val NOOP =
            VoicePlaybackHandle(
                state = MutableStateFlow(VoiceMessagePlayerState()),
                metadata = MutableStateFlow(emptyMap()),
                close = {},
                prepareMetadata = { _, _ -> },
                cancelMetadata = {},
                toggle = { _, _ -> },
                toggleFile = { _, _, _ -> },
            )
    }
}
