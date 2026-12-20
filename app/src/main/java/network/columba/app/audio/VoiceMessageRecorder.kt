package network.columba.app.audio

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import network.columba.app.R
import network.columba.app.viewmodel.UiMessage
import network.columba.app.viewmodel.UiMessageException
import network.columba.app.viewmodel.toUiMessage
import tech.torlando.lxst.recording.AudioFileRecorder
import tech.torlando.lxst.recording.RecordedAudio
import tech.torlando.lxst.recording.RecordingConfig
import tech.torlando.lxst.recording.RecorderState
import java.io.File
import java.util.UUID

interface VoiceRecorderBackend : AutoCloseable {
    val state: StateFlow<RecorderState>
    val isSupported: Boolean
    fun start(outputFile: File)
    fun stop(): RecordedAudio
    fun cancel()
}

internal interface LxstAudioRecorder : AutoCloseable {
    val state: StateFlow<RecorderState>
    val isSupported: Boolean
    fun start(outputFile: File)
    fun stop(): RecordedAudio
    fun cancel()
}

private class LxstAudioFileRecorder(
    context: Context,
    config: RecordingConfig,
) : LxstAudioRecorder {
    private val delegate = AudioFileRecorder(context, config)
    override val state: StateFlow<RecorderState> = delegate.state
    override val isSupported: Boolean get() = delegate.isSupported()
    override fun start(outputFile: File) = delegate.start(outputFile)
    override fun stop(): RecordedAudio = delegate.stop()
    override fun cancel() = delegate.cancel()
    override fun close() = delegate.close()
}

@RequiresApi(Build.VERSION_CODES.Q)
@Suppress("TooGenericExceptionCaught") // Recorder state and files must be finalized before rethrowing any failure.
class LxstVoiceRecorderBackend internal constructor(
    private val recorder: LxstAudioRecorder,
    private val normalize: (File) -> Boolean = OggOpusAndroidTimestampNormalizer::normalize,
) : VoiceRecorderBackend {
    constructor(
        context: Context,
        config: RecordingConfig = RecordingConfig(),
    ) : this(LxstAudioFileRecorder(context, config))

    private val mutableState = MutableStateFlow<RecorderState>(RecorderState.Idle)
    override val state: StateFlow<RecorderState> = mutableState.asStateFlow()
    override val isSupported: Boolean get() = recorder.isSupported

    override fun start(outputFile: File) {
        try {
            recorder.start(outputFile)
            mutableState.value = recorder.state.value
        } catch (error: Throwable) {
            mutableState.value = RecorderState.Failed(error)
            throw error
        }
    }

    override fun stop(): RecordedAudio {
        mutableState.value = RecorderState.Finalizing
        var recording: RecordedAudio? = null
        return try {
            recording = recorder.stop()
            normalize(recording.file)
            recording.copy(sizeBytes = recording.file.length()).also { completed ->
                mutableState.value = RecorderState.Completed(completed)
            }
        } catch (error: Throwable) {
            recording?.file?.let { failedOutput -> runCatching { failedOutput.delete() } }
            mutableState.value = RecorderState.Failed(error)
            throw error
        }
    }

    override fun cancel() {
        recorder.cancel()
        mutableState.value = recorder.state.value
    }

    override fun close() {
        recorder.close()
        mutableState.value = RecorderState.Idle
    }
}

