package network.columba.app.telemetry

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.Message
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Reproduction of COLUMBA-F6: a spurious ANR report whose main-thread stack is pure framework
 * (`Looper.loopOnce` / `CompatChanges.isChangeEnabled`). While the Choreographer holds a sync
 * barrier across a frame's traversal, the main looper keeps running asynchronous messages
 * (input, frames) but suspends ordinary ones. A tick posted as an ordinary message therefore
 * freezes on a main thread that is still responsive, and the watchdog reports a stall.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnrWatchdogBarrierTest {
    private val stalls = ConcurrentLinkedQueue<ApplicationNotResponding>()
    private lateinit var watchdog: AnrWatchdog

    @Before
    fun setUp() {
        stalls.clear()
    }

    @After
    fun tearDown() {
        if (this::watchdog.isInitialized) watchdog.stop()
    }

    private fun startWatchdog() {
        watchdog =
            AnrWatchdog(
                context = Application(),
                onStall = { stalls.add(it) },
                thresholdMillis = THRESHOLD_MILLIS,
                rateLimitMillis = 0,
                watchIntervalMillis = 50,
                nowMillis = { System.nanoTime() / 1_000_000 },
                visible = { true },
            )
        watchdog.start()
    }

    /** Posts a never-removed sync barrier, exactly what the Choreographer holds during traversal. */
    private fun postSyncBarrier() {
        val looper = Looper.getMainLooper()
        val queue = looper.javaClass.getMethod("getQueue").invoke(looper)
        queue.javaClass.getMethod("postSyncBarrier").invoke(queue)
    }

    /** Simulates the async message stream (input, Choreographer frames) a responsive UI runs. */
    private fun startAsyncTraffic(handler: Handler) {
        val traffic =
            object : Runnable {
                override fun run() {
                    val message = Message.obtain(handler, this)
                    message.isAsynchronous = true
                    handler.sendMessageDelayed(message, 10)
                }
            }
        val message = Message.obtain(handler, traffic)
        message.isAsynchronous = true
        handler.sendMessage(message)
    }

    /** Pumps the main looper for [wallMillis] of real time; delayed tasks use the scheduler clock. */
    private fun pumpLooper(wallMillis: Long) {
        val shadow = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(wallMillis)
        while (System.nanoTime() < deadline) {
            shadow.idleFor(250, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    @Test
    fun `responsive main thread behind a sync barrier reports no stall`() {
        val handler = Handler(Looper.getMainLooper())
        postSyncBarrier()
        startAsyncTraffic(handler)
        startWatchdog()

        pumpLooper(wallMillis = 2 * THRESHOLD_MILLIS)

        assertTrue(
            "Watchdog reported a stall on a main thread that kept dispatching async messages: " +
                stalls.joinToString { it.message ?: "" },
            stalls.isEmpty(),
        )
    }

    @Test
    fun `genuinely frozen main thread behind a sync barrier still reports the stall`() {
        // Barrier up, no async traffic, and the looper is never pumped: the main thread
        // cannot run the tick, exactly like a real blocked thread.
        startWatchdog()

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (stalls.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(50)
        }

        assertTrue("Genuinely blocked main thread was not reported", stalls.isNotEmpty())
    }

    private companion object {
        const val THRESHOLD_MILLIS = 1_000L
    }
}
