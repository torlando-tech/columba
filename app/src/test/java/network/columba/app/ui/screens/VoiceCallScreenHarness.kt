package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import android.media.AudioDeviceInfo
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.audio.CallMicrophoneAdmissionCoordinator
import network.columba.app.audio.MicrophoneAdmissionArbiter
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.CallAudioRoute
import network.columba.app.rns.api.model.CallState
import network.columba.app.ui.model.CodecProfile
import network.columba.app.viewmodel.CallViewModel
import org.robolectric.Shadows.shadowOf

/**
 * Shared seam for the [VoiceCallScreen] harness classes (issue 100): the real screen over a real
 * [CallViewModel] over a strict `RnsTelephony` double, i.e. the same boundary
 * `VoiceCallScreenProfilePickerTest` already fakes. Nothing below that boundary is real here; the
 * screen, the view model and both in-call sheets are production composables.
 *
 * The state the screen renders is driven through the exposed flows — flip [callStateFlow] or
 * [callModeFlow] and the screen recomposes through the view model, exactly as a live call would.
 * [audioRoutes] is read by the `getCallAudioRoutes` stub, so it is what the route picker and the
 * route label show, including after the screen's own refresh.
 *
 * Naming follows the harness plan (§0.11): this file holds no test class, so CI's filename-based
 * shard discovery (classes in files ending `Test.kt`) cannot mistake it for one.
 */
class VoiceCallScreenHarness(
    initialCallState: CallState = CallState.Active(IDENTITY_HASH),
    initialAudioRoutes: List<CallAudioRoute> = listOf(earpieceRoute),
    peerNickname: String? = PEER_NICKNAME,
    initialProfileCode: Int? = CodecProfile.QUALITY_MEDIUM.code,
    initialCallMode: String? = null,
    initialIsPttActive: Boolean = false,
    initialIsMuted: Boolean = false,
) {
    val callStateFlow = MutableStateFlow(initialCallState)
    val isMutedFlow = MutableStateFlow(initialIsMuted)
    val isPttActiveFlow = MutableStateFlow(initialIsPttActive)
    val activeProfileCodeFlow = MutableStateFlow<Int?>(initialProfileCode)
    val callModeFlow = MutableStateFlow(initialCallMode)

    /**
     * What the `getCallAudioRoutes` stub answers, read per call. The view model queries it once when
     * the call becomes Active, so a change made after construction only reaches the UI through a
     * refresh — which is exactly what the audio control performs on tap.
     */
    var audioRoutes: List<CallAudioRoute> = initialAudioRoutes

    val telephony: RnsTelephony = mockk()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    val viewModel: CallViewModel

    init {
        every { telephony.callState } returns callStateFlow
        every { telephony.isMuted } returns isMutedFlow
        every { telephony.isSpeakerOn } returns MutableStateFlow(false)
        every { telephony.isPttMode } returns MutableStateFlow(false)
        every { telephony.isPttActive } returns isPttActiveFlow
        every { telephony.remoteIdentity } returns MutableStateFlow<String?>(IDENTITY_HASH)
        every { telephony.activeProfileCode } returns activeProfileCodeFlow
        every { telephony.callMode } returns callModeFlow
        every { telephony.hasActiveCall() } returns true

        coEvery { telephony.getCallAudioRoutes() } answers { Result.success(audioRoutes) }
        coEvery { telephony.selectCallAudioRoute(any()) } answers { }
        coEvery { telephony.switchCallProfile(any()) } answers { }
        coEvery { telephony.cycleCallMode() } answers { }
        coEvery { telephony.setPttActive(any()) } answers { }
        coEvery { telephony.setPttActiveLocally(any()) } answers { }
        coEvery { telephony.setMutedLocally(any()) } answers { }
        coEvery { telephony.setCallMuted(any()) } answers { }
        coEvery { telephony.hangupCall() } answers { }
        coEvery { telephony.setEnded() } answers { }
        coEvery { telephony.answerCall() } returns Result.success(Unit)
        coEvery { telephony.initiateCall(any(), any()) } returns Result.success(Unit)
        // The outgoing-call path marks the peer connecting before placing the call. An unstubbed seam
        // method aborts the view model's coroutine here with a "no answer found" MockK failure, so the
        // call itself would never be recorded.
        coEvery { telephony.setConnecting(any()) } answers { }

        val contactRepository = mockk<ContactRepository>()
        if (peerNickname == null) {
            coEvery { contactRepository.getContact(any()) } returns null
        } else {
            val contact = mockk<ContactEntity>()
            every { contact.customNickname } returns peerNickname
            coEvery { contactRepository.getContact(any()) } returns contact
        }
        val announceRepository = mockk<AnnounceRepository>()
        coEvery { announceRepository.getAnnounce(any()) } returns null
        coEvery { announceRepository.findByIdentityHash(any()) } returns null

        viewModel =
            CallViewModel(
                contactRepository = contactRepository,
                announceRepository = announceRepository,
                telephony = telephony,
                callMicrophoneCoordinator =
                    CallMicrophoneAdmissionCoordinator(MicrophoneAdmissionArbiter(), telephony, scope),
            )
    }

    /** The real screen with this rig's view model; everything else stays at the call-site default. */
    @Composable
    fun Screen(
        autoAnswer: Boolean = false,
        profileCode: Int? = null,
        onEndCall: () -> Unit = {},
    ) {
        VoiceCallScreen(
            destinationHash = IDENTITY_HASH,
            onEndCall = onEndCall,
            autoAnswer = autoAnswer,
            profileCode = profileCode,
            viewModel = viewModel,
        )
    }

    /** Records a granted RECORD_AUDIO, the state a call screen is normally opened in. */
    fun grantMicrophonePermission() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    fun close() {
        scope.cancel()
    }

    companion object {
        const val IDENTITY_HASH = "0123456789abcdef0123456789abcdef"

        /** The contact nickname the peer resolves to; longest realistic peer label. */
        const val PEER_NICKNAME = "Alice"

        /** Formatted fallback the view model derives when no contact or announce names the peer. */
        val FORMATTED_HASH: String = "${IDENTITY_HASH.take(6)}...${IDENTITY_HASH.takeLast(6)}"

        val earpieceRoute: CallAudioRoute =
            CallAudioRoute(
                deviceId = 1,
                type = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
                name = "Earpiece",
                isActive = true,
            )

        val bluetoothRoute: CallAudioRoute =
            CallAudioRoute(
                deviceId = 42,
                type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                name = "Galaxy Buds Pro",
                isActive = false,
            )
    }
}
