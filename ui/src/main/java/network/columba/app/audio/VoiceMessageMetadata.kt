package network.columba.app.audio

data class VoiceMessageMetadata(
    val durationMs: Int,
    val waveformLevels: List<Float>,
)
