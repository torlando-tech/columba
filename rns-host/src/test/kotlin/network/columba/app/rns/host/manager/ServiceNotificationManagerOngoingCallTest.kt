package network.columba.app.rns.host.manager

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.os.Looper
import io.mockk.every
import io.mockk.mockk
import network.columba.app.rns.host.state.ServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Unit tests for the ongoing-call (CallStyle) foreground notification lifecycle.
 *
 * The ongoing-call notification is the service's own foreground notification while a
 * call is Active (SystemUI only draws its lock-screen / status-bar call chip for a
 * CallStyle notification enqueued through `startForeground`). When the call ends the
 * notification must be removed or swapped back to the normal one.
 *
 * The regression these pin: `ServiceNotificationManager` posts the call at its own
 * notification ID ([ServiceNotificationManager.NOTIFICATION_ID_CALL]) and the normal
 * service notification at [ServiceNotificationManager.NOTIFICATION_ID]. Android's
 * `ActiveServices.setServiceForegroundInnerLocked` cancels the previous foreground
 * notification when the ID changes and only then posts the new one. That cancellation
 * is what clears a stale call chip when the end-of-call normal notification is dropped
 * (e.g. its channel is blocked) or when the end-of-call `startForeground()` throws
 * before reaching the ID switch (the explicit `stopForeground(STOP_FOREGROUND_REMOVE)`
 * fallback covers the latter).
 *
 * `Service.startForeground` is `final` (and `Service.onBind` abstract), so the service
 * is a MockK stub rather than a subclass. The stub emulates the platform's ID-switch
 * cancellation, foreground post, and failure paths.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ServiceNotificationManagerOngoingCallTest {
    private lateinit var context: Context
    private lateinit var notificationManager: NotificationManager
    private lateinit var shadowNotificationManager: org.robolectric.shadows.ShadowNotificationManager
    private lateinit var manager: ServiceNotificationManager
    private lateinit var state: ServiceState
    private lateinit var service: Service
    private var foregroundId: Int? = null
    private var rejectNormalChannel = false
    private var startForegroundCalls = 0
    private var lastStartForegroundTypes: Int? = null

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowNotificationManager = shadowOf(notificationManager)
        state = ServiceState()
        state.networkStatus.set("READY")
        manager = ServiceNotificationManager(context, state)
        manager.createNotificationChannel()
        service = mockk()
        foregroundId = null
        rejectNormalChannel = false
        startForegroundCalls = 0
        lastStartForegroundTypes = null
    }

    /**
     * Simulate AMS accepting the foreground notification: cancel the previous foreground
     * ID when the ID changes, then post the new notification unless the normal channel is
     * configured as blocked.
     */
    private fun stubStartForegroundToPost() {
        every { service.startForeground(any(), any<Notification>(), any()) } answers {
            startForegroundCalls++
            lastStartForegroundTypes = thirdArg<Int>()
            val id = firstArg<Int>()
            val notification = secondArg<Notification>()
            val previous = foregroundId
            if (previous != null && previous != id) notificationManager.cancel(previous)
            if (!rejectNormalChannel || notification.channelId == ServiceNotificationManager.CHANNEL_ID_CALL) {
                notificationManager.notify(id, notification)
            }
            foregroundId = id
        }
        every { service.stopForeground(any<Int>()) } answers {
            foregroundId?.let { notificationManager.cancel(it) }
            foregroundId = null
        }
    }

    /** Simulate the Binder/FGS failure that leaves the previously posted notification in place. */
    private fun stubStartForegroundToFail() {
        every { service.startForeground(any(), any<Notification>(), any()) } answers {
            startForegroundCalls++
            error("startForeground failed (simulated Binder/FGS failure)")
        }
    }

    /**
     * Fail only the first startForeground() call, then accept later calls. The retry after
     * stopForeground(STOP_FOREGROUND_REMOVE) then restores the normal foreground post.
     */
    private fun stubStartForegroundToFailOnce() {
        var attempts = 0
        every { service.startForeground(any(), any<Notification>(), any()) } answers {
            startForegroundCalls++
            lastStartForegroundTypes = thirdArg<Int>()
            if (attempts++ == 0) {
                error("startForeground failed once (simulated Binder/FGS failure)")
            }
            val id = firstArg<Int>()
            val notification = secondArg<Notification>()
            val previous = foregroundId
            if (previous != null && previous != id) notificationManager.cancel(previous)
            notificationManager.notify(id, notification)
            foregroundId = id
        }
        every { service.stopForeground(any<Int>()) } answers {
            foregroundId?.let { notificationManager.cancel(it) }
            foregroundId = null
        }
    }

    private fun postedNotification(id: Int = ServiceNotificationManager.NOTIFICATION_ID): Notification? = shadowNotificationManager.getNotification(id)

    private fun activeCall(): ServiceNotificationManager.ActiveCall = ServiceNotificationManager.ActiveCall("aabbccdd", "Maya", 1_000L)

    private fun assertOngoingCallNotification(notification: Notification?) {
        assertNotNull("An active call should post a foreground notification", notification)
        assertEquals(
            "During a call the notification must be the ongoing-call (CallStyle) one",
            ServiceNotificationManager.CHANNEL_ID_CALL,
            notification!!.channelId,
        )
        assertEquals(
            "The ongoing-call notification must carry the ongoing-call type SystemUI keys its chip off",
            Notification.CallStyle.CALL_TYPE_ONGOING,
            notification.extras?.getInt(Notification.EXTRA_CALL_TYPE) ?: Notification.CallStyle.CALL_TYPE_UNKNOWN,
        )
        assertEquals(
            "The ongoing-call notification must be in the call category",
            Notification.CATEGORY_CALL,
            notification.category,
        )
    }

    @Test
    fun `identical repost content does not request another startForeground`() {
        stubStartForegroundToPost()
        manager.startForeground(service)
        assertEquals("First startForeground must post", 1, startForegroundCalls)

        manager.updateNotification("READY")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Identical content repost must be skipped", 1, startForegroundCalls)

        // Explicit startForeground reassertions (permission/service restarts) still post.
        manager.startForeground(service)
        assertEquals(2, startForegroundCalls)
    }

    @Test
    fun `changed status, disconnect and call transitions still request startForeground`() {
        stubStartForegroundToPost()
        manager.startForeground(service)
        assertEquals(1, startForegroundCalls)

        manager.updateNotification("CONNECTING")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Changed network status must post", 2, startForegroundCalls)

        manager.updateNotification("READY")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Changing status back must post", 3, startForegroundCalls)

        manager.updateRNodeStatus(false, "RNodeInterface[BLE]")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Disconnect transition must post", 4, startForegroundCalls)
        assertTrue(
            postedNotification()!!.extras.getString("android.bigText")!!.contains("(RNode disconnected)"),
        )

        manager.updateRNodeStatus(false, "RNodeInterface[BLE]")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Unchanged disconnect state must not churn the foreground post", 4, startForegroundCalls)

        manager.updateRNodeStatus(true, "RNodeInterface[BLE]")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Disconnect clearing transition must post", 5, startForegroundCalls)

        manager.setCallState(service, activeCall())
        assertEquals("Call start must post", 6, startForegroundCalls)
        manager.setCallState(service, activeCall().copy(peerName = "Nova"))
        assertEquals("Changed call identity/name must post", 7, startForegroundCalls)
        manager.setCallState(service, null)
        assertEquals("Call end must post", 8, startForegroundCalls)
    }

    @Test
    fun `permission-granted call foreground transition posts microphone type`() {
        stubStartForegroundToPost()
        manager.setCallState(service, activeCall())
        assertEquals(1, startForegroundCalls)
        assertEquals(
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            lastStartForegroundTypes,
        )

        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        manager.startForeground(service)
        assertEquals(2, startForegroundCalls)
        assertEquals(
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            lastStartForegroundTypes,
        )
    }

    @Test
    fun `active call posts the ongoing-call CallStyle notification at the call notification id`() {
        stubStartForegroundToPost()
        manager.setCallState(service, activeCall())

        assertOngoingCallNotification(postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL))
        assertNull(
            "The normal service notification must not remain under its own id during a call",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID),
        )
        assertEquals(ServiceNotificationManager.NOTIFICATION_ID_CALL, foregroundId)
    }

    @Test
    fun `service foreground switches between normal and call notification ids`() {
        stubStartForegroundToPost()

        manager.startForeground(service)
        assertEquals(
            "Without a call the service foreground uses the normal notification",
            ServiceNotificationManager.CHANNEL_ID,
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID)!!.channelId,
        )
        assertNull(postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL))

        manager.setCallState(service, activeCall())
        assertEquals(
            "A live call switches the foreground notification to the call id",
            ServiceNotificationManager.NOTIFICATION_ID_CALL,
            foregroundId,
        )
        assertOngoingCallNotification(postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL))
        assertNull(postedNotification(ServiceNotificationManager.NOTIFICATION_ID))

        manager.setCallState(service, null)
        assertEquals(
            "Ending the call switches back to the normal notification id",
            ServiceNotificationManager.NOTIFICATION_ID,
            foregroundId,
        )
        assertEquals(
            "After the call ends the notification must fall back to the normal one",
            ServiceNotificationManager.CHANNEL_ID,
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID)!!.channelId,
        )
        assertNull(
            "The call notification id must be cancelled by the id switch",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL),
        )
    }

    @Test
    fun `clearing a call whose startForeground fails once still replaces the stale chip`() {
        stubStartForegroundToPost()
        manager.setCallState(service, activeCall())
        assertOngoingCallNotification(postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL))

        // The call ends, but the ID-switching startForeground() throws before AMS can
        // cancel the call ID. The manager must stopForeground(STOP_FOREGROUND_REMOVE)
        // first, then retry attaching the normal notification.
        stubStartForegroundToFailOnce()
        manager.setCallState(service, null)

        assertNull(
            "The stale call notification must be removed even when the first clear post throws",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL),
        )
        assertEquals(
            "The retried foreground post must restore the normal notification",
            ServiceNotificationManager.CHANNEL_ID,
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID)!!.channelId,
        )
        assertEquals(ServiceNotificationManager.NOTIFICATION_ID, foregroundId)
    }

    @Test
    fun `clearing a call whose startForeground keeps failing removes the stale call chip`() {
        stubStartForegroundToPost()
        manager.setCallState(service, activeCall())
        assertOngoingCallNotification(postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL))

        stubStartForegroundToFail()
        manager.setCallState(service, null)

        assertNull(
            "A failed retry must not leave the ongoing-call notification behind",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL),
        )
        assertNull(
            "Failed retries must not post a standalone normal notification that stopForeground cannot clean up",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID),
        )
        assertNull(foregroundId)
    }

    @Test
    fun `clearing a call removes the chip even when the normal channel rejects the replacement`() {
        // Simulate a blocked/disabled reticulum_service channel: the end-of-call normal
        // post is accepted by AMS as the new foreground id but dropped by NMS, so the old
        // CallStyle notification must be cancelled by the ID switch before that happens.
        rejectNormalChannel = true
        stubStartForegroundToPost()
        manager.setCallState(service, activeCall())
        assertOngoingCallNotification(postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL))

        manager.setCallState(service, null)

        assertNull(
            "The old CallStyle entry must be cancelled by the notification id switch",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL),
        )
        assertNull(
            "Precondition: the blocked normal channel drops the replacement notification",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID),
        )
        assertEquals(ServiceNotificationManager.NOTIFICATION_ID, foregroundId)
    }

    @Test
    fun `recovered foreground via repostNotification still removes stale chip on failed clear`() {
        // Start of call: the initial startForeground() Binder call fails, so the
        // service never enters the foreground and `foregroundActive` stays false.
        stubStartForegroundToFail()
        manager.setCallState(service, activeCall())
        assertNull(
            "Precondition: the failed start posted no notification",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL),
        )

        // A later network-status update reposts the notification through the current-state
        // repost path; this startForeground() succeeds and attaches the ongoing-call chip
        // to the now-foreground service.
        stubStartForegroundToPost()
        manager.updateNotification("READY")
        shadowOf(Looper.getMainLooper()).idle()
        assertOngoingCallNotification(postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL))
        assertEquals(ServiceNotificationManager.NOTIFICATION_ID_CALL, foregroundId)

        // The call ends, but the clearing ID-switch startForeground() throws. Since the
        // chip was attached, the manager must clear it with stopForeground() before any retry.
        stubStartForegroundToFail()
        manager.setCallState(service, null)

        assertNull(
            "The stale call chip must be removed after a failed clear post",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL),
        )
        assertNull(
            "A failed retry must not leave a standalone normal notification",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID),
        )
        assertNull(foregroundId)
    }

    @Test
    fun `a failed first startForeground posts no standalone notification`() {
        // The service has never entered the foreground (the very first startForeground()
        // fails), so there is no attached notification to replace. The notify() fallback
        // must stay gated: posting here would create a standalone notification that
        // stopForeground(STOP_FOREGROUND_REMOVE) cannot remove when the service stops,
        // leaving a fresh lingering entry, the very thing this fallback must not cause.
        stubStartForegroundToFail()
        manager.setCallState(service, activeCall())

        assertNull(
            "No call notification should be posted when the service never reached the foreground",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID_CALL),
        )
        assertNull(
            "No normal notification should be posted when the service never reached the foreground",
            postedNotification(ServiceNotificationManager.NOTIFICATION_ID),
        )
    }

    @Test
    @Config(sdk = [30])
    fun `failed same-id call foreground post retries on identical update`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        var attempt = 0
        every { service.startForeground(any(), any<Notification>(), any()) } answers {
            startForegroundCalls++
            lastStartForegroundTypes = thirdArg<Int>()
            if (attempt++ == 1) error("startForeground failed on call start")
            val id = firstArg<Int>()
            val notification = secondArg<Notification>()
            notificationManager.notify(id, notification)
            foregroundId = id
        }
        every { service.stopForeground(any<Int>()) } answers {
            foregroundId?.let { notificationManager.cancel(it) }
            foregroundId = null
        }

        manager.startForeground(service)
        assertEquals(1, startForegroundCalls)
        manager.setCallState(service, activeCall())
        assertEquals(2, startForegroundCalls)
        assertEquals(ServiceNotificationManager.NOTIFICATION_ID, foregroundId)
        assertNotNull(postedNotification())

        manager.updateNotification("READY")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            "Identical update must retry startForeground after the fallback invalidates the key",
            3,
            startForegroundCalls,
        )
        assertEquals(
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            lastStartForegroundTypes,
        )
    }

    @Test
    fun `dismissed foreground notification is restored on identical update`() {
        stubStartForegroundToPost()
        manager.startForeground(service)
        assertEquals(1, startForegroundCalls)

        notificationManager.cancel(ServiceNotificationManager.NOTIFICATION_ID)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(
            "Precondition: the foreground notification was dismissed",
            postedNotification(),
        )

        manager.updateNotification("READY")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            "A dismissed notification must be reposted even when content is unchanged",
            2,
            startForegroundCalls,
        )
        assertNotNull(postedNotification())
    }
}