class VoiceMessageRecorder(
    context: Context,
    private val scope: CoroutineScope,
    private val blockingDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val recorderFactory: (Context, VoiceMessageFormat) -> VoiceRecorderBackend = { recorderContext, format ->
        format.codec2Mode?.let(::Codec2VoiceRecorderBackend)
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                LxstVoiceRecorderBackend(recorderContext, checkNotNull(format.recordingConfig))
            } else {
                error("Ogg Opus recording requires Android 10 or newer")
            }
    },
) : AutoCloseable {
    private val appContext = context.applicationContext ?: context
    private var recorder: VoiceRecorderBackend? = null
    private var recorderFormat: VoiceMessageFormat? = null
    private val _state = MutableStateFlow(VoiceMessageRecordingState())
    val state: StateFlow<VoiceMessageRecordingState> = _state.asStateFlow()
    private var deadlineJob: Job? = null
    private var elapsedJob: Job? = null
    private var mirrorJob: Job? = null
    private val operationLock = Any()

    val isSupported: Boolean
        get() =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (recorder?.isSupported ?: backend(VoiceMessageFormat.DEFAULT).isSupported)

    private fun backend(format: VoiceMessageFormat): VoiceRecorderBackend {
        recorder?.takeIf { recorderFormat == format }?.let { return it }
        return recorderFactory(appContext, format).also { created ->
            mirrorJob?.cancel()
            recorder?.close()
            recorder = created
            recorderFormat = format
            mirrorJob =
                scope.launch {
                    created.state.collect { backendState ->
                        if (created.state.value != backendState) return@collect
                        if (backendState is RecorderState.Recording) {
                            startElapsedTicker()
                        }
                        _state.update { current ->
                            if (created.state.value != backendState) {
                                current
                            } else {
                                when (backendState) {
                                    is RecorderState.Recording -> current.copy(
                                        recorderState = backendState,
                                        errorMessage = null,
                                    )
                                    is RecorderState.Finalizing -> current.copy(recorderState = backendState)
                                    is RecorderState.Completed -> current.copy(
                                        recorderState = backendState,
                                        selectedRecording = backendState.recording,
                                        selectedFormat = format,
                                        activeRecordingFile = null,
                                        elapsedMillis = backendState.recording.durationMillis,
                                        errorMessage = null,
                                    )
                                    is RecorderState.Failed -> current.copy(
                                        recorderState = backendState,
                                        activeRecordingFile = null,
                                        errorMessage = backendState.cause.toUiMessage(R.string.voice_recording_failed),
                                    )
                                    else -> current.copy(recorderState = backendState)
                                }
                            }
                        }
                    }
                }
        }
    }

    @Suppress("TooGenericExceptionCaught") // Remove the unpublished file before rethrowing any start failure.
    fun start(
        maxDurationMillis: Long = MAX_DURATION_MILLIS,
        format: VoiceMessageFormat = VoiceMessageFormat.DEFAULT,
    ): File = synchronized(operationLock) {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "Voice messages are unsupported on this device" }
        check(_state.value.recorderState !is RecorderState.Recording) { "Recording already active" }
        val backend = backend(format)
        check(backend.isSupported) { "Voice messages are unsupported on this device" }
        val previousRecording = _state.value.selectedRecording
        val tempDir =
            File(requireNotNull(appContext.cacheDir) { "Application cache directory is unavailable" }, "voice-notes")
                .apply { mkdirs() }
        val extension = if (format.isCodec2) "c2" else "ogg"
        val output = File(tempDir, "voice_${UUID.randomUUID()}.$extension")
        try {
            backend.start(output)
        } catch (error: Throwable) {
            output.delete()
            _state.update { current ->
                current.copy(errorMessage = error.toUiMessage(R.string.voice_start_failed))
            }
            throw error
        }
        previousRecording?.file?.delete()
        _state.update { current ->
            current.copy(
                recorderState = backend.state.value,
                selectedRecording = null,
                selectedFormat = null,
                activeRecordingFile = output,
                elapsedMillis = 0L,
            )
        }
        deadlineJob?.cancel()
        deadlineJob =
            scope.launch {
                delay(maxDurationMillis)
                if (backend.state.value is RecorderState.Recording) {
                    withContext(blockingDispatcher) { stop() }
                }
            }
        output
    }

    fun stop(): RecordedAudio = synchronized(operationLock) {
        _state.value.selectedRecording?.takeIf { _state.value.activeRecordingFile == null }?.let { return@synchronized it }
        checkNotNull(_state.value.activeRecordingFile) { "No recording is active" }
        val backend = checkNotNull(recorder) { "Recording has not started" }
        val recording =
            try {
                backend.stop()
            } catch (error: Exception) {
                deadlineJob?.cancel()
                elapsedJob?.cancel()
                _state.value.activeRecordingFile?.delete()
                runCatching { backend.cancel() }
                _state.update {
                    VoiceMessageRecordingState(
                        errorMessage = (error as? UiMessageException)?.uiMessage ?: error.message?.let { UiMessage.Raw(it) },
                    )
                }
                throw error
            }
        deadlineJob?.cancel()
        elapsedJob?.cancel()
        _state.update { current ->
            current.copy(
                recorderState = backend.state.value,
                selectedRecording = recording,
                selectedFormat = recorderFormat,
                activeRecordingFile = null,
                elapsedMillis = recording.durationMillis,
                errorMessage = null,
            )
        }
        recording
    }

    fun cancel() = synchronized(operationLock) {
        cancelActiveLocked()
    }

    private fun cancelActiveLocked() {
        deadlineJob?.cancel()
        elapsedJob?.cancel()
        _state.value.activeRecordingFile?.delete()
        recorder?.cancel()
        _state.update { current ->
            current.copy(
                recorderState = RecorderState.Idle,
                activeRecordingFile = null,
                elapsedMillis = current.selectedRecording?.durationMillis ?: 0L,
            )
        }
    }

    fun removeSelected(expectedRecording: RecordedAudio? = null): Boolean = synchronized(operationLock) {
        val selected = _state.value.selectedRecording ?: return false
        if (expectedRecording != null && selected.file != expectedRecording.file) return false
        selected.file.delete()
        _state.update { it.copy(selectedRecording = null, selectedFormat = null) }
        true
    }

    override fun close() {
        synchronized(operationLock) {
            cancelActiveLocked()
            _state.value.selectedRecording?.file?.delete()
            _state.update { VoiceMessageRecordingState() }
            mirrorJob?.cancel()
            recorder?.close()
            recorderFormat = null
        }
    }

    private fun startElapsedTicker() {
        if (elapsedJob?.isActive == true) return
        elapsedJob =
            scope.launch(CoroutineName(ELAPSED_TICKER_COROUTINE_NAME)) {
                while (true) {
                    delay(1000L)
                    val active = recorder?.state?.value
                    if (active !is RecorderState.Recording) return@launch
                    _state.update { current ->
                        current.copy(
                            elapsedMillis = (current.elapsedMillis + 1000L).coerceAtMost(MAX_DURATION_MILLIS),
                        )
                    }
                }
            }
    }

    companion object {
        internal const val ELAPSED_TICKER_COROUTINE_NAME = "voice-recording-elapsed-ticker"
        const val MAX_DURATION_MILLIS: Long = 5 * 60 * 1000L
    }
}
