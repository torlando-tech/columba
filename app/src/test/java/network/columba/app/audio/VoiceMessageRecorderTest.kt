package network.columba.app.audio

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.torlando.lxst.recording.RecordedAudio

import tech.torlando.lxst.recording.RecorderState
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceMessageRecorderTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `start rejects unsupported devices`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir, isSupported = false)
        val controller = createController(this, backend)

        assertFalse(controller.isSupported)
        controller.close()
    }

    @Test
    fun `start and stop select finalized recording`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)

        val output = controller.start()
        assertEquals(output, controller.state.value.activeRecordingFile)
        assertTrue(controller.state.value.recorderState is RecorderState.Recording)

        val recording = controller.stop()

        assertEquals(recording, controller.state.value.selectedRecording)
        assertTrue(recording.file.isFile)
        assertNull(controller.state.value.activeRecordingFile)
        controller.close()
    }

    @Test
    fun `cancel discards active recording and resets state`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)
        controller.start()

        controller.cancel()

        assertTrue(backend.cancelled)
        assertEquals(VoiceMessageRecordingState(), controller.state.value)
        controller.close()
    }

    @Test
    fun `remove selected deletes finalized recording`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)
        controller.start()
        val recording = controller.stop()
        assertTrue(recording.file.exists())

        controller.removeSelected()

        assertFalse(recording.file.exists())
        assertNull(controller.state.value.selectedRecording)
        controller.close()
    }

    @Test
    fun `failed replacement start preserves finalized recording`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)
        controller.start()
        val original = controller.stop()
        backend.failNextStart = true

        runCatching { controller.start() }

        assertEquals(original, controller.state.value.selectedRecording)
        assertTrue(original.file.exists())
        assertFalse(checkNotNull(backend.lastStartOutput).exists())
        controller.close()
    }

    @Test
    fun `identity cleanup cannot remove a replacement recording`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)
        controller.start()
        val original = controller.stop()
        controller.start()
        val replacement = controller.stop()

        assertFalse(controller.removeSelected(original))
        assertEquals(replacement, controller.state.value.selectedRecording)
        assertTrue(replacement.file.exists())
        controller.close()
    }

    @Test
    fun `duration limit finalizes active recording`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)
        controller.start(maxDurationMillis = 1_000L)

        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(1, backend.stopCount)
        assertTrue(controller.state.value.selectedRecording?.file?.isFile == true)
        controller.close()
    }

    @Test
    fun `backend mirror does not overwrite active recording file`() {
        val dispatcher = GatedDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = CoordinatedRecorderBackend(dispatcher.tickerBlocked)
        val controller =
            VoiceMessageRecorder(
                context = context,
                scope = scope,
                blockingDispatcher = Dispatchers.IO,
                recorderFactory = { _, _ -> backend },
            )
        try {
            controller.start(maxDurationMillis = 10_000L)
            dispatcher.releaseTicker()
            assertTrue(dispatcher.tickerRan.await(5, TimeUnit.SECONDS))

            val recording = controller.stop()

            assertTrue(recording.file.isFile)
            assertEquals(recording, controller.state.value.selectedRecording)
        } finally {
            dispatcher.releaseTicker()
            controller.close()
            scope.cancel()
            dispatcher.closeDispatcher()
        }
    }

    @Test
    fun `support checks do not replace an active selected quality backend`() = runTest {
        val createdFormats = mutableListOf<VoiceMessageFormat>()
        val controller =
            VoiceMessageRecorder(
                context = context,
                scope = this,
                blockingDispatcher = StandardTestDispatcher(testScheduler),
                recorderFactory = { _, format ->
                    createdFormats += format
                    FakeRecorderBackend(context.cacheDir)
                },
            )
        assertTrue(controller.isSupported)
        controller.start(format = VoiceMessageFormat.OPUS_HIGH)
        assertTrue(controller.isSupported)

        assertEquals(listOf(VoiceMessageFormat.DEFAULT, VoiceMessageFormat.OPUS_HIGH), createdFormats)
        assertTrue(controller.state.value.recorderState is RecorderState.Recording)
        controller.close()
    }

    @Test
    fun `repeated stop preserves one finalized recording`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)
        controller.start()

        val first = controller.stop()
        val second = controller.stop()

        assertEquals(first.file, second.file)
        assertEquals(1, backend.stopCount)
        assertEquals(first.file, controller.state.value.selectedRecording?.file)
        controller.close()
    }

    @Test
    fun `close deletes finalized unsent recording`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)
        controller.start()
        val finalized = controller.stop()
        assertTrue(finalized.file.exists())

        controller.close()

        assertFalse(finalized.file.exists())
        assertNull(controller.state.value.selectedRecording)
    }

    @Test
    fun `failed stop clears active recording and cancels backend`() = runTest {
        val backend = FakeRecorderBackend(context.cacheDir)
        val controller = createController(this, backend)
        val output = controller.start()
        backend.failNextStop = true

        val result = runCatching { controller.stop() }

        assertTrue(result.isFailure)
        assertNull(controller.state.value.activeRecordingFile)
        assertNull(controller.state.value.selectedRecording)
        assertFalse(output.exists())
        assertTrue(backend.cancelled)
        controller.close()
    }

    @Test
    fun `LXST backend withholds completed until normalization succeeds`() {
        val output = File.createTempFile("voice_lxst", ".ogg", context.cacheDir).also { it.delete() }
        val recorder = FakeLxstAudioRecorder()
        lateinit var backend: LxstVoiceRecorderBackend
        var stateDuringNormalization: RecorderState? = null
        backend =
            LxstVoiceRecorderBackend(recorder) {
                stateDuringNormalization = backend.state.value
                true
            }

        backend.start(output)
        val recording = backend.stop()

        assertEquals(RecorderState.Finalizing, stateDuringNormalization)
        assertEquals(RecorderState.Completed(recording), backend.state.value)
        assertTrue(recording.file.exists())
        backend.close()
    }

    @Test
    fun `LXST normalization failure publishes failed and deletes unpublished output`() {
        val output = File.createTempFile("voice_lxst_failure", ".ogg", context.cacheDir).also { it.delete() }
        val recorder = FakeLxstAudioRecorder()
        val failure = IllegalStateException("normalization failed")
        val backend = LxstVoiceRecorderBackend(recorder) { throw failure }

        backend.start(output)
        val result = runCatching { backend.stop() }

        assertEquals(failure, result.exceptionOrNull())
        assertTrue(backend.state.value is RecorderState.Failed)
        assertFalse(output.exists())
        backend.close()
    }

    private fun createController(scope: TestScope, backend: FakeRecorderBackend): VoiceMessageRecorder =
        VoiceMessageRecorder(
            context = context,
            scope = scope,
            blockingDispatcher = StandardTestDispatcher(scope.testScheduler),
            recorderFactory = { _, _ -> backend },
        )
}

