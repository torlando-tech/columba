package network.columba.app.telemetry

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import com.sun.net.httpserver.HttpServer
import io.sentry.NoOpLogger
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.android.core.AnrV2Integration
import io.sentry.android.core.cache.AndroidEnvelopeCache
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import io.sentry.protocol.SentryThread
import io.sentry.util.HintUtils
import network.columba.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import java.io.File
import java.net.InetSocketAddress
import java.util.Date
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExitAnrTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun `consent boundary survives restart but never revocation or a build change`() {
        val store = CrashReportingConsentStore(context)
        store.writeConsent(true)
        assertEquals(100L, store.reportingSince("build", 100))
        assertEquals(100L, CrashReportingConsentStore(context).reportingSince("build", 200))
        store.writeConsent(false)
        store.writeConsent(true)
        assertEquals(300L, store.reportingSince("build", 300))
        assertEquals(400L, store.reportingSince("new", 400))
        store.requireCachePurge()
        assertEquals(500L, store.reportingSince("new", 500))
    }

    @Test
    fun `check unrounded exit time and require an unambiguous main thread`() {
        val policy = SentryPrivacyPolicy("release", "production")
        val source = AnrV2Integration.AnrV2Hint(100, NoOpLogger.getInstance(), 1234, true, false)
        val hint = HintUtils.createWithTypeCheckHint(source)
        val event = SentryEvent(Date(1234))
        val main =
            SentryThread().apply {
                isMain = true
                stacktrace = SentryStackTrace(listOf(SentryStackFrame().apply { function = "draw" }))
            }
        assertNull(policy.sanitizeCapture(event, hint, 1000, 2000))
        event.threads = listOf(main, main)
        assertNull(policy.sanitizeCapture(event, hint, 1000, 2000))
        event.threads = listOf(main)
        assertNull(policy.sanitizeCapture(event, hint, 1234, 2000))
        assertNull(policy.sanitizeCapture(event, hint, 1300, 2000))
        assertNull(policy.sanitizeCapture(event, hint, 1000, 1200))
        assertEquals(0L, policy.sanitizeCapture(event, hint, 1000, 2000)?.timestamp?.time)
    }

    @Test
    fun `SDK reads exit history and sends only main frames with a local deduplication marker`() {
        val timestamp = System.currentTimeMillis() - 60_000
        val store = CrashReportingConsentStore(context)
        store.writeConsent(true)
        store.reportingSince(SentryCrashReporter.loadProguardUuid(context) ?: BuildConfig.VERSION_CODE.toString(), timestamp - 1)
        val dump =
            """
            "main" prio=5 tid=1 Waiting
              at network.columba.app.MapScreen.draw(SECRET.kt:42)

            "SECRET" prio=5 tid=2 Runnable
              at private.Worker.SECRET(Worker.kt:50)

            """.trimIndent()
        val exit =
            ApplicationExitInfoBuilder
                .newBuilder()
                .setReason(ApplicationExitInfo.REASON_ANR)
                .setTimestamp(timestamp)
                .setPid(42)
                .setProcessName(context.packageName)
                .setImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
                .setTraceInputStream(dump.byteInputStream())
                .build()
        shadowOf(context.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(exit)

        val requests = ArrayBlockingQueue<ByteArray>(2)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/1/envelope/") { exchange ->
            exchange.use {
                val body = exchange.requestBody
                val input = if (exchange.requestHeaders.getFirst("Content-Encoding") == "gzip") GZIPInputStream(body) else body
                requests.add(input.use { it.readBytes() })
                exchange.sendResponseHeaders(200, -1)
            }
        }
        server.start()
        val reporter = SentryCrashReporter("http://public@127.0.0.1:${server.address.port}/1")
        try {
            reporter.configure(context, "production")
            reporter.setEnabled(true)
            val payload = requests.poll(10, TimeUnit.SECONDS)
            assertNotNull("Expected SDK exit report", payload)
            Sentry.flush(10_000)
            assertFalse(payload!!.decodeToString().contains("SECRET"))
            val serializer = SentryOptions().serializer
            val envelope = serializer.deserializeEnvelope(payload.inputStream())!!
            val event = envelope.items.single().getEvent(serializer)!!
            assertNull(event.threads)
            assertNull(event.message)
            assertNull(event.contexts[SentryPrivacyPolicy.MEMORY_CONTEXT])
            assertEquals(0L, event.timestamp.time % 3_600_000)
            val exception = event.exceptions!!.single()
            assertEquals("ApplicationNotResponding", exception.type)
            assertEquals("AppExitInfo", exception.mechanism?.type)
            assertEquals(
                "draw",
                exception.stacktrace!!
                    .frames!!
                    .single()
                    .function,
            )
            val marker =
                File(context.cacheDir, SentryCrashReporter.PRIVATE_CACHE)
                    .walkTopDown()
                    .single { it.name == AndroidEnvelopeCache.LAST_ANR_REPORT }
            assertEquals(timestamp.toString(), marker.readText())
            reporter.setEnabled(false)
            assertTrue(!marker.exists())
        } finally {
            reporter.setEnabled(false)
            server.stop(0)
        }
    }
}
