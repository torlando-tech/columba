package network.columba.app.rns.host.manager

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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
 * notification must be swapped back to the normal one — otherwise the `ONGOING`,
 * non-dismissible call chip lingers on the lock screen forever.
 *
 * The regression these pin: the swap-back is a `Service.startForeground()` Binder call
 * that can fail (process-teardown race, Android 14+ FGS type/permission checks). When
 * it fails, [ServiceNotificationManager.startForeground] must still post the normal
 * notification via a `NotificationManager.notify()` fallback — `activeCall` is already
 * null at that point, so every later `setCallState(null)` early-returns on
 * `activeCall == call` and would never replace the stale chip on its own.
 *
 * `Service.startForeground` is `final` (and `Service.onBind` abstract), so the service
 * is a MockK stub rather than a subclass; the stub stands in for the platform's
 * "post this as the foreground notification" behavior (or its failure).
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
    }

    /** Simulate the platform accepting the foreground notification: post it for real. */
    private fun stubStartForegroundToPost() {
        every { service.startForeground(any(), any<Notification>(), any()) } answers {
            notificationManager.notify(firstArg(), secondArg())
        }
    }

    /** Simulate the Binder/FGS failure that leaves the previously posted notification in place. */
    private fun stubStartForegroundToFail() {
        every { service.startForeground(any(), any<Notification>(), any()) } throws
            IllegalStateException("startForeground failed (simulated Binder/FGS failure)")
    }

    private fun postedNotification(): Notification? =
        shadowNotificationManager.getNotification(ServiceNotificationManager.NOTIFICATION_ID)

    @Test
    fun `active call posts the ongoing-call CallStyle notification`() {
        stubStartForegroundToPost()
        manager.setCallState(service, ServiceNotificationManager.ActiveCall("aabbccdd", "Maya", 1_000L))

        val notification = postedNotification()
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
    fun `clearing a call posts the normal notification`() {
        stubStartForegroundToPost()
        manager.setCallState(service, ServiceNotificationManager.ActiveCall("aabbccdd", "Maya", 1_000L))
        assertEquals(
            "Precondition: ongoing-call notification during the call",
            ServiceNotificationManager.CHANNEL_ID_CALL,
            postedNotification()!!.channelId,
        )
        assertEquals(
            "Precondition: the during-call notification must carry the ongoing-call type",
            Notification.CallStyle.CALL_TYPE_ONGOING,
            postedNotification()!!.extras?.getInt(Notification.EXTRA_CALL_TYPE) ?: Notification.CallStyle.CALL_TYPE_UNKNOWN,
        )

        manager.setCallState(service, null)

        assertEquals(
            "After the call ends the notification must fall back to the normal one",
            ServiceNotificationManager.CHANNEL_ID,
            postedNotification()!!.channelId,
        )
        assertNotEquals(
            "After the call ends the replacement must not be an ongoing-call notification",
            Notification.CallStyle.CALL_TYPE_ONGOING,
            postedNotification()!!.extras?.getInt(Notification.EXTRA_CALL_TYPE) ?: Notification.CallStyle.CALL_TYPE_UNKNOWN,
        )
    }

    @Test
    fun `clearing a call whose startForeground fails still replaces the stale call chip`() {
        stubStartForegroundToPost()
        manager.setCallState(service, ServiceNotificationManager.ActiveCall("aabbccdd", "Maya", 1_000L))
        assertEquals(
            "Precondition: ongoing-call notification during the call",
            ServiceNotificationManager.CHANNEL_ID_CALL,
            postedNotification()!!.channelId,
        )

        // The call ends, but the clearing startForeground() Binder call throws. The
        // notify() fallback must still swap in the normal notification so the
        // non-dismissible ongoing-call chip does not linger on the lock screen.
        stubStartForegroundToFail()
        manager.setCallState(service, null)

        val notification = postedNotification()
        assertNotNull("A notification should still be posted after the failed clear", notification)
        assertEquals(
            "After a failed clear the notification must fall back to the normal one",
            ServiceNotificationManager.CHANNEL_ID,
            notification!!.channelId,
        )
        assertNotEquals(
            "After a failed clear the replacement must not be an ongoing-call notification",
            Notification.CallStyle.CALL_TYPE_ONGOING,
            notification.extras?.getInt(Notification.EXTRA_CALL_TYPE) ?: Notification.CallStyle.CALL_TYPE_UNKNOWN,
        )
    }

    @Test
    fun `recovered foreground via repostNotification still replaces stale chip on failed clear`() {
        // Start of call: the initial startForeground() Binder call fails, so the
        // service never enters the foreground and `foregroundActive` stays false.
        stubStartForegroundToFail()
        manager.setCallState(service, ServiceNotificationManager.ActiveCall("aabbccdd", "Maya", 1_000L))
        assertNull(
            "Precondition: the failed start posted no notification",
            postedNotification(),
        )

        // A later network-status update reposts the notification through
        // repostNotification(); this startForeground() succeeds and attaches the
        // ongoing-call chip to the now-foreground service. The manager must treat
        // the service as foreground-active again — otherwise the fallback below
        // stays gated off.
        stubStartForegroundToPost()
        manager.updateNotification("READY")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(
            "Precondition: the recovered post put the ongoing-call chip up",
            ServiceNotificationManager.CHANNEL_ID_CALL,
            postedNotification()!!.channelId,
        )

        // The call ends, but the clearing startForeground() throws again. Since the
        // chip was successfully attached via repostNotification, the notify() fallback
        // must fire and swap in the normal notification.
        stubStartForegroundToFail()
        manager.setCallState(service, null)

        val notification = postedNotification()
        assertNotNull("A notification should still be posted after the failed clear", notification)
        assertEquals(
            "After a failed clear the notification must fall back to the normal one",
            ServiceNotificationManager.CHANNEL_ID,
            notification!!.channelId,
        )
        assertNotEquals(
            "After a failed clear the replacement must not be an ongoing-call notification",
            Notification.CallStyle.CALL_TYPE_ONGOING,
            notification.extras?.getInt(Notification.EXTRA_CALL_TYPE) ?: Notification.CallStyle.CALL_TYPE_UNKNOWN,
        )
    }

    @Test
    fun `a failed first startForeground posts no standalone notification`() {
        // The service has never entered the foreground (the very first startForeground()
        // fails), so there is no attached notification to replace. The notify() fallback
        // must stay gated: posting here would create a standalone notification that
        // stopForeground(STOP_FOREGROUND_REMOVE) cannot remove when the service stops,
        // leaving a fresh lingering chip, the very thing this fallback must not cause.
        stubStartForegroundToFail()
        manager.setCallState(service, ServiceNotificationManager.ActiveCall("aabbccdd", "Maya", 1_000L))

        assertNull(
            "No notification should be posted when the service never reached the foreground",
            postedNotification(),
        )
    }
}
