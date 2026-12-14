package network.columba.app.ui.screens
import android.Manifest
import android.app.Application
import android.media.AudioDeviceInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.rns.api.model.CallAudioRoute
import network.columba.app.rns.api.model.CallState
import network.columba.app.ui.model.CodecProfile
import org.robolectric.Shadows.shadowOf
import java.util.Locale

/**
 * The seam-side rig for [VoiceCallScreen].
 *
 * After the state hoist the screen is pure state + callbacks: this rig plays
 * the role the :app caller binding plays in production. State is driven
 * through the exposed flows and the screen recomposes through the collected
 * values, exactly as a live call would; every screen callback is recorded on
 * this rig (and mirrored into the flows where the production caller would
 * update the state, e.g. the mute toggle), so contract tests assert on the
 * seam instead of on a view model.
 *
 * [audioRoutes] is what [VoiceCallScreenHarness.refreshAudioRoutes] publishes,
 * so it is what the route picker and the route label show, including after the
 * screen's own refresh.
 *
 * Naming follows the harness plan (§0.11): this file holds no test class, so
 * CI's filename-based shard discovery (classes in files ending `Test.kt`)
 * cannot mistake it for one.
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

    /** What the screen's [refreshAudioRoutes] callback publishes, read per call. */
    var audioRoutes: List<CallAudioRoute> = initialAudioRoutes

    /** The peer label the screen renders; the caller resolves it before the screen. */
    val peerName: String? = peerNickname ?: FORMATTED_HASH

    // Recorded seam callbacks, mirroring what the :app caller binding would do.
    val hangUps = mutableListOf<Unit>()

    /** End-call button presses; the production caller hangs up through the backend. */
    fun hangUp() {
        hangUps += Unit
    }

    val toggleMutes = mutableListOf<Unit>()
    fun toggleMute() {
        toggleMutes += Unit
        isMutedFlow.value = !isMutedFlow.value
    }

    val cycleModes = mutableListOf<Unit>()
    fun cycleMode() {
        cycleModes += Unit
    }

    val refreshAudioRoutesCalls = mutableListOf<Unit>()
    fun refreshAudioRoutes() {
        refreshAudioRoutesCalls += Unit
        audioRoutesFlow.value = audioRoutes
    }

    val selectedRouteIds = mutableListOf<Int>()
    fun selectAudioRoute(deviceId: Int) {
        selectedRouteIds += deviceId
    }

    val switchedProfiles = mutableListOf<CodecProfile>()
    fun switchProfile(profile: CodecProfile) {
        switchedProfiles += profile
        activeProfileCodeFlow.value = profile.code
    }

    val pttRequests = mutableListOf<Boolean>()
    fun setPttActive(active: Boolean) {
        pttRequests += active
        isPttActiveFlow.value = active
    }

    val answerCalls = mutableListOf<Unit>()
    fun answerCall() {
        answerCalls += Unit
    }

    val initiatedProfileCodes = mutableListOf<Int?>()
    fun initiateCall(profileCode: Int?) {
        initiatedProfileCodes += profileCode
    }

    // The production caller loads routes when the call becomes Active; before
    // that the screen renders the "no route" fallback, exactly as the VM did.
    private val audioRoutesFlow =
        MutableStateFlow(if (initialCallState is CallState.Active) initialAudioRoutes else emptyList())

    /** The screen's duration formatter; same shape as the production caller's. */
    fun formatDuration(seconds: Long): String =
        String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)

    /** The real screen over this rig's state; everything else stays at the call-site default. */
    @Composable
    fun Screen(
        autoAnswer: Boolean = false,
        profileCode: Int? = null,
        onEndCall: () -> Unit = {},
    ) {
        val callState by callStateFlow.collectAsState()
        val isMuted by isMutedFlow.collectAsState()
        val isPttActive by isPttActiveFlow.collectAsState()
        val activeProfileCode by activeProfileCodeFlow.collectAsState()
        val callMode by callModeFlow.collectAsState()
        val routes by audioRoutesFlow.collectAsState()

        VoiceCallScreen(
            destinationHash = IDENTITY_HASH,
            callState = callState,
            isMuted = isMuted,
            audioRoutes = routes,
            isPttActive = isPttActive,
            callDurationSeconds = 0L,
            peerName = peerName,
            activeProfileCode = activeProfileCode,
            callMode = callMode,
            formatDuration = ::formatDuration,
            onEndCall = onEndCall,
            onHangUp = ::hangUp,
            onAnswerCall = ::answerCall,
            onInitiateCall = ::initiateCall,
            onToggleMute = ::toggleMute,
            onCycleMode = ::cycleMode,
            onRefreshAudioRoutes = ::refreshAudioRoutes,
            onSelectAudioRoute = ::selectAudioRoute,
            onSwitchProfile = ::switchProfile,
            onSetPttActive = ::setPttActive,
            autoAnswer = autoAnswer,
            profileCode = profileCode,
        )
    }

    /** Records a granted RECORD_AUDIO, the state a call screen is normally opened in. */
    fun grantMicrophonePermission() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    fun close() {
        // No background resources since the state hoist; kept for rig symmetry.
    }

    companion object {
        const val IDENTITY_HASH = "0123456789abcdef0123456789abcdef"

        /** The contact nickname the peer resolves to; longest realistic peer label. */
        const val PEER_NICKNAME = "Alice"

        /** Formatted fallback the caller derives when no contact or announce names the peer. */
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
