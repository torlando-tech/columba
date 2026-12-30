package network.columba.app.telemetry

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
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
 * work the main looper completed; no tick movement while visible means the main thread is blocked,
 * except when a foreground transition follows a long watchdog-cycle gap (a background process
 * freeze).
 *
 * Caller contract: [cycle]'s `nowMillis` must come from the same clock domain the tick is
 * scheduled on — `uptimeMillis`, which pauses while the CPU is suspended. The production incident
 * behind COLUMBA-2V/F3/F4/F8/FA/FB was measuring stall time with `elapsedRealtime` (which keeps
 * counting through deep sleep and process freeze) while the tick's `Handler.postDelayed` used
 * uptime: every wake-from-sleep with the app visible looked like a 5-second main-thread stall,
 * with a wake-instant stack of whatever the main thread happened to be running.
 */
internal class AnrStallTracker(
    private val thresholdMillis: Long,
    private val rateLimitMillis: Long,
) {
    private var lastTick = -1L
    private var lastTickAtMillis = 0L
    private var capturedAtMillis: Long? = null
    private var episodeCaptured = false
    private var lastCycleAtMillis: Long? = null
    private var lastVisible = false
    private var freezeGapPending = false

    /** Returns the blocked duration when this cycle must capture, or null. */
    fun cycle(
        tick: Long,
        nowMillis: Long,
        visible: Boolean,
    ): Long? {
        val cycleGap = lastCycleAtMillis?.let { nowMillis - it }
        val longGap = cycleGap != null && cycleGap >= thresholdMillis
        val foregroundAfterGap = visible && (freezeGapPending || (longGap && !lastVisible))
        lastCycleAtMillis = nowMillis
        lastVisible = visible
        if (tick != lastTick) {
            freezeGapPending = false
            lastTick = tick
            lastTickAtMillis = nowMillis
            episodeCaptured = false
            return null
        }
        if (foregroundAfterGap) {
            // A background process freeze advances uptime without running either thread.
            // The unobserved gap cannot be attributed to a main-thread stall (COLUMBA-G0).
            freezeGapPending = false
            lastTick = tick
            lastTickAtMillis = nowMillis
            episodeCaptured = false
            return null
        }
        if (longGap && !visible) {
            // Background cycles must not forget the gap before foreground or tick progress.
            freezeGapPending = true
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
    private val watchIntervalMillis: Long = WATCH_INTERVAL_MILLIS,
    private val nowMillis: () -> Long = DEFAULT_NOW_MILLIS,
    private val visible: () -> Boolean = DEFAULT_VISIBLE,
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
                        postTick(mainHandler, this, TICK_INTERVAL_MILLIS)
                    }
                }
            handler = mainHandler
            ticker = tick
            postTick(mainHandler, tick)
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

    /**
     * Posts the tick as an asynchronous message. A sync barrier — which the Choreographer holds
     * across every frame's traversal — suspends ordinary messages while the main thread keeps
     * running asynchronous ones, input included. An ordinary tick therefore freezes on a
     * responsive main thread that is busy drawing or dispatching, and the watchdog reports a
     * spurious stall (COLUMBA-F6). Riding past barriers like input does makes the tick freeze
     * only when the main thread truly cannot run messages.
     */
    private fun postTick(
        mainHandler: Handler,
        tick: Runnable,
        delayMillis: Long = 0L,
    ) {
        val message = Message.obtain(mainHandler, tick)
        message.isAsynchronous = true
        mainHandler.sendMessageDelayed(message, delayMillis)
    }

    private fun watch() {
        while (true) {
            try {
                Thread.sleep(watchIntervalMillis)
            } catch (_: InterruptedException) {
                return
            }
            val blocked = tracker.cycle(ticks.get(), nowMillis(), visible())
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

        /**
         * Same clock domain the tick is scheduled on ([android.os.Handler.postDelayed] uses
         * uptime), so time spent in deep sleep or a frozen process is never counted as
         * main-thread blocking. Using `elapsedRealtime` here produced one false
         * [ApplicationNotResponding] per wake-from-sleep while the app was visible (COLUMBA-2V,
         * ~1,500 events).
         */
        internal val DEFAULT_NOW_MILLIS: () -> Long = SystemClock::uptimeMillis

        private val DEFAULT_VISIBLE: () -> Boolean = {
            val processInfo = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(processInfo)
            processInfo.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
        }
    }
}
