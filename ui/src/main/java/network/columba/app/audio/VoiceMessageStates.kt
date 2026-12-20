package network.columba.app.audio

import network.columba.app.viewmodel.UiMessage
import tech.torlando.lxst.recording.RecordedAudio
import tech.torlando.lxst.recording.RecorderState
import java.io.File

data class VoiceMessagePlayerState(
    val loading: Boolean = false,
    val playing: Boolean = false,
    val progressMs: Int = 0,
    val durationMs: Int = 0,
    val error: String? = null,
    val messageKey: String? = null,
)

data class VoiceMessageRecordingState(
    val recorderState: RecorderState = RecorderState.Idle,
    val selectedRecording: RecordedAudio? = null,
    val selectedFormat: VoiceMessageFormat? = null,
    val activeRecordingFile: File? = null,
    val errorMessage: UiMessage? = null,
    val elapsedMillis: Long = 0L,
)
