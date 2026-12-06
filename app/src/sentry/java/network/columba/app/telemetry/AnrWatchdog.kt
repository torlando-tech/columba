package network.columba.app.telemetry

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong

/** Synthetic stall event. Message is a fixed numeric phrase; frames are the main thread's own. */
internal class ApplicationNotResponding(
    blockedMillis: Long,
    mainThreadFrames: Array<StackTraceElement>,
) : RuntimeException("Main thread blocked for $blockedMillis ms") {
    init {
        stackTrace = mainThreadFrames
    }
}

/**
 * Pure stall decision, kept free of Android types so thresholds are unit-testable. A tick is any
 * work the main looper completed; no tick movement while visible means the main thread is blocked.
 */
internal class AnrStallTracker(
    private val thresholdMillis: Long,
    private val rateLimitMillis: Long,
) {
    private var lastTick = -1L
    private var lastTickAtMillis = 0L
    private var capturedAtMillis: Long? = null
    private var episodeCaptured = false

    /** Returns the blocked duration when this cycle must capture, or null. */
    fun cycle(
        tick: Long,
        nowMillis: Long,
        visible: Boolean,
    ): Long? {
        if (tick != lastTick) {
            lastTick = tick
            lastTickAtMillis = nowMillis
            episodeCaptured = false
            return null
        }
        if (!visible || episodeCaptured) return null
        val limited = capturedAtMillis?.let { nowMillis - it < rateLimitMillis } ?: false
        if (limited) return null
        val blocked = nowMillis - lastTickAtMillis
        if (blocked < thresholdMillis) return null
        capturedAtMillis = nowMillis
        episodeCaptured = true
        return blocked
    }
}

/**
 * Consent-scoped main-thread stall detector built on the core SDK only. A ticker posted on the
 * main looper advances a counter; a low-priority watchdog thread captures one synthetic
 * [ApplicationNotResponding] with the main thread's current frames when the counter stops while
 * the process is visible. Background stalls never capture, each stall episode captures once, and
 * captures are rate-limited. No system ANR files, no thread dumps of other processes.
 */
internal class AnrWatchdog(
    context: Context,
    private val onStall: (ApplicationNotResponding) -> Unit,
    thresholdMillis: Long = STALL_THRESHOLD_MILLIS,
    rateLimitMillis: Long = CAPTURE_RATE_LIMIT_MILLIS,
) {
    private val mainThread = Looper.getMainLooper().thread
    private val ticks = AtomicLong()
    private val tracker = AnrStallTracker(thresholdMillis, rateLimitMillis)
    private var handler: Handler? = null
    private var ticker: Runnable? = null
    private var worker: Thread? = null

    fun start() {
        synchronized(this) {
            if (worker != null) return
            val mainHandler = Handler(Looper.getMainLooper())
            val tick =
                object : Runnable {
                    override fun run() {
                        ticks.incrementAndGet()
                        mainHandler.postDelayed(this, TICK_INTERVAL_MILLIS)
                    }
                }
            handler = mainHandler
            ticker = tick
            mainHandler.post(tick)
            worker =
                Thread { watch() }.apply {
                    name = "columba-anr-watchdog"
                    priority = Thread.MIN_PRIORITY
                    isDaemon = true
                    start()
                }
        }
    }

    fun stop() {
        synchronized(this) {
            val mainHandler = handler
            val tick = ticker
            if (mainHandler != null && tick != null) mainHandler.removeCallbacks(tick)
            handler = null
            ticker = null
            worker?.interrupt()
            worker = null
            ticks.set(0)
        }
    }

    private fun watch() {
        val processInfo = ActivityManager.RunningAppProcessInfo()
        while (true) {
            try {
                Thread.sleep(WATCH_INTERVAL_MILLIS)
            } catch (_: InterruptedException) {
                return
            }
            ActivityManager.getMyMemoryState(processInfo)
            val visible = processInfo.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            val blocked = tracker.cycle(ticks.get(), SystemClock.elapsedRealtime(), visible)
            if (blocked != null) {
                try {
                    onStall(ApplicationNotResponding(blocked, mainThread.stackTrace))
                } catch (_: Exception) {
                    // Capture must never kill the watchdog; a dropped stall is acceptable.
                }
            }
        }
    }

    companion object {
        private const val TICK_INTERVAL_MILLIS = 250L
        private const val WATCH_INTERVAL_MILLIS = 500L
        private const val STALL_THRESHOLD_MILLIS = 5_000L
        private const val CAPTURE_RATE_LIMIT_MILLIS = 60_000L
    }
}
