package network.columba.app.ui.screens

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.viewmodel.CallInitiationFailure
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Contract for [CallInitiationFailure.messageResource], the only survivor of the
 * dead-code cleanup in the `voiceCallStatusText` removal (issue 101 finding;
 * `VoiceCallScreen` renders its own status labels inline, so the helper's
 * decision logic was deleted along with its tests).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallStatusTextTest {
    @Test
    fun everyInitiationFailureMapsToItsOwnMessage() {
        val expected =
            mapOf(
                CallInitiationFailure.INVALID_IDENTITY to R.string.call_error_invalid_identity,
                CallInitiationFailure.LOCAL_IDENTITY_CHANGED to R.string.call_error_local_identity_changed,
                CallInitiationFailure.REMOTE_IDENTITY_UNAVAILABLE to R.string.call_error_remote_identity_unavailable,
                CallInitiationFailure.BLOCKED_IDENTITY to R.string.call_error_blocked_identity,
                CallInitiationFailure.TELEPHONY_DESTINATION_UNAVAILABLE to R.string.call_error_destination_unavailable,
                CallInitiationFailure.MICROPHONE_PERMISSION_DENIED to R.string.call_error_microphone_permission,
                CallInitiationFailure.SERVICE_FAILURE to R.string.call_error_service_failure,
            )

        assertEquals(expected, CallInitiationFailure.entries.associateWith { it.messageResource() })
        assertEquals(
            "two initiation failures resolve to the same user-facing message",
            expected.size,
            expected.values
                .map { resText(it) }
                .distinct()
                .size,
        )
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