private class FakeLxstAudioRecorder : LxstAudioRecorder {
    override val state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    override val isSupported = true
    private var outputFile: File? = null

    override fun start(outputFile: File) {
        this.outputFile = outputFile
        state.value = RecorderState.Recording(0L)
    }

    override fun stop(): RecordedAudio {
        val file = checkNotNull(outputFile)
        file.writeBytes("OggS".encodeToByteArray())
        val recording = RecordedAudio(file, 1_000L, file.length())
        state.value = RecorderState.Completed(recording)
        return recording
    }

    override fun cancel() {
        state.value = RecorderState.Idle
    }

    override fun close() = cancel()
}

private class GatedDispatcher : CoroutineDispatcher() {
    private val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val dispatchCount = AtomicInteger(0)
    val tickerBlocked = CountDownLatch(1)
    val tickerRan = CountDownLatch(1)
    private val tickerRelease = CountDownLatch(1)

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        val count = dispatchCount.incrementAndGet()
        if (count == 2) {
            tickerBlocked.countDown()
            check(tickerRelease.await(5, TimeUnit.SECONDS)) { "Timed out waiting to release ticker dispatch" }
            worker.dispatch(
                context,
                Runnable {
                    block.run()
                    tickerRan.countDown()
                },
            )
        } else {
            worker.dispatch(context, block)
        }
    }

    fun releaseTicker() {
        tickerRelease.countDown()
    }

    fun closeDispatcher() {
        worker.close()
    }
}

private class CoordinatedRecorderBackend(
    private val tickerBlocked: CountDownLatch,
) : VoiceRecorderBackend {
    override val state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    override val isSupported = true
    private var outputFile: File? = null

    override fun start(outputFile: File) {
        this.outputFile = outputFile
        state.value = RecorderState.Recording(0L)
        check(tickerBlocked.await(5, TimeUnit.SECONDS)) { "Ticker dispatch was not reached" }
    }

    override fun stop(): RecordedAudio {
        val file = checkNotNull(outputFile)
        file.parentFile?.mkdirs()
        file.writeBytes("OggS".encodeToByteArray())
        val recording = RecordedAudio(file, 1_000L, file.length())
        state.value = RecorderState.Completed(recording)
        return recording
    }

    override fun cancel() {
        state.value = RecorderState.Idle
    }

    override fun close() = cancel()
}

private class FakeRecorderBackend(
    private val cacheDir: File,
    override val isSupported: Boolean = true,
) : VoiceRecorderBackend {
    override val state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    var cancelled = false
    var stopCount = 0
    var failNextStart = false
    var failNextStop = false
    var lastStartOutput: File? = null
    private var outputFile: File? = null

    override fun start(outputFile: File) {
        lastStartOutput = outputFile
        if (failNextStart) {
            failNextStart = false
            outputFile.parentFile?.mkdirs()
            outputFile.writeText("partial")
            error("simulated start failure")
        }
        this.outputFile = outputFile
        state.value = RecorderState.Recording(0L)
    }

    override fun stop(): RecordedAudio {
        stopCount += 1
        if (failNextStop) {
            failNextStop = false
            error("simulated stop failure")
        }
        val file = outputFile ?: File.createTempFile("voice_test", ".ogg", cacheDir)
        file.parentFile?.mkdirs()
        file.writeBytes("OggS".encodeToByteArray())
        val recording = RecordedAudio(file, 1_000L, file.length())
        state.value = RecorderState.Completed(recording)
        return recording
    }

    override fun cancel() {
        cancelled = true
        state.value = RecorderState.Idle
    }

    override fun close() = cancel()
}
